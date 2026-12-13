package com.valanse.valanse.service.PushService;

import com.valanse.valanse.common.config.PushProperties;
import com.valanse.valanse.domain.MemberPushSetting;
import com.valanse.valanse.domain.PushDevice;
import com.valanse.valanse.domain.PushOutbox;
import com.valanse.valanse.domain.enums.PushPlatform;
import com.valanse.valanse.domain.enums.PushStatus;
import com.valanse.valanse.domain.enums.PushType;
import com.valanse.valanse.repository.MemberPushSettingRepository;
import com.valanse.valanse.repository.PushDeviceRepository;
import com.valanse.valanse.repository.PushOutboxRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@SpringBootTest
@ActiveProfiles("test")
class PushDispatchServiceTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 13, 10, 0); // UTC
    private static final long MEMBER = 9001L;

    @Autowired private PushOutboxRepository outboxRepository;
    @Autowired private PushDeviceRepository deviceRepository;
    @Autowired private MemberPushSettingRepository settingRepository;

    private PushSender sender;
    private PushProperties properties;
    private PushDispatchService service;

    @BeforeEach
    void setUp() {
        cleanUp();
        sender = mock(PushSender.class);
        properties = new PushProperties();
        properties.setEnabled(true);
        service = newService(Optional.of(sender));
    }

    @AfterEach
    void cleanUp() {
        outboxRepository.deleteAll();
        deviceRepository.deleteAll();
        settingRepository.deleteAll();
    }

    private PushDispatchService newService(Optional<PushSender> pushSender) {
        Clock clock = Clock.fixed(NOW.toInstant(ZoneOffset.UTC), ZoneId.of("Asia/Seoul"));
        return new PushDispatchService(outboxRepository, deviceRepository, settingRepository,
                pushSender, properties, clock);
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

        int sent = service.dispatchDue();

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

        int sent = service.dispatchDue();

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

        int sent = service.dispatchDue();

        assertThat(sent).isZero();
        verifyNoInteractions(sender);
        assertThat(reload(row).getStatus()).isEqualTo(PushStatus.PENDING);
    }

    @Test
    void push_enabled_false면_발송하지_않는다() {
        device("tok-a", MEMBER);
        PushOutbox row = row(PushType.COMMENT, MEMBER, null, NOW.minusMinutes(1));
        properties.setEnabled(false);

        assertThat(service.dispatchDue()).isZero();
        verifyNoInteractions(sender);
        assertThat(reload(row).getStatus()).isEqualTo(PushStatus.PENDING);
    }

    @Test
    void PushSender_빈이_없으면_발송하지_않는다() {
        device("tok-a", MEMBER);
        PushOutbox row = row(PushType.COMMENT, MEMBER, null, NOW.minusMinutes(1));

        assertThat(newService(Optional.empty()).dispatchDue()).isZero();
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

    private static <T> T eq(T value) {
        return org.mockito.ArgumentMatchers.eq(value);
    }
}
