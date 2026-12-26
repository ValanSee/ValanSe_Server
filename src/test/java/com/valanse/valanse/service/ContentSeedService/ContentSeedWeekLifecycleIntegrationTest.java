package com.valanse.valanse.service.ContentSeedService;

import com.valanse.valanse.common.config.ContentSeedProperties;
import com.valanse.valanse.domain.ContentSeedExecution;
import com.valanse.valanse.domain.Member;
import com.valanse.valanse.domain.enums.ContentSeedExecutionStatus;
import com.valanse.valanse.domain.enums.ContentSeedExecutionType;
import com.valanse.valanse.domain.enums.Role;
import com.valanse.valanse.domain.enums.SocialType;
import com.valanse.valanse.repository.CommentGroupRepository;
import com.valanse.valanse.repository.CommentRepository;
import com.valanse.valanse.repository.ContentSeedExecutionRepository;
import com.valanse.valanse.repository.MemberRepository;
import com.valanse.valanse.repository.MemberVoteOptionRepository;
import com.valanse.valanse.repository.PointHistoryRepository;
import com.valanse.valanse.repository.VoteOptionRepository;
import com.valanse.valanse.repository.VoteRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 재기동과 주 전환을 실제 DB 위에서 통합 검증합니다(SPEC-CONTENT-361 M6).
 *
 * <p>M3 의 {@code ContentSeedWeeklyPlannerTest} 는 리포지토리를 목으로 대체한 단위 검증이고, M2 의
 * {@code ContentSeedDispatcherTest} 도 조건부 쿼리를 목으로 대체한다. 여기서는 계획 생성기 · 조건부 선점 쿼리 ·
 * 완료 전이 가드를 <b>한 DB 위에서 함께</b> 돌려, 단위 검증이 각각 통과해도 조합에서 깨질 수 있는 경로를 본다 —
 * 멱등 판정이 DB 조회로 실제 성립하는지(AC-003), 밀린 건이 여러 틱에 걸쳐 1건씩 소화되는지(AC-009 a),
 * 주 전환 취소가 옛 토큰 저장을 실제로 거부하는지(AC-007)다.
 */
@SpringBootTest
@ActiveProfiles("test")
class ContentSeedWeekLifecycleIntegrationTest {

    /** 계획 생성기의 기존 cron 자리(월 04:00 Asia/Seoul). */
    private static final LocalDateTime THIS_MONDAY_0400 = LocalDateTime.of(2026, 12, 7, 4, 0);
    private static final LocalDate THIS_WEEK_START = LocalDate.of(2026, 12, 7);
    private static final LocalDate LAST_WEEK_START = THIS_WEEK_START.minusWeeks(1);
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    @Autowired private ContentSeedWeeklyPlanner planner;
    @Autowired private ContentSeedPersistenceService persistenceService;
    @Autowired private ContentSeedExecutionRepository executionRepository;
    @Autowired private ContentSeedProperties properties;
    @Autowired private MemberRepository memberRepository;
    @Autowired private VoteRepository voteRepository;
    @Autowired private VoteOptionRepository voteOptionRepository;
    @Autowired private MemberVoteOptionRepository memberVoteOptionRepository;
    @Autowired private CommentRepository commentRepository;
    @Autowired private CommentGroupRepository commentGroupRepository;
    @Autowired private PointHistoryRepository pointHistoryRepository;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private EntityManager entityManager;

    @BeforeEach
    @AfterEach
    void cleanUp() {
        inTransaction(() -> {
            memberVoteOptionRepository.deleteAllInBatch();
            pointHistoryRepository.deleteAllInBatch();
            commentRepository.deleteAllInBatch();
            commentGroupRepository.deleteAllInBatch();
            voteOptionRepository.deleteAllInBatch();
            // Vote 의 @SQLRestriction(deleted_at IS NULL) 가 벌크 삭제에도 적용돼 소프트 삭제 행을 남기므로
            // 네이티브 쿼리로 지운다(ConcurrencyIntegrityTest 와 같은 이유).
            entityManager.createNativeQuery("DELETE FROM vote").executeUpdate();
            memberRepository.deleteAllInBatch();
            executionRepository.deleteAllInBatch();
            return null;
        });
    }

    @Test
    @DisplayName("이번 주 계획이 이미 있으면 재기동해도 재추첨이 없다 — 행 수·예약 시각·담당 봇 모두 불변 (AC-003 통합)")
    void plan_OnRestart_DoesNotRedrawExistingWeek() {
        saveBots(5);
        planner.plan(THIS_MONDAY_0400);
        Map<Long, String> before = planSnapshot();
        assertThat(before).hasSize(15);

        // 재기동이나 중복 발화로 계획 생성기가 그 주에 다시 기동한 상황.
        planner.plan(THIS_MONDAY_0400.plusHours(3));

        assertThat(planSnapshot())
                .as("예약 시각과 담당 봇이 다시 추첨되면 이미 처리된 건과 계획이 어긋난다")
                .isEqualTo(before);
        assertThat(executionRepository.count()).isEqualTo(15);
    }

    @Test
    @DisplayName("밀린 건이 15건이어도 디스패처는 한 틱에 1건씩만 집는다 (AC-009 a 통합)")
    void dispatcher_ProcessesOverdueRowsOneAtATimeAcrossSuccessiveTicks() {
        saveBots(5);
        planner.plan(THIS_MONDAY_0400);
        LocalDateTime now = THIS_MONDAY_0400.plusDays(1);
        makeAllRowsOverdue(now.minusHours(1));

        RecordingSingleItemRunner runner = new RecordingSingleItemRunner();
        ContentSeedDispatcher dispatcher = dispatcherWith(runner, now);

        dispatcher.dispatchOnce(now);
        dispatcher.dispatchOnce(now);
        dispatcher.dispatchOnce(now);

        assertThat(runner.handledExecutionIds)
                .as("한 틱에 여러 건을 집으면 밀린 건이 한꺼번에 쏟아진다")
                .hasSize(3)
                .doesNotHaveDuplicates();
        // 스텁 러너는 완료 전이를 하지 않으므로 집힌 행은 RUNNING 으로 남고, 나머지는 손대지 않은 PENDING 이다.
        assertThat(countByStatus(ContentSeedExecutionStatus.RUNNING)).isEqualTo(3);
        assertThat(countByStatus(ContentSeedExecutionStatus.PENDING)).isEqualTo(12);
    }

    @Test
    @DisplayName("주 전환 시 지난주 미완료 행만 CANCELLED 로 전이되고 claim_token 이 재발급된다 (AC-007 통합)")
    void plan_OnWeekRollover_CancelsLastWeekIncompleteRowsWithReissuedToken() {
        List<Member> bots = saveBots(5);
        ContentSeedExecution lastWeekPending =
                saveLastWeekRow(ContentSeedExecutionStatus.PENDING, "stale-pending-token", bots.get(0).getId());
        ContentSeedExecution lastWeekRunning =
                saveLastWeekRow(ContentSeedExecutionStatus.RUNNING, "stale-running-token", bots.get(1).getId());
        ContentSeedExecution lastWeekCompleted =
                saveLastWeekRow(ContentSeedExecutionStatus.COMPLETED, "done-token", bots.get(2).getId());

        planner.plan(THIS_MONDAY_0400);

        for (ContentSeedExecution expired : List.of(lastWeekPending, lastWeekRunning)) {
            ContentSeedExecution reloaded = executionRepository.findById(expired.getId()).orElseThrow();
            assertThat(reloaded.getStatus()).isEqualTo(ContentSeedExecutionStatus.CANCELLED);
            assertThat(reloaded.getClaimToken())
                    .as("취소 시 토큰을 재발급하지 않으면 선점한 채 돌아온 작업자가 옛 토큰으로 저장할 수 있다")
                    .isNotNull()
                    .isNotEqualTo(expired.getClaimToken());
        }
        assertThat(executionRepository.findById(lastWeekCompleted.getId()).orElseThrow().getStatus())
                .as("이미 완료된 지난주 행은 취소 대상이 아니다")
                .isEqualTo(ContentSeedExecutionStatus.COMPLETED);
    }

    @Test
    @DisplayName("주 전환으로 취소된 행은 옛 토큰 저장을 거부하고 콘텐츠도 남기지 않는다 (AC-007 통합)")
    void completeBotPost_AfterWeekRolloverCancel_RejectsOldTokenAndPersistsNothing() {
        List<Member> bots = saveBots(5);
        Long botId = bots.get(0).getId();
        ContentSeedExecution claimedLastWeek =
                saveLastWeekRow(ContentSeedExecutionStatus.RUNNING, "worker-A-token", botId);

        // 작업자 A 가 AI 생성 중인 사이 주차가 넘어가 계획 생성기가 그 행을 취소한다.
        planner.plan(THIS_MONDAY_0400);

        assertThatThrownBy(() -> persistenceService.completeBotPost(
                new ContentSeedExecutionClaim(claimedLastWeek.getId(), "worker-A-token", botId),
                post("지난주에 생성된 글")))
                .isInstanceOf(ContentSeedClaimRejectedException.class);

        assertThat(voteRepository.findAll())
                .as("취소된 행이 되살아나면 지난 주차 콘텐츠가 게시된다")
                .isEmpty();
        assertThat(executionRepository.findById(claimedLastWeek.getId()).orElseThrow().getStatus())
                .isEqualTo(ContentSeedExecutionStatus.CANCELLED);
    }

    private ContentSeedDispatcher dispatcherWith(ContentSeedSingleItemRunner runner, LocalDateTime now) {
        // 실제 리포지토리 + 실제 조건부 쿼리를 쓰고 생성 단계만 스텁으로 대체한다 —
        // 검증 대상은 선점·한 틱 1건 회계이고, Claude 호출은 이 테스트의 관심사가 아니다.
        return new ContentSeedDispatcher(
                executionRepository, runner, properties,
                Clock.fixed(now.atZone(SEOUL).toInstant(), SEOUL));
    }

    /** 실행 행 id → "예약 시각|담당 봇" 지문. 재추첨이 있었는지를 한 번에 비교하기 위한 형태다. */
    private Map<Long, String> planSnapshot() {
        return executionRepository.findByWeekStartOrderByScheduledAtAsc(THIS_WEEK_START).stream()
                .collect(Collectors.toMap(
                        ContentSeedExecution::getId,
                        row -> row.getScheduledAt() + "|" + row.getBotMemberId()));
    }

    private void makeAllRowsOverdue(LocalDateTime overdueAt) {
        inTransaction(() -> entityManager
                .createNativeQuery("UPDATE content_seed_execution SET scheduled_at = :at")
                .setParameter("at", overdueAt)
                .executeUpdate());
    }

    private long countByStatus(ContentSeedExecutionStatus status) {
        return executionRepository.findByWeekStartOrderByScheduledAtAsc(THIS_WEEK_START).stream()
                .filter(row -> row.getStatus() == status)
                .count();
    }

    private ContentSeedExecution saveLastWeekRow(
            ContentSeedExecutionStatus status, String claimToken, Long botMemberId) {
        return inTransaction(() -> executionRepository.saveAndFlush(ContentSeedExecution.builder()
                .weekStart(LAST_WEEK_START)
                .executionType(ContentSeedExecutionType.POST)
                .scheduledAt(LAST_WEEK_START.atTime(10, 0))
                .botMemberId(botMemberId)
                .status(status)
                .claimToken(claimToken)
                .claimedAt(LAST_WEEK_START.atTime(10, 0))
                .attemptCount(1)
                .build()));
    }

    private List<Member> saveBots(int count) {
        List<Member> bots = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            bots.add(saveBot("lifecycle-bot-" + i));
        }
        return bots;
    }

    private Member saveBot(String socialId) {
        return inTransaction(() -> memberRepository.save(Member.builder()
                .socialId(socialId)
                .email(socialId + "@example.com")
                .name(socialId)
                .nickname(socialId)
                .role(Role.USER)
                .socialType(SocialType.KAKAO)
                .isBot(true)
                .build()));
    }

    private GeneratedPost post(String title) {
        return new GeneratedPost(title, "본문입니다", "A를 고른다", "B를 고른다", GeneratableVoteCategory.FOOD, null);
    }

    private <T> T inTransaction(Supplier<T> supplier) {
        return new TransactionTemplate(transactionManager).execute(status -> supplier.get());
    }

    /** 생성 단계를 대체하는 스텁. 집힌 실행 행 id 만 기록하고 완료 전이는 하지 않는다. */
    private static final class RecordingSingleItemRunner implements ContentSeedSingleItemRunner {

        private final List<Long> handledExecutionIds = new ArrayList<>();

        @Override
        public void run(ContentSeedExecution execution, ContentSeedExecutionClaim claim) {
            handledExecutionIds.add(claim.executionId());
        }
    }
}
