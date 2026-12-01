package com.valanse.valanse.service.ContentSeedService;

import com.valanse.valanse.common.alert.ContentSeedWeeklySummaryEvent;
import com.valanse.valanse.common.config.ContentSeedProperties;
import com.valanse.valanse.domain.ContentSeedExecution;
import com.valanse.valanse.domain.Member;
import com.valanse.valanse.domain.enums.ContentSeedExecutionStatus;
import com.valanse.valanse.domain.enums.ContentSeedExecutionType;
import com.valanse.valanse.repository.ContentSeedExecutionRepository;
import com.valanse.valanse.repository.MemberRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.context.ApplicationEventPublisher;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 주간 계획 생성기 테스트입니다(SPEC-CONTENT-361 M3 / D6·D7·D12).
 * AC-001(태어날 때 이미 밀린 행 0개) · AC-002(게시글 날짜 5 상이, 댓글 3일 이상 분산) ·
 * AC-003(재기동 시 재추첨 없음) · AC-004(봇별 1건/3건 + K주 셔플 임계)를 검증합니다.
 *
 * 셔플 검증(AC-004)은 실제 {@link BotAccountSelector} 를 조립해 돌립니다 - 셔플이 그 쪽에
 * 살아 있으므로 목으로 대체하면 목 자신을 검증하는 테스트가 됩니다.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ContentSeedWeeklyPlannerTest {

    /** 월요일. 계획 생성기의 기존 cron 자리(월 04:00 Asia/Seoul)와 같은 시각을 쓴다. */
    private static final LocalDateTime MONDAY_0400 = LocalDateTime.of(2026, 12, 7, 4, 0);
    private static final LocalDate WEEK_START = LocalDate.of(2026, 12, 7);

    @Mock private ContentSeedExecutionRepository executionRepository;
    @Mock private MemberRepository memberRepository;
    @Mock private ApplicationEventPublisher eventPublisher;

    @Captor private ArgumentCaptor<Collection<ContentSeedExecution>> savedRows;

    private ContentSeedProperties properties;
    private ContentSeedWeeklyPlanner planner;

    @BeforeEach
    void setUp() {
        when(memberRepository.findByIsBotTrueAndDeletedAtIsNullOrderByIdAsc()).thenReturn(fiveBots());
        when(executionRepository.findByWeekStartLessThanAndStatusIn(any(), any())).thenReturn(List.of());
        when(executionRepository.saveAll(any())).thenAnswer(invocation -> List.of());

        properties = new ContentSeedProperties();
        BotAccountSelector selector = new BotAccountSelector(memberRepository, properties);
        planner = new ContentSeedWeeklyPlanner(executionRepository, selector, eventPublisher, properties);
    }

    @Test
    @DisplayName("게시글 5건 + 댓글 15건이 각각 독립된 실행 행 20개로 저장된다 (AC-001)")
    void plan_Saves20IndependentRows() {
        planner.plan(MONDAY_0400);

        List<ContentSeedExecution> rows = capturedRows();
        assertThat(rows).hasSize(20);
        assertThat(countByType(rows))
                .containsEntry(ContentSeedExecutionType.POST, 5L)
                .containsEntry(ContentSeedExecutionType.COMMENT, 15L);
        assertThat(rows).allSatisfy(row -> {
            assertThat(row.getWeekStart()).isEqualTo(WEEK_START);
            assertThat(row.getStatus()).isEqualTo(ContentSeedExecutionStatus.PENDING);
            assertThat(row.getBotMemberId()).isNotNull();
        });
    }

    @Test
    @DisplayName("20개 행의 예약 시각이 모두 계획 생성 시각보다 미래다 - 태어날 때 이미 밀린 행이 0개 (AC-001)")
    void plan_SchedulesEveryRowStrictlyAfterPlanningInstant() {
        planner.plan(MONDAY_0400);

        List<ContentSeedExecution> rows = capturedRows();
        assertThat(rows).hasSize(20);
        assertThat(rows)
                .as("계획 생성 시각(%s) 이전·동일 슬롯은 디스패처 첫 틱에 즉시 집혀 분산이 깨진다", MONDAY_0400)
                .allSatisfy(row -> assertThat(row.getScheduledAt()).isAfter(MONDAY_0400));
        assertThat(rows.stream().filter(row -> !row.getScheduledAt().isAfter(MONDAY_0400)).count()).isZero();
    }

    @Test
    @DisplayName("예약 시각이 그 주(월~일) 범위를 벗어나지 않는다")
    void plan_KeepsEverySlotInsideTargetWeek() {
        planner.plan(MONDAY_0400);

        LocalDateTime weekEnd = WEEK_START.plusDays(6).atTime(23, 59);
        assertThat(capturedRows()).allSatisfy(row ->
                assertThat(row.getScheduledAt()).isBetween(MONDAY_0400, weekEnd));
    }

    @Test
    @DisplayName("게시글 5건의 날짜가 서로 모두 다르고 댓글 15건은 서로 다른 날짜 3개 이상에 분산된다 (AC-002)")
    void plan_SpreadsPostsOnDistinctDatesAndCommentsOverAtLeastThreeDates() {
        planner.plan(MONDAY_0400);

        List<ContentSeedExecution> rows = capturedRows();
        assertThat(distinctDateCount(rows, ContentSeedExecutionType.POST))
                .as("게시글 5건의 scheduled_at 날짜는 서로 모두 달라야 한다")
                .isEqualTo(5);
        assertThat(distinctDateCount(rows, ContentSeedExecutionType.COMMENT))
                .as("댓글 15건이 어느 한 날짜에 전부 몰리면 안 된다")
                .isGreaterThanOrEqualTo(3);
    }

    @Test
    @DisplayName("이번 주 계획이 이미 있으면 다시 기동해도 재추첨하지 않는다 (AC-003)")
    void plan_IsIdempotentForTheSameWeek() {
        planner.plan(MONDAY_0400);
        List<ContentSeedExecution> firstRun = capturedRows();

        // 재기동: 이번 주 행이 이미 DB에 있는 상태를 재현한다.
        when(executionRepository.existsByWeekStart(WEEK_START)).thenReturn(true);
        planner.plan(MONDAY_0400.plusMinutes(5));

        verify(executionRepository, times(1)).saveAll(any());
        assertThat(firstRun).hasSize(20);
    }

    @Test
    @DisplayName("재추첨이 없으므로 두 번째 기동 뒤에도 예약 시각·담당 봇이 그대로다 (AC-003)")
    void plan_DoesNotRedrawSlotsOrBotsOnSecondRun() {
        planner.plan(MONDAY_0400);
        List<LocalDateTime> slotsBefore = capturedRows().stream().map(ContentSeedExecution::getScheduledAt).toList();
        List<Long> botsBefore = capturedRows().stream().map(ContentSeedExecution::getBotMemberId).toList();

        when(executionRepository.existsByWeekStart(WEEK_START)).thenReturn(true);
        planner.plan(MONDAY_0400.plusHours(2));

        List<ContentSeedExecution> stillOnlyFirstRun = capturedRows();
        assertThat(stillOnlyFirstRun.stream().map(ContentSeedExecution::getScheduledAt)).isEqualTo(slotsBefore);
        assertThat(stillOnlyFirstRun.stream().map(ContentSeedExecution::getBotMemberId)).isEqualTo(botsBefore);
    }

    @Test
    @DisplayName("활성 봇 5명이면 게시글은 봇별 1건, 댓글은 봇별 3건 배정된다 (AC-004)")
    void plan_AssignsOnePostAndThreeCommentsPerBot() {
        planner.plan(MONDAY_0400);

        List<ContentSeedExecution> rows = capturedRows();
        assertThat(countByBot(rows, ContentSeedExecutionType.POST).values()).containsOnly(1L);
        assertThat(countByBot(rows, ContentSeedExecutionType.POST)).hasSize(5);
        assertThat(countByBot(rows, ContentSeedExecutionType.COMMENT).values()).containsOnly(3L);
        assertThat(countByBot(rows, ContentSeedExecutionType.COMMENT)).hasSize(5);
    }

    @Test
    @DisplayName("K주(K=10) 시뮬레이션에서 예약 시각 순 봇 ID 수열이 2개 이상으로 관측된다 (AC-004)")
    void plan_ShufflesBotOrderAcrossWeeks() {
        List<List<Long>> orderings = new ArrayList<>();
        for (int week = 0; week < 10; week++) {
            LocalDateTime planningAt = MONDAY_0400.plusWeeks(week);
            when(executionRepository.existsByWeekStart(any())).thenReturn(false);
            planner.plan(planningAt);
            orderings.add(postBotIdsOrderedBySchedule(capturedRows()));
        }

        assertThat(orderings.stream().distinct().count())
                .as("매 주차가 같은 봇 순서로 고정되면 셔플이 실제로 적용되지 않은 것이다")
                .isGreaterThanOrEqualTo(2);
    }

    @Test
    @DisplayName("지난주 미완료 행을 새 claim_token과 함께 취소한다 (D6 step 1 / D3 보조 방어선)")
    void plan_CancelsLastWeekIncompleteRowsWithFreshTokens() {
        ContentSeedExecution lastWeekPending = incomplete(11L, ContentSeedExecutionStatus.PENDING);
        ContentSeedExecution lastWeekRunning = incomplete(12L, ContentSeedExecutionStatus.RUNNING);
        when(executionRepository.findByWeekStartLessThanAndStatusIn(eq(WEEK_START), any()))
                .thenReturn(List.of(lastWeekPending, lastWeekRunning));
        when(executionRepository.cancel(anyLong(), anyString())).thenReturn(1);

        planner.plan(MONDAY_0400);

        ArgumentCaptor<String> tokens = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Long> ids = ArgumentCaptor.forClass(Long.class);
        verify(executionRepository, times(2)).cancel(ids.capture(), tokens.capture());
        assertThat(ids.getAllValues()).containsExactlyInAnyOrder(11L, 12L);
        assertThat(tokens.getAllValues())
                .as("취소 전이도 토큰을 재발급해야 선점 중이던 작업자가 돌아와 되살리지 못한다")
                .doesNotContainNull()
                .doesNotHaveDuplicates();
    }

    @Test
    @DisplayName("취소 대상을 조회할 때 PENDING·RUNNING 만 대상으로 삼는다 (중복 취소가 0행 무해해지는 전제)")
    void plan_LooksUpOnlyIncompleteStatusesForCancellation() {
        planner.plan(MONDAY_0400);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Collection<ContentSeedExecutionStatus>> statuses =
                ArgumentCaptor.forClass(Collection.class);
        verify(executionRepository).findByWeekStartLessThanAndStatusIn(eq(WEEK_START), statuses.capture());
        assertThat(statuses.getValue()).containsExactlyInAnyOrder(
                ContentSeedExecutionStatus.PENDING, ContentSeedExecutionStatus.RUNNING);
    }

    @Test
    @DisplayName("지난 주차 요약 이벤트를 한 번 발행한다 - 재시도 없는 쏘고 끝 (D6 step 3)")
    void plan_PublishesLastWeekSummaryOnce() {
        planner.plan(MONDAY_0400);

        ArgumentCaptor<ContentSeedWeeklySummaryEvent> event =
                ArgumentCaptor.forClass(ContentSeedWeeklySummaryEvent.class);
        verify(eventPublisher).publishEvent(event.capture());
        assertThat(event.getValue().weekStart()).isEqualTo(WEEK_START.minusWeeks(1));
    }

    @Test
    @DisplayName("이미 계획된 주차에는 요약을 다시 발행하지 않는다 - 재기동 시 중복 알림 방지")
    void plan_DoesNotRepublishSummaryWhenAlreadyPlanned() {
        when(executionRepository.existsByWeekStart(WEEK_START)).thenReturn(true);

        planner.plan(MONDAY_0400);

        verify(eventPublisher, never()).publishEvent(any(ContentSeedWeeklySummaryEvent.class));
        verify(executionRepository, never()).saveAll(any());
    }

    @Test
    @DisplayName("활성 봇이 없으면 계획을 저장하지 않는다")
    void plan_SkipsWhenNoActiveBot() {
        when(memberRepository.findByIsBotTrueAndDeletedAtIsNullOrderByIdAsc()).thenReturn(List.of());

        planner.plan(MONDAY_0400);

        verify(executionRepository, never()).saveAll(any());
    }

    @Test
    @DisplayName("게시글 5건 중 정확히 1건만 논쟁적 주제 플래그를 갖는다")
    void plan_MarksExactlyOneControversialPost() {
        planner.plan(MONDAY_0400);

        List<ContentSeedExecution> posts = byType(capturedRows(), ContentSeedExecutionType.POST);
        assertThat(posts.stream().filter(ContentSeedExecution::isControversialPost).count()).isEqualTo(1);
    }

    @Test
    @DisplayName("트렌드 시도 행은 기본 주간 상한(2)만큼만 게시글에 지정된다 (AC-011)")
    void plan_MarksTrendAttemptsUpToDefaultWeeklyCap() {
        planner.plan(MONDAY_0400);

        assertThat(properties.getTrendPostsPerWeek()).isEqualTo(2);
        assertThat(trendAttemptCount(ContentSeedExecutionType.POST)).isEqualTo(2);
    }

    @Test
    @DisplayName("주간 트렌드 상한을 0으로 설정하면 트렌드 시도 행이 하나도 지정되지 않는다 (AC-011)")
    void plan_MarksNoTrendAttemptWhenCapIsZero() {
        properties.setTrendPostsPerWeek(0);

        planner.plan(MONDAY_0400);

        assertThat(trendAttemptCount(ContentSeedExecutionType.POST)).isZero();
    }

    @Test
    @DisplayName("주간 트렌드 상한이 게시글 수보다 크면 게시글 수(5)로 자연 포화한다 (AC-011)")
    void plan_SaturatesTrendAttemptsAtPostCount() {
        properties.setTrendPostsPerWeek(9);

        planner.plan(MONDAY_0400);

        assertThat(trendAttemptCount(ContentSeedExecutionType.POST)).isEqualTo(5);
    }

    @Test
    @DisplayName("댓글 실행 행에는 트렌드 시도가 지정되지 않는다 (AC-011)")
    void plan_NeverMarksCommentRowsAsTrendAttempt() {
        properties.setTrendPostsPerWeek(9);

        planner.plan(MONDAY_0400);

        assertThat(trendAttemptCount(ContentSeedExecutionType.COMMENT)).isZero();
    }

    private long trendAttemptCount(ContentSeedExecutionType type) {
        return byType(capturedRows(), type).stream()
                .filter(ContentSeedExecution::isTrendAttempt)
                .count();
    }

    private List<ContentSeedExecution> capturedRows() {
        verify(executionRepository, org.mockito.Mockito.atLeastOnce()).saveAll(savedRows.capture());
        return new ArrayList<>(savedRows.getValue());
    }

    private List<ContentSeedExecution> byType(List<ContentSeedExecution> rows, ContentSeedExecutionType type) {
        return rows.stream().filter(row -> row.getExecutionType() == type).toList();
    }

    private Map<ContentSeedExecutionType, Long> countByType(List<ContentSeedExecution> rows) {
        return rows.stream().collect(
                Collectors.groupingBy(ContentSeedExecution::getExecutionType, Collectors.counting()));
    }

    private Map<Long, Long> countByBot(List<ContentSeedExecution> rows, ContentSeedExecutionType type) {
        return byType(rows, type).stream().collect(
                Collectors.groupingBy(ContentSeedExecution::getBotMemberId, Collectors.counting()));
    }

    private long distinctDateCount(List<ContentSeedExecution> rows, ContentSeedExecutionType type) {
        return byType(rows, type).stream()
                .map(row -> row.getScheduledAt().toLocalDate())
                .distinct()
                .count();
    }

    private List<Long> postBotIdsOrderedBySchedule(List<ContentSeedExecution> rows) {
        return byType(rows, ContentSeedExecutionType.POST).stream()
                .sorted(java.util.Comparator.comparing(ContentSeedExecution::getScheduledAt))
                .map(ContentSeedExecution::getBotMemberId)
                .toList();
    }

    private ContentSeedExecution incomplete(long id, ContentSeedExecutionStatus status) {
        return ContentSeedExecution.builder()
                .id(id)
                .weekStart(WEEK_START.minusWeeks(1))
                .executionType(ContentSeedExecutionType.POST)
                .scheduledAt(MONDAY_0400.minusWeeks(1))
                .botMemberId(1L)
                .status(status)
                .claimToken("old-token-" + id)
                .build();
    }

    private List<Member> fiveBots() {
        return List.of(bot(1L), bot(2L), bot(3L), bot(4L), bot(5L));
    }

    private Member bot(Long id) {
        return Member.builder().id(id).socialId("content-seed-bot-00" + id).isBot(true).build();
    }
}
