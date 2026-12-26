package com.valanse.valanse.service.PushService;

import com.valanse.valanse.common.push.CommentCreatedEvent;
import com.valanse.valanse.domain.Member;
import com.valanse.valanse.domain.MemberProfile;
import com.valanse.valanse.domain.MemberPushSetting;
import com.valanse.valanse.domain.enums.Age;
import com.valanse.valanse.domain.enums.Gender;
import com.valanse.valanse.domain.PushOutbox;
import com.valanse.valanse.domain.Vote;
import com.valanse.valanse.domain.enums.PinType;
import com.valanse.valanse.domain.enums.PushStatus;
import com.valanse.valanse.domain.enums.PushType;
import com.valanse.valanse.domain.enums.Role;
import com.valanse.valanse.domain.enums.SocialType;
import com.valanse.valanse.domain.enums.VoteCategory;
import com.valanse.valanse.domain.mapping.MemberBlock;
import com.valanse.valanse.dto.Comment.CommentPostRequest;
import com.valanse.valanse.repository.CommentGroupRepository;
import com.valanse.valanse.repository.CommentRepository;
import com.valanse.valanse.repository.MemberBlockRepository;
import com.valanse.valanse.repository.MemberPushSettingRepository;
import com.valanse.valanse.repository.MemberProfileRepository;
import com.valanse.valanse.repository.MemberRepository;
import com.valanse.valanse.repository.PointHistoryRepository;
import com.valanse.valanse.repository.PushOutboxCommentRepository;
import com.valanse.valanse.repository.PushOutboxRepository;
import com.valanse.valanse.repository.VoteRepository;
import com.valanse.valanse.service.CommentService.CommentService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;

@SpringBootTest
@ActiveProfiles("test")
@Import(PushOutboxWriterTest.FixedClockConfig.class)
class PushOutboxWriterTest {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");

    /** 테스트에서 현재 시각을 바꿀 수 있는 Clock. */
    static class MutableClock extends Clock {
        volatile Instant instant = Instant.now();

        @Override public ZoneId getZone() { return KST; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(instant, zone); }
        @Override public Instant instant() { return instant; }
    }

    @TestConfiguration
    static class FixedClockConfig {
        @Bean
        @Primary
        MutableClock mutableClock() {
            return new MutableClock();
        }
    }

    @Autowired private MutableClock clock;
    @Autowired private PushOutboxWriter writer;
    @Autowired private CommentService commentService;
    @MockitoSpyBean private PushOutboxWriter spyWriter;
    @Autowired private PushOutboxRepository outboxRepository;
    @Autowired private PushOutboxCommentRepository outboxCommentRepository;
    @Autowired private MemberPushSettingRepository settingRepository;
    @Autowired private MemberBlockRepository blockRepository;
    @Autowired private MemberRepository memberRepository;
    @Autowired private MemberProfileRepository memberProfileRepository;
    @Autowired private VoteRepository voteRepository;
    @Autowired private CommentRepository commentRepository;
    @Autowired private CommentGroupRepository commentGroupRepository;
    @Autowired private PointHistoryRepository pointHistoryRepository;
    @Autowired private PlatformTransactionManager transactionManager;

    private Member owner;
    private Member writerMember;
    private Vote vote;

    @BeforeEach
    void setUp() {
        cleanUp();
        setNow(13, 12, 0);
        owner = saveMember("owner", false);
        writerMember = saveMember("writer", false);
        vote = saveVote(owner);
    }

    @AfterEach
    void tearDown() {
        cleanUp();
    }

    private void setNow(int day, int hour, int minute) {
        clock.instant = ZonedDateTime.of(2026, 12, day, hour, minute, 0, 0, KST).toInstant();
    }

    private CommentCreatedEvent comment(long commentId, Long writerId, Long parentId, String content) {
        return new CommentCreatedEvent(commentId, vote.getId(), writerId, parentId, content);
    }

    @Test
    void 내_글에_댓글이_달리면_COMMENT가_쌓인다() {
        writer.enqueueComment(comment(100L, writerMember.getId(), null, "첫 댓글입니다"));

        List<PushOutbox> rows = outboxRepository.findAll();
        assertThat(rows).hasSize(1);
        PushOutbox row = rows.get(0);
        assertThat(row.getType()).isEqualTo(PushType.COMMENT);
        assertThat(row.getMemberId()).isEqualTo(owner.getId());
        assertThat(row.getTitle()).isEqualTo("발란세");
        assertThat(row.getBody()).isEqualTo("내 글에 댓글이 달렸어요: 첫 댓글입니다");
        assertThat(row.getLink()).isEqualTo("/poll/" + vote.getId() + "?from=push&type=comment");
        assertThat(row.getGroupKey()).isEqualTo("COMMENT:V" + vote.getId() + ":M" + owner.getId());
        assertThat(row.getDedupeKey()).isEqualTo("COMMENT:C100:M" + owner.getId());
        assertThat(row.getStatus()).isEqualTo(PushStatus.PENDING);
        assertThat(row.getBundleCount()).isEqualTo(1);
        assertThat(row.getCommentSnippet()).isEqualTo("첫 댓글입니다");
        // 12:00 KST + 2분 = 03:02 UTC
        assertThat(row.getSendAfter()).isEqualTo(LocalDateTime.of(2026, 12, 13, 3, 2));
        // 발송 직전 삭제·차단 재확인을 위해 댓글 id 를 함께 기록한다
        assertThat(outboxCommentRepository.findCommentIdsByOutboxId(row.getId())).containsExactly(100L);
    }

    @Test
    void 댓글_앞_30자만_본문에_쓴다() {
        String content = "가".repeat(40);
        writer.enqueueComment(comment(100L, writerMember.getId(), null, "  " + content + "  "));

        assertThat(outboxRepository.findAll().get(0).getBody())
                .isEqualTo("내 글에 댓글이 달렸어요: " + "가".repeat(30));
    }

    @Test
    void 답글은_부모댓글_작성자에게_REPLY() {
        Member parentWriter = saveMember("parent-writer", false);
        Long parentId = saveComment(parentWriter, null);

        writer.enqueueComment(comment(101L, writerMember.getId(), parentId, "답글이에요"));

        List<PushOutbox> rows = outboxRepository.findAll();
        assertThat(rows).hasSize(1);
        PushOutbox row = rows.get(0);
        assertThat(row.getType()).isEqualTo(PushType.REPLY);
        assertThat(row.getMemberId()).isEqualTo(parentWriter.getId());
        assertThat(row.getBody()).isEqualTo("내 댓글에 답글이 달렸어요: 답글이에요");
        assertThat(row.getLink()).isEqualTo("/poll/" + vote.getId() + "?from=push&type=reply");
        assertThat(row.getGroupKey()).isEqualTo("REPLY:C" + parentId + ":M" + parentWriter.getId());
        assertThat(row.getDedupeKey()).isEqualTo("REPLY:C101:M" + parentWriter.getId());
    }

    @Test
    void 내가_내_글에_단_댓글은_건너뛴다() {
        writer.enqueueComment(comment(100L, owner.getId(), null, "내가 쓴 댓글"));

        assertThat(outboxRepository.findAll()).isEmpty();
    }

    @Test
    void 차단한_사람의_댓글은_건너뛴다() {
        inTransaction(() -> blockRepository.save(MemberBlock.builder()
                .blocker(memberRepository.findById(owner.getId()).orElseThrow())
                .blocked(memberRepository.findById(writerMember.getId()).orElseThrow())
                .build()));

        writer.enqueueComment(comment(100L, writerMember.getId(), null, "차단당한 댓글"));

        assertThat(outboxRepository.findAll()).isEmpty();
    }

    @Test
    void 댓글설정이_꺼져있으면_건너뛴다() {
        settingRepository.save(MemberPushSetting.builder().memberId(owner.getId()).commentEnabled(false).build());

        writer.enqueueComment(comment(100L, writerMember.getId(), null, "댓글"));

        assertThat(outboxRepository.findAll()).isEmpty();
    }

    @Test
    void 답글설정이_꺼져있으면_답글만_건너뛴다() {
        Member parentWriter = saveMember("parent-writer", false);
        Long parentId = saveComment(parentWriter, null);
        settingRepository.save(MemberPushSetting.builder().memberId(parentWriter.getId()).replyEnabled(false).build());

        writer.enqueueComment(comment(101L, writerMember.getId(), parentId, "답글"));

        assertThat(outboxRepository.findAll()).isEmpty();
    }

    @Test
    void 받는_사람이_봇이거나_탈퇴했으면_건너뛴다() {
        Member botOwner = saveMember("bot-owner", true);
        Vote botVote = saveVote(botOwner);
        writer.enqueueComment(new CommentCreatedEvent(100L, botVote.getId(), writerMember.getId(), null, "댓글"));

        Member withdrawn = saveMember("withdrawn-owner", false);
        Vote withdrawnVote = saveVote(withdrawn);
        inTransaction(() -> {
            Member m = memberRepository.findById(withdrawn.getId()).orElseThrow();
            m.softDelete();
            return memberRepository.save(m);
        });
        writer.enqueueComment(new CommentCreatedEvent(101L, withdrawnVote.getId(), writerMember.getId(), null, "댓글"));

        assertThat(outboxRepository.findAll()).isEmpty();
    }

    @Test
    void 봇_댓글도_글_작성자에게_알린다() {
        Member bot = saveMember("content-seed-bot", true);

        writer.enqueueComment(comment(100L, bot.getId(), null, "봇이 쓴 댓글"));

        assertThat(outboxRepository.findAll()).hasSize(1);
    }

    @Test
    void 같은_댓글_이벤트가_다시_와도_한번만_쌓인다() {
        writer.enqueueComment(comment(100L, writerMember.getId(), null, "댓글"));
        writer.enqueueComment(comment(100L, writerMember.getId(), null, "댓글"));

        PushOutbox row = outboxRepository.findAll().get(0);
        assertThat(outboxRepository.findAll()).hasSize(1);
        assertThat(row.getBundleCount()).isEqualTo(1);
    }

    @Test
    void 두분_안에_같은_글_댓글은_한행으로_묶인다() {
        writer.enqueueComment(comment(100L, writerMember.getId(), null, "첫 댓글"));
        PushOutbox first = outboxRepository.findAll().get(0);

        setNow(13, 12, 1);
        writer.enqueueComment(comment(101L, writerMember.getId(), null, "둘째 댓글"));

        List<PushOutbox> rows = outboxRepository.findAll();
        assertThat(rows).hasSize(1);
        PushOutbox row = rows.get(0);
        assertThat(row.getBundleCount()).isEqualTo(2);
        assertThat(row.getBody()).isEqualTo("내 글에 댓글 2개가 달렸어요");
        assertThat(row.getSendAfter()).isEqualTo(first.getSendAfter());
        assertThat(row.getDedupeKey()).isEqualTo("COMMENT:C100:M" + owner.getId());
        assertThat(outboxCommentRepository.findCommentIdsByOutboxId(row.getId())).containsExactly(100L, 101L);

        writer.enqueueComment(comment(102L, writerMember.getId(), null, "셋째 댓글"));
        assertThat(outboxRepository.findAll().get(0).getBody()).isEqualTo("내 글에 댓글 3개가 달렸어요");
        assertThat(outboxCommentRepository.findCommentIdsByOutboxId(row.getId())).containsExactly(100L, 101L, 102L);
    }

    @Test
    void 이미_묶인_댓글의_이벤트가_다시_와도_개수와_기록을_늘리지_않는다() {
        writer.enqueueComment(comment(100L, writerMember.getId(), null, "첫 댓글"));
        writer.enqueueComment(comment(101L, writerMember.getId(), null, "둘째 댓글"));
        writer.enqueueComment(comment(101L, writerMember.getId(), null, "둘째 댓글"));

        List<PushOutbox> rows = outboxRepository.findAll();
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).getBundleCount()).isEqualTo(2);
        assertThat(rows.get(0).getBody()).isEqualTo("내 글에 댓글 2개가 달렸어요");
        assertThat(outboxCommentRepository.findCommentIdsByOutboxId(rows.get(0).getId())).containsExactly(100L, 101L);
    }

    @Test
    void 같은_부모의_답글은_묶인다() {
        Member parentWriter = saveMember("parent-writer", false);
        Long parentId = saveComment(parentWriter, null);

        writer.enqueueComment(comment(101L, writerMember.getId(), parentId, "답글1"));
        writer.enqueueComment(comment(102L, writerMember.getId(), parentId, "답글2"));

        List<PushOutbox> rows = outboxRepository.findAll();
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).getBody()).isEqualTo("내 댓글에 답글 2개가 달렸어요");
    }

    @Test
    void 발송차례가_된_행에는_묶지_않고_새행을_만든다() {
        writer.enqueueComment(comment(100L, writerMember.getId(), null, "첫 댓글"));
        PushOutbox first = outboxRepository.findAll().get(0);

        // 첫 행의 send_after(12:02)가 지나 발송기가 이미 읽었을 수 있는 시점
        setNow(13, 12, 2);
        writer.enqueueComment(comment(101L, writerMember.getId(), null, "둘째 댓글"));

        List<PushOutbox> rows = outboxRepository.findAll();
        assertThat(rows).hasSize(2);
        PushOutbox untouched = outboxRepository.findById(first.getId()).orElseThrow();
        assertThat(untouched.getBundleCount()).isEqualTo(1);
        assertThat(untouched.getBody()).isEqualTo("내 글에 댓글이 달렸어요: 첫 댓글");
        PushOutbox fresh = rows.stream().filter(r -> !r.getId().equals(first.getId())).findFirst().orElseThrow();
        assertThat(fresh.getDedupeKey()).isEqualTo("COMMENT:C101:M" + owner.getId());
        assertThat(fresh.getBody()).isEqualTo("내 글에 댓글이 달렸어요: 둘째 댓글");
        assertThat(fresh.getSendAfter()).isEqualTo(LocalDateTime.of(2026, 12, 13, 3, 4));

        // 그 뒤 댓글은 아직 차례가 안 된 새 행에 묶인다
        writer.enqueueComment(comment(102L, writerMember.getId(), null, "셋째 댓글"));
        assertThat(outboxRepository.findAll()).hasSize(2);
        assertThat(outboxRepository.findById(fresh.getId()).orElseThrow().getBundleCount()).isEqualTo(2);
        assertThat(outboxRepository.findById(first.getId()).orElseThrow().getBundleCount()).isEqualTo(1);
    }

    @Test
    void 이미_발송된_행이_있으면_새_행을_만든다() {
        writer.enqueueComment(comment(100L, writerMember.getId(), null, "첫 댓글"));
        inTransaction(() -> {
            jdbc("update push_outbox set status = 'SENT'");
            return null;
        });

        writer.enqueueComment(comment(101L, writerMember.getId(), null, "다음 댓글"));

        assertThat(outboxRepository.findAll()).hasSize(2);
    }

    @Test
    void 두시_이후_댓글은_다음날_8시로_미룬다() {
        setNow(13, 21, 30);
        writer.enqueueComment(comment(100L, writerMember.getId(), null, "밤 댓글"));

        // 다음날 08:00 KST = 23:00 UTC(전날)
        assertThat(outboxRepository.findAll().get(0).getSendAfter())
                .isEqualTo(LocalDateTime.of(2026, 12, 13, 23, 0));
    }

    @Test
    void 이른_새벽_댓글은_같은날_8시로_미룬다() {
        setNow(14, 3, 0);
        writer.enqueueComment(comment(100L, writerMember.getId(), null, "새벽 댓글"));

        assertThat(outboxRepository.findAll().get(0).getSendAfter())
                .isEqualTo(LocalDateTime.of(2026, 12, 13, 23, 0));
    }

    @Test
    void 리스너가_실패해도_댓글은_저장된다() {
        doThrow(new IllegalStateException("push down")).when(spyWriter).enqueueComment(any());

        Long commentId = commentService.createComment(vote.getId(), writerMember.getId(),
                CommentPostRequest.builder().content("실패해도 저장").build());

        assertThat(commentRepository.findById(commentId)).isPresent();
        assertThat(outboxRepository.findAll()).isEmpty();
    }

    @Test
    void 댓글을_작성하면_커밋_뒤_대기열이_쌓인다() {
        Long commentId = commentService.createComment(vote.getId(), writerMember.getId(),
                CommentPostRequest.builder().content("진짜 댓글").build());

        List<PushOutbox> rows = outboxRepository.findAll();
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).getDedupeKey()).isEqualTo("COMMENT:C" + commentId + ":M" + owner.getId());
    }

    // ---- helpers ----

    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.jdbc.core.JdbcTemplate jdbcTemplate;

    private void jdbc(String sql) {
        jdbcTemplate.update(sql);
    }

    private Member saveMember(String socialId, boolean isBot) {
        return inTransaction(() -> {
            Member saved = memberRepository.save(Member.builder()
                    .socialId(socialId)
                    .email(socialId + "@example.com")
                    .name(socialId)
                    .nickname(socialId)
                    .role(Role.USER)
                    .socialType(SocialType.KAKAO)
                    .isBot(isBot)
                    .build());
            memberProfileRepository.save(MemberProfile.builder()
                    .member(saved).nickname(socialId).gender(Gender.FEMALE).age(Age.TWENTY).point(0L).build());
            return saved;
        });
    }

    private Vote saveVote(Member member) {
        return inTransaction(() -> voteRepository.saveAndFlush(Vote.builder()
                .member(memberRepository.findById(member.getId()).orElseThrow())
                .title("vote")
                .content("content")
                .category(VoteCategory.ALL)
                .totalVoteCount(0)
                .pinType(PinType.NONE)
                .build()));
    }

    private Long saveComment(Member member, Long parentId) {
        Long id = commentService.createComment(vote.getId(), member.getId(),
                CommentPostRequest.builder().content("부모 댓글").parentId(parentId).build());
        outboxCommentRepository.deleteAllInBatch();
        outboxRepository.deleteAllInBatch(); // 준비용 댓글이 만든 알림은 지운다
        return id;
    }

    private void cleanUp() {
        inTransaction(() -> {
            outboxCommentRepository.deleteAllInBatch();
            outboxRepository.deleteAllInBatch();
            settingRepository.deleteAllInBatch();
            blockRepository.deleteAllInBatch();
            pointHistoryRepository.deleteAllInBatch();
            commentRepository.findAll().stream()
                    .filter(c -> c.getParent() != null)
                    .forEach(commentRepository::delete);
            commentRepository.flush();
            commentRepository.deleteAllInBatch();
            commentGroupRepository.deleteAllInBatch();
            voteRepository.findAll().forEach(v -> v.getVoteOptions().clear());
            voteRepository.deleteAllInBatch();
            memberProfileRepository.deleteAllInBatch();
            memberRepository.deleteAllInBatch();
            return null;
        });
    }

    private <T> T inTransaction(Supplier<T> supplier) {
        return new TransactionTemplate(transactionManager).execute(status -> supplier.get());
    }
}
