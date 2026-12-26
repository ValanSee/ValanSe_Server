package com.valanse.valanse.service.PushService;

import com.valanse.valanse.common.config.PushProperties;
import com.valanse.valanse.domain.MemberPushSetting;
import com.valanse.valanse.domain.PushDevice;
import com.valanse.valanse.domain.PushOutbox;
import com.valanse.valanse.domain.PushOutboxComment;
import com.valanse.valanse.domain.enums.PushPlatform;
import com.valanse.valanse.domain.enums.PushStatus;
import com.valanse.valanse.domain.enums.PushType;
import com.valanse.valanse.domain.Comment;
import com.valanse.valanse.domain.Member;
import com.valanse.valanse.repository.CommentRepository;
import com.valanse.valanse.repository.MemberBlockRepository;
import com.valanse.valanse.repository.MemberPushSettingRepository;
import com.valanse.valanse.repository.PushDeviceRepository;
import com.valanse.valanse.repository.PushOutboxCommentRepository;
import com.valanse.valanse.repository.PushOutboxRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.ActiveProfiles;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@SpringBootTest
@ActiveProfiles("test")
@ExtendWith(OutputCaptureExtension.class)
class PushDispatchServiceTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 13, 10, 0); // UTC
    private static final long MEMBER = 9001L;

    @Autowired private PushOutboxRepository outboxRepository;
    @Autowired private PushOutboxCommentRepository outboxCommentRepository;
    @Autowired private PushDeviceRepository deviceRepository;
    @Autowired private MemberPushSettingRepository settingRepository;

    private PushSender sender;
    private PushProperties properties;
    private CommentRepository commentRepository;
    private MemberBlockRepository blockRepository;
    private PushDispatchService service;

    @BeforeEach
    void setUp() {
        cleanUp();
        sender = mock(PushSender.class);
        commentRepository = mock(CommentRepository.class);
        blockRepository = mock(MemberBlockRepository.class);
        properties = new PushProperties();
        properties.setEnabled(true);
        service = newService(Optional.of(sender));
    }

    @AfterEach
    void cleanUp() {
        outboxCommentRepository.deleteAll();
        outboxRepository.deleteAll();
        deviceRepository.deleteAll();
        settingRepository.deleteAll();
    }

    private PushDispatchService newService(Optional<PushSender> pushSender) {
        return newService(pushSender, outboxRepository, deviceRepository, NOW);
    }

    private PushDispatchService newService(Optional<PushSender> pushSender, PushOutboxRepository outbox,
                                           PushDeviceRepository devices, LocalDateTime nowUtc) {
        Clock clock = Clock.fixed(nowUtc.toInstant(ZoneOffset.UTC), ZoneId.of("Asia/Seoul"));
        return new PushDispatchService(outbox, outboxCommentRepository, devices, settingRepository, commentRepository,
                blockRepository, pushSender, properties, clock);
    }

    private PushDevice device(String token, Long memberId) {
        return deviceRepository.save(PushDevice.builder().token(token).platform(PushPlatform.ANDROID)
                .memberId(memberId).lastSeenAt(NOW).build());
    }

    private PushDevice guestDevice(String token, boolean daily, LocalDateTime consentedAt) {
        return deviceRepository.save(PushDevice.builder().token(token).platform(PushPlatform.ANDROID)
                .dailyEnabled(daily).dailyConsentedAt(consentedAt).lastSeenAt(NOW).build());
    }

    private PushOutbox row(PushType type, Long memberId, Long deviceId, LocalDateTime sendAfter) {
        return outboxRepository.save(PushOutbox.builder()
                .type(type).memberId(memberId).deviceId(deviceId)
                .groupKey("g-" + System.nanoTime()).title("발란세").body("본문")
                .link("/poll/1?from=push&type=" + type.name().toLowerCase())
                .sendAfter(sendAfter).dedupeKey("k-" + System.nanoTime()).build());
    }

    private PushOutbox reload(PushOutbox row) {
        return outboxRepository.findById(row.getId()).orElseThrow();
    }

    private void setting(boolean daily, boolean comment, boolean reply) {
        settingRepository.save(MemberPushSetting.builder().memberId(MEMBER)
                .dailyEnabled(daily).dailyConsentedAt(daily ? NOW.minusDays(1) : null)
                .commentEnabled(comment).replyEnabled(reply).build());
    }

    @Test
    void 회원_알림은_그_회원의_모든_기기로_간다() {
        device("tok-a", MEMBER);
        device("tok-b", MEMBER);
        device("tok-other", 9002L);
        PushOutbox row = row(PushType.COMMENT, MEMBER, null, NOW.minusMinutes(1));
        when(sender.send(anyList(), anyString(), anyString(), anyMap()))
                .thenReturn(new PushSender.SendResult(List.of(), 2, false));

        int sent = service.dispatchDue().succeeded();

        assertThat(sent).isEqualTo(1);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<String>> tokens = ArgumentCaptor.forClass(List.class);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, String>> data = ArgumentCaptor.forClass(Map.class);
        verify(sender).send(tokens.capture(), anyString(), anyString(), data.capture());
        assertThat(tokens.getValue()).containsExactlyInAnyOrder("tok-a", "tok-b");
        assertThat(data.getValue()).containsEntry("link", row.getLink()).containsEntry("type", "COMMENT");
        PushOutbox saved = reload(row);
        assertThat(saved.getStatus()).isEqualTo(PushStatus.SENT);
        assertThat(saved.getSentAt()).isEqualTo(NOW);
    }

    @Test
    void 비회원_매일알림은_그_기기로만_간다() {
        PushDevice guest = guestDevice("tok-guest", true, NOW.minusDays(1));
        guestDevice("tok-guest2", true, NOW.minusDays(1));
        PushOutbox row = row(PushType.DAILY, null, guest.getId(), NOW.minusMinutes(1));
        when(sender.send(anyList(), anyString(), anyString(), anyMap()))
                .thenReturn(new PushSender.SendResult(List.of(), 1, false));

        service.dispatchDue();

        verify(sender).send(eq(List.of("tok-guest")), anyString(), anyString(), anyMap());
        assertThat(reload(row).getStatus()).isEqualTo(PushStatus.SENT);
    }

    @Test
    void 무효_토큰은_삭제된다() {
        device("tok-good", MEMBER);
        device("tok-bad", MEMBER);
        PushOutbox row = row(PushType.COMMENT, MEMBER, null, NOW.minusMinutes(1));
        when(sender.send(anyList(), anyString(), anyString(), anyMap()))
                .thenReturn(new PushSender.SendResult(List.of("tok-bad"), 1, false));

        service.dispatchDue();

        assertThat(deviceRepository.findByToken("tok-bad")).isEmpty();
        assertThat(deviceRepository.findByToken("tok-good")).isPresent();
        assertThat(reload(row).getStatus()).isEqualTo(PushStatus.SENT);
    }

    @Test
    void 모든_토큰이_무효면_SKIPPED() {
        device("tok-bad", MEMBER);
        PushOutbox row = row(PushType.COMMENT, MEMBER, null, NOW.minusMinutes(1));
        when(sender.send(anyList(), anyString(), anyString(), anyMap()))
                .thenReturn(new PushSender.SendResult(List.of("tok-bad"), 0, false));

        service.dispatchDue();

        assertThat(deviceRepository.findByToken("tok-bad")).isEmpty();
        assertThat(reload(row).getStatus()).isEqualTo(PushStatus.SKIPPED);
    }

    @Test
    void 일시실패는_재시도하고_3회_넘으면_FAILED() {
        device("tok-a", MEMBER);
        PushOutbox row = row(PushType.COMMENT, MEMBER, null, NOW.minusMinutes(1));
        when(sender.send(anyList(), anyString(), anyString(), anyMap()))
                .thenReturn(new PushSender.SendResult(List.of(), 0, true));

        service.dispatchDue();
        assertThat(reload(row).getStatus()).isEqualTo(PushStatus.PENDING);
        assertThat(reload(row).getAttempts()).isEqualTo(1);

        service.dispatchDue();
        assertThat(reload(row).getStatus()).isEqualTo(PushStatus.PENDING);
        assertThat(reload(row).getAttempts()).isEqualTo(2);

        service.dispatchDue();
        assertThat(reload(row).getStatus()).isEqualTo(PushStatus.FAILED);
        assertThat(reload(row).getAttempts()).isEqualTo(3);
        assertThat(deviceRepository.findByToken("tok-a")).isPresent();
    }

    @Test
    void 대기중_설정을_끄면_보내지_않는다() {
        device("tok-a", MEMBER);
        setting(false, false, false);
        PushOutbox comment = row(PushType.COMMENT, MEMBER, null, NOW.minusMinutes(1));
        PushOutbox reply = row(PushType.REPLY, MEMBER, null, NOW.minusMinutes(1));
        PushOutbox daily = row(PushType.DAILY, MEMBER, null, NOW.minusMinutes(1));
        PushDevice guest = guestDevice("tok-guest", false, NOW.minusDays(2));
        PushOutbox guestDaily = row(PushType.DAILY, null, guest.getId(), NOW.minusMinutes(1));

        int sent = service.dispatchDue().succeeded();

        assertThat(sent).isZero();
        verifyNoInteractions(sender);
        for (PushOutbox r : List.of(comment, reply, daily, guestDaily)) {
            assertThat(reload(r).getStatus()).isEqualTo(PushStatus.SKIPPED);
        }
    }

    @Test
    void 비회원_기기가_회원과_연결되면_매일알림은_SKIPPED() {
        PushDevice guest = guestDevice("tok-guest", true, NOW.minusDays(1));
        PushOutbox row = row(PushType.DAILY, null, guest.getId(), NOW.minusMinutes(1));
        deviceRepository.save(PushDevice.builder().id(guest.getId()).token("tok-guest")
                .platform(PushPlatform.ANDROID).memberId(MEMBER).dailyEnabled(true)
                .dailyConsentedAt(NOW.minusDays(1)).build());

        service.dispatchDue();

        verifyNoInteractions(sender);
        assertThat(reload(row).getStatus()).isEqualTo(PushStatus.SKIPPED);
    }

    @Test
    void 설정이_없는_회원은_기본값으로_댓글은_보내고_매일은_안_보낸다() {
        device("tok-a", MEMBER);
        PushOutbox comment = row(PushType.COMMENT, MEMBER, null, NOW.minusMinutes(1));
        PushOutbox daily = row(PushType.DAILY, MEMBER, null, NOW.minusMinutes(1));
        when(sender.send(anyList(), anyString(), anyString(), anyMap()))
                .thenReturn(new PushSender.SendResult(List.of(), 1, false));

        service.dispatchDue();

        assertThat(reload(comment).getStatus()).isEqualTo(PushStatus.SENT);
        assertThat(reload(daily).getStatus()).isEqualTo(PushStatus.SKIPPED);
    }

    @Test
    void 토큰이_없으면_SKIPPED() {
        PushOutbox row = row(PushType.COMMENT, MEMBER, null, NOW.minusMinutes(1));

        service.dispatchDue();

        verifyNoInteractions(sender);
        assertThat(reload(row).getStatus()).isEqualTo(PushStatus.SKIPPED);
    }

    @Test
    void send_after_전에는_보내지_않는다() {
        device("tok-a", MEMBER);
        PushOutbox row = row(PushType.COMMENT, MEMBER, null, NOW.plusMinutes(1));

        int sent = service.dispatchDue().succeeded();

        assertThat(sent).isZero();
        verifyNoInteractions(sender);
        assertThat(reload(row).getStatus()).isEqualTo(PushStatus.PENDING);
    }

    @Test
    void push_enabled_false면_발송하지_않는다() {
        device("tok-a", MEMBER);
        PushOutbox row = row(PushType.COMMENT, MEMBER, null, NOW.minusMinutes(1));
        properties.setEnabled(false);

        assertThat(service.dispatchDue().attempted()).isZero();
        verifyNoInteractions(sender);
        assertThat(reload(row).getStatus()).isEqualTo(PushStatus.PENDING);
    }

    @Test
    void PushSender_빈이_없으면_발송하지_않는다() {
        device("tok-a", MEMBER);
        PushOutbox row = row(PushType.COMMENT, MEMBER, null, NOW.minusMinutes(1));

        assertThat(newService(Optional.empty()).dispatchDue().attempted()).isZero();
        assertThat(reload(row).getStatus()).isEqualTo(PushStatus.PENDING);
    }

    @Test
    void 너무_오래된_행은_SKIPPED() {
        device("tok-a", MEMBER);
        setting(true, true, true);
        PushOutbox staleDaily = row(PushType.DAILY, MEMBER, null, NOW.minusHours(3).minusMinutes(1));
        PushOutbox freshDaily = row(PushType.DAILY, MEMBER, null, NOW.minusHours(3).plusMinutes(1));
        PushOutbox staleComment = row(PushType.COMMENT, MEMBER, null, NOW.minusHours(24).minusMinutes(1));
        PushOutbox freshComment = row(PushType.REPLY, MEMBER, null, NOW.minusHours(23));
        when(sender.send(anyList(), anyString(), anyString(), anyMap()))
                .thenReturn(new PushSender.SendResult(List.of(), 1, false));

        service.dispatchDue();

        assertThat(reload(staleDaily).getStatus()).isEqualTo(PushStatus.SKIPPED);
        assertThat(reload(freshDaily).getStatus()).isEqualTo(PushStatus.SENT);
        assertThat(reload(staleComment).getStatus()).isEqualTo(PushStatus.SKIPPED);
        assertThat(reload(freshComment).getStatus()).isEqualTo(PushStatus.SENT);
    }

    @Test
    void 발송후_저장이_실패해도_다시_보내지_않는다() {
        device("tok-a", MEMBER);
        PushOutbox row = row(PushType.COMMENT, MEMBER, null, NOW.minusMinutes(1));
        // 발송 성공 뒤 SENT 저장만 실패하는 저장소
        PushOutboxRepository flakyOutbox = mock(PushOutboxRepository.class, delegatesTo(outboxRepository));
        doAnswer(invocation -> {
            PushOutbox saving = invocation.getArgument(0);
            if (saving.getStatus() == PushStatus.SENT) {
                throw new IllegalStateException("db write failed");
            }
            return outboxRepository.save(saving);
        }).when(flakyOutbox).save(any(PushOutbox.class));
        when(sender.send(anyList(), anyString(), anyString(), anyMap()))
                .thenReturn(new PushSender.SendResult(List.of(), 1, false));
        PushDispatchService flaky = newService(Optional.of(sender), flakyOutbox, deviceRepository, NOW);

        for (int i = 0; i < 6; i++) {
            flaky.dispatchDue();
        }

        verify(sender, times(PushDispatchService.MAX_ATTEMPTS)).send(anyList(), anyString(), anyString(), anyMap());
        assertThat(reload(row).getStatus()).isEqualTo(PushStatus.FAILED);
    }

    @Test
    void 무효토큰_삭제가_실패해도_SENT로_남는다() {
        device("tok-good", MEMBER);
        device("tok-bad", MEMBER);
        PushOutbox row = row(PushType.COMMENT, MEMBER, null, NOW.minusMinutes(1));
        PushDeviceRepository flakyDevices = mock(PushDeviceRepository.class, delegatesTo(deviceRepository));
        doThrow(new IllegalStateException("delete failed")).when(flakyDevices).delete(any(PushDevice.class));
        when(sender.send(anyList(), anyString(), anyString(), anyMap()))
                .thenReturn(new PushSender.SendResult(List.of("tok-bad"), 1, false));
        PushDispatchService flaky = newService(Optional.of(sender), outboxRepository, flakyDevices, NOW);

        flaky.dispatchDue();
        flaky.dispatchDue();

        verify(sender, times(1)).send(anyList(), anyString(), anyString(), anyMap());
        assertThat(reload(row).getStatus()).isEqualTo(PushStatus.SENT);
    }

    @Test
    void 비회원_기기_무효토큰이면_행이_지워져도_에러없이_끝난다(CapturedOutput output) {
        PushDevice guest = guestDevice("tok-guest", true, NOW.minusDays(1));
        PushOutbox row = row(PushType.DAILY, null, guest.getId(), NOW.minusMinutes(1));
        // 운영 DB 의 ON DELETE CASCADE(기기 삭제 → 대기 행 삭제)를 흉내 낸다
        PushDeviceRepository cascading = mock(PushDeviceRepository.class, delegatesTo(deviceRepository));
        doAnswer(invocation -> {
            PushDevice deleting = invocation.getArgument(0);
            outboxRepository.findAll().stream()
                    .filter(o -> deleting.getId().equals(o.getDeviceId()))
                    .forEach(outboxRepository::delete);
            deviceRepository.delete(deleting);
            return null;
        }).when(cascading).delete(any(PushDevice.class));
        when(sender.send(anyList(), anyString(), anyString(), anyMap()))
                .thenReturn(new PushSender.SendResult(List.of("tok-guest"), 0, false));
        PushDispatchService service = newService(Optional.of(sender), outboxRepository, cascading, NOW);

        service.dispatchDue();
        service.dispatchDue();

        verify(sender, times(1)).send(anyList(), anyString(), anyString(), anyMap());
        assertThat(outboxRepository.findById(row.getId())).isEmpty();
        // 지워진 행을 다시 저장(merge → INSERT)하면 운영 DB 에서는 FK 오류가 난다
        assertThat(outboxRepository.findAll()).isEmpty();
        assertThat(deviceRepository.findByToken("tok-guest")).isEmpty();
        assertThat(output.getAll()).doesNotContain("푸시 발송 중 오류");
    }

    /** KST 시각을 UTC LocalDateTime 으로 바꾼다. */
    private static LocalDateTime kst(int day, int hour, int minute, int second) {
        return LocalDateTime.of(2026, 12, day, hour, minute, second).minusHours(9);
    }

    @Test
    void 이십일시_이후에는_대기행을_보내지_않는다() {
        device("tok-a", MEMBER);
        PushOutbox comment = row(PushType.COMMENT, MEMBER, null, kst(13, 20, 50, 0));
        PushDispatchService night = newService(Optional.of(sender), outboxRepository, deviceRepository, kst(13, 21, 30, 0));

        night.dispatchDue();

        verifyNoInteractions(sender);
        PushOutbox saved = reload(comment);
        assertThat(saved.getStatus()).isEqualTo(PushStatus.PENDING);
        assertThat(saved.getAttempts()).isZero();
        assertThat(saved.getSendAfter()).isEqualTo(kst(14, 8, 0, 0));
    }

    @Test
    void 이십시59분30초_행은_21시_틱에_보내지_않는다() {
        device("tok-a", MEMBER);
        PushOutbox comment = row(PushType.REPLY, MEMBER, null, kst(13, 20, 59, 30));
        PushDispatchService tick = newService(Optional.of(sender), outboxRepository, deviceRepository, kst(13, 21, 0, 0));

        tick.dispatchDue();

        verifyNoInteractions(sender);
        assertThat(reload(comment).getStatus()).isEqualTo(PushStatus.PENDING);
        assertThat(reload(comment).getSendAfter()).isEqualTo(kst(14, 8, 0, 0));
    }

    @Test
    void 밤에_도는_DAILY는_SKIPPED() {
        device("tok-a", MEMBER);
        setting(true, true, true);
        PushOutbox daily = row(PushType.DAILY, MEMBER, null, kst(13, 20, 0, 0));
        PushDispatchService lateTick = newService(Optional.of(sender), outboxRepository, deviceRepository, kst(13, 20, 59, 0));

        lateTick.dispatchDue();

        verifyNoInteractions(sender);
        assertThat(reload(daily).getStatus()).isEqualTo(PushStatus.SKIPPED);
    }

    @Test
    void 밤에_도는_댓글행은_다음날_8시로_미뤄진다() {
        device("tok-a", MEMBER);
        PushOutbox comment = row(PushType.COMMENT, MEMBER, null, kst(14, 1, 0, 0));
        PushDispatchService dawn = newService(Optional.of(sender), outboxRepository, deviceRepository, kst(14, 2, 0, 0));

        dawn.dispatchDue();

        verifyNoInteractions(sender);
        assertThat(reload(comment).getStatus()).isEqualTo(PushStatus.PENDING);
        assertThat(reload(comment).getSendAfter()).isEqualTo(kst(14, 8, 0, 0));

        when(sender.send(anyList(), anyString(), anyString(), anyMap()))
                .thenReturn(new PushSender.SendResult(List.of(), 1, false));
        newService(Optional.of(sender), outboxRepository, deviceRepository, kst(14, 8, 0, 0)).dispatchDue();
        assertThat(reload(comment).getStatus()).isEqualTo(PushStatus.SENT);
    }

    @Test
    void 발송_결과로_시도한_행과_성공한_행_수를_돌려준다() {
        device("tok-a", MEMBER);
        row(PushType.COMMENT, MEMBER, null, NOW.minusMinutes(2));
        row(PushType.REPLY, MEMBER, null, NOW.minusMinutes(1));
        row(PushType.DAILY, MEMBER, null, NOW.minusMinutes(1)); // 설정 없음 → SKIPPED, 시도 아님
        when(sender.send(anyList(), anyString(), anyString(), anyMap()))
                .thenReturn(new PushSender.SendResult(List.of(), 1, false))
                .thenReturn(new PushSender.SendResult(List.of(), 0, true));

        PushDispatchService.DispatchResult result = service.dispatchDue();

        assertThat(result.attempted()).isEqualTo(2);
        assertThat(result.succeeded()).isEqualTo(1);
    }

    private static final long WRITER = 9100L;

    /** 댓글 id 가 dedupe_key 에 들어간 실제 형식의 댓글 알림 행. */
    private PushOutbox commentRow(PushType type, long commentId) {
        return outboxRepository.save(PushOutbox.builder()
                .type(type).memberId(MEMBER)
                .groupKey("g-" + System.nanoTime()).title("발란세").body("내 글에 댓글이 달렸어요: 안녕")
                .link("/poll/1?from=push&type=" + type.name().toLowerCase())
                .sendAfter(NOW.minusMinutes(1)).dedupeKey(type.name() + ":C" + commentId + ":M" + MEMBER).build());
    }

    private void sourceComment(long commentId, boolean deleted) {
        Member writer = mock(Member.class);
        when(writer.getId()).thenReturn(WRITER);
        Comment comment = mock(Comment.class);
        when(comment.getMember()).thenReturn(writer);
        when(comment.getDeletedAt()).thenReturn(deleted ? NOW.minusSeconds(30) : null);
        when(commentRepository.findById(commentId)).thenReturn(Optional.of(comment));
    }

    @Test
    void 대기중_댓글이_삭제되면_보내지_않는다() {
        device("tok-a", MEMBER);
        sourceComment(500L, true);
        PushOutbox deleted = commentRow(PushType.COMMENT, 500L);
        PushOutbox purged = commentRow(PushType.REPLY, 501L); // 댓글 행 자체가 없음

        service.dispatchDue();

        verifyNoInteractions(sender);
        assertThat(reload(deleted).getStatus()).isEqualTo(PushStatus.SKIPPED);
        assertThat(reload(purged).getStatus()).isEqualTo(PushStatus.SKIPPED);
    }

    @Test
    void 대기중_작성자를_차단하면_보내지_않는다() {
        device("tok-a", MEMBER);
        sourceComment(600L, false);
        sourceComment(601L, false);
        PushOutbox blocked = commentRow(PushType.COMMENT, 600L);
        when(blockRepository.existsByBlockerIdAndBlockedId(MEMBER, WRITER)).thenReturn(true);

        service.dispatchDue();

        verifyNoInteractions(sender);
        assertThat(reload(blocked).getStatus()).isEqualTo(PushStatus.SKIPPED);

        when(blockRepository.existsByBlockerIdAndBlockedId(MEMBER, WRITER)).thenReturn(false);
        PushOutbox fine = commentRow(PushType.REPLY, 601L);
        when(sender.send(anyList(), anyString(), anyString(), anyMap()))
                .thenReturn(new PushSender.SendResult(List.of(), 1, false));
        service.dispatchDue();
        assertThat(reload(fine).getStatus()).isEqualTo(PushStatus.SENT);
    }

    /** 댓글 id 여러 개가 묶인 행과 묶음 댓글 기록. */
    private PushOutbox bundledRow(PushType type, long... commentIds) {
        PushOutbox row = outboxRepository.save(PushOutbox.builder()
                .type(type).memberId(MEMBER)
                .groupKey("g-" + System.nanoTime()).title("발란세").body("내 글에 댓글 " + commentIds.length + "개가 달렸어요")
                .link("/poll/1?from=push&type=" + type.name().toLowerCase())
                .sendAfter(NOW.minusMinutes(1)).bundleCount(commentIds.length)
                .dedupeKey(type.name() + ":C" + commentIds[0] + ":M" + MEMBER).build());
        for (long commentId : commentIds) {
            outboxCommentRepository.save(PushOutboxComment.builder()
                    .outboxId(row.getId()).commentId(commentId).build());
        }
        return row;
    }

    private void sourceComment(long commentId, long writerId, boolean deleted) {
        Member writer = mock(Member.class);
        when(writer.getId()).thenReturn(writerId);
        Comment comment = mock(Comment.class);
        when(comment.getMember()).thenReturn(writer);
        when(comment.getDeletedAt()).thenReturn(deleted ? NOW.minusSeconds(30) : null);
        when(commentRepository.findById(commentId)).thenReturn(Optional.of(comment));
    }

    @Test
    void 묶인_댓글_중_일부만_유효하면_보낸다() {
        device("tok-a", MEMBER);
        sourceComment(700L, WRITER, false);
        sourceComment(701L, WRITER, true); // 삭제됨
        PushOutbox row = bundledRow(PushType.COMMENT, 700L, 701L);
        when(sender.send(anyList(), anyString(), anyString(), anyMap()))
                .thenReturn(new PushSender.SendResult(List.of(), 1, false));

        service.dispatchDue();

        verify(sender, times(1)).send(anyList(), anyString(), anyString(), anyMap());
        assertThat(reload(row).getStatus()).isEqualTo(PushStatus.SENT);
    }

    @Test
    void 묶인_댓글이_모두_삭제되면_보내지_않는다() {
        device("tok-a", MEMBER);
        sourceComment(710L, WRITER, true);
        sourceComment(711L, WRITER, true);
        PushOutbox row = bundledRow(PushType.COMMENT, 710L, 711L);

        service.dispatchDue();

        verifyNoInteractions(sender);
        assertThat(reload(row).getStatus()).isEqualTo(PushStatus.SKIPPED);
    }

    @Test
    void 묶인_댓글_작성자를_모두_차단했거나_일부가_삭제되면_보내지_않는다() {
        device("tok-a", MEMBER);
        // 첫 댓글은 남아 있지만 작성자를 차단했고, 둘째 댓글은 삭제됨 → 유효한 댓글 없음
        sourceComment(720L, WRITER, false);
        sourceComment(721L, 9101L, true);
        when(blockRepository.existsByBlockerIdAndBlockedId(MEMBER, WRITER)).thenReturn(true);
        PushOutbox row = bundledRow(PushType.REPLY, 720L, 721L);

        service.dispatchDue();

        verifyNoInteractions(sender);
        assertThat(reload(row).getStatus()).isEqualTo(PushStatus.SKIPPED);
    }

    @Test
    void 묶인_댓글_중_차단된_작성자_댓글만_빼고_유효한_댓글이_있으면_보낸다() {
        device("tok-a", MEMBER);
        sourceComment(730L, WRITER, false);
        sourceComment(731L, 9102L, false);
        when(blockRepository.existsByBlockerIdAndBlockedId(MEMBER, WRITER)).thenReturn(true);
        when(blockRepository.existsByBlockerIdAndBlockedId(MEMBER, 9102L)).thenReturn(false);
        PushOutbox row = bundledRow(PushType.COMMENT, 730L, 731L);
        when(sender.send(anyList(), anyString(), anyString(), anyMap()))
                .thenReturn(new PushSender.SendResult(List.of(), 1, false));

        service.dispatchDue();

        verify(sender, times(1)).send(anyList(), anyString(), anyString(), anyMap());
        assertThat(reload(row).getStatus()).isEqualTo(PushStatus.SENT);
    }

    @Test
    void 묶음_기록이_없는_기존_묶음_행도_원_댓글이_삭제되면_보내지_않는다() {
        device("tok-a", MEMBER);
        sourceComment(740L, WRITER, true);
        // V24 이전에 쌓여 push_outbox_comment 기록이 없는 묶음 행
        PushOutbox legacy = outboxRepository.save(PushOutbox.builder()
                .type(PushType.COMMENT).memberId(MEMBER)
                .groupKey("g-" + System.nanoTime()).title("발란세").body("내 글에 댓글 2개가 달렸어요")
                .link("/poll/1?from=push&type=comment")
                .sendAfter(NOW.minusMinutes(1)).bundleCount(2)
                .dedupeKey("COMMENT:C740:M" + MEMBER).build());

        service.dispatchDue();

        verifyNoInteractions(sender);
        assertThat(reload(legacy).getStatus()).isEqualTo(PushStatus.SKIPPED);
    }

    private static <T> T eq(T value) {
        return org.mockito.ArgumentMatchers.eq(value);
    }
}
