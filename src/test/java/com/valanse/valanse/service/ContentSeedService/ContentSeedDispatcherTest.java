package com.valanse.valanse.service.ContentSeedService;

import com.valanse.valanse.common.config.ContentSeedProperties;
import com.valanse.valanse.domain.ContentSeedExecution;
import com.valanse.valanse.domain.enums.ContentSeedExecutionStatus;
import com.valanse.valanse.domain.enums.ContentSeedExecutionType;
import com.valanse.valanse.repository.ContentSeedExecutionRepository;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.lang.reflect.Method;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 디스패처의 선점·만료 주차 취소·재시도 회계를 검증합니다(SPEC-CONTENT-361 M2 — AC-009, AC-010).
 * {@code next_attempt_at} 준수와 "가장 오래된 1건" 선택은 조건부 쿼리 쪽 책임이므로
 * ContentSeedExecutionGuardRepositoryTest 가 DB 위에서 검증합니다.
 */
class ContentSeedDispatcherTest {

    // 2026-12-02(수)가 속한 주의 월요일.
    private static final LocalDate CURRENT_WEEK_START = LocalDate.of(2026, 11, 30);
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 2, 12, 0);

    private ContentSeedExecutionRepository repository;
    private RecordingSingleItemRunner runner;
    private ContentSeedProperties properties;
    private ContentSeedDispatcher dispatcher;

    @BeforeEach
    void setUp() {
        repository = mock(ContentSeedExecutionRepository.class);
        runner = new RecordingSingleItemRunner();
        properties = new ContentSeedProperties();
        properties.setEnabled(true);
        Clock clock = Clock.fixed(NOW.atZone(ZoneId.of("Asia/Seoul")).toInstant(), ZoneId.of("Asia/Seoul"));
        dispatcher = new ContentSeedDispatcher(repository, runner, properties, clock);
    }

    @Test
    @DisplayName("[HARD] 디스패처는 수동 실행 락과 다른 전용 락 이름과 PT5M 타임아웃을 쓴다 (AC-009 락 분리)")
    void dispatchUsesDedicatedLockSeparateFromManualRunLock() throws Exception {
        assertThat(ContentSeedDispatcher.LOCK_NAME).isEqualTo("contentSeedDispatch");
        assertThat(ContentSeedDispatcher.LOCK_NAME).isNotEqualTo(ContentSeedScheduler.LOCK_NAME);

        Method dispatch = ContentSeedDispatcher.class.getMethod("dispatch");
        SchedulerLock lock = dispatch.getAnnotation(SchedulerLock.class);
        assertThat(lock).isNotNull();
        assertThat(lock.name()).isEqualTo(ContentSeedDispatcher.LOCK_NAME);
        assertThat(lock.lockAtMostFor())
                .as("한 틱 작업량에 맞춘 짧은 타임아웃이어야 하고, RUNNING 재선점 타임아웃과 크기가 같아야 한다")
                .contains("PT5M");
        assertThat(ContentSeedDispatcher.CLAIM_TIMEOUT.toMinutes()).isEqualTo(5);
    }

    @Test
    @DisplayName("한 틱에 PENDING 1건만 선점해 처리하고 재선점 조회는 하지 않는다 (AC-009 a)")
    void dispatchOnce_ProcessesAtMostOnePendingRowPerTick() {
        ContentSeedExecution due = execution(11L, CURRENT_WEEK_START, 0);
        when(repository.findNextPending(NOW)).thenReturn(Optional.of(due));
        when(repository.claimPending(eq(11L), anyString(), eq(NOW))).thenReturn(1);

        dispatcher.dispatchOnce(NOW);

        assertThat(runner.handled).hasSize(1);
        assertThat(runner.handled.get(0).executionId()).isEqualTo(11L);
        verify(repository, never()).findNextTimedOutRunning(any());
    }

    @Test
    @DisplayName("PENDING 후보가 없으면 타임아웃된 RUNNING 행을 새 토큰으로 재선점한다 (AC-009 b)")
    void dispatchOnce_ReclaimsTimedOutRunningRowWhenNoPendingCandidate() {
        ContentSeedExecution stale = execution(12L, CURRENT_WEEK_START, 1);
        when(repository.findNextPending(NOW)).thenReturn(Optional.empty());
        when(repository.findNextTimedOutRunning(NOW.minusMinutes(5))).thenReturn(Optional.of(stale));
        when(repository.reclaimTimedOut(
                eq(12L), anyString(), eq(NOW), eq(NOW.minusMinutes(5)), eq(ContentSeedDispatcher.MAX_ATTEMPTS)))
                .thenReturn(1);

        dispatcher.dispatchOnce(NOW);

        assertThat(runner.handled).hasSize(1);
        assertThat(runner.handled.get(0).executionId()).isEqualTo(12L);
        assertThat(runner.handled.get(0).claimToken()).isNotBlank();
    }

    @Test
    @DisplayName("재시도 예산을 소진한 채 타임아웃된 행은 재선점하지 않고 최종 실패로 종료한다 (AC-012)")
    void dispatchOnce_FailsTimedOutRowThatAlreadyExhaustedAttemptBudget() {
        ContentSeedExecution exhausted = running(17L, CURRENT_WEEK_START, ContentSeedDispatcher.MAX_ATTEMPTS);
        when(repository.findNextPending(NOW)).thenReturn(Optional.empty());
        when(repository.findNextTimedOutRunning(NOW.minusMinutes(5))).thenReturn(Optional.of(exhausted));
        when(repository.failTimedOutExhausted(
                17L, NOW.minusMinutes(5), ContentSeedDispatcher.MAX_ATTEMPTS)).thenReturn(1);

        dispatcher.dispatchOnce(NOW);

        verify(repository).failTimedOutExhausted(17L, NOW.minusMinutes(5), ContentSeedDispatcher.MAX_ATTEMPTS);
        verify(repository, never()).reclaimTimedOut(anyLong(), anyString(), any(), any(), anyInt());
        assertThat(runner.handled).isEmpty();
    }

    @Test
    @DisplayName("다른 인스턴스가 먼저 선점했으면(영향 행 0) 그 틱에서는 처리하지 않는다 (AC-009 e)")
    void dispatchOnce_SkipsWhenClaimLostToAnotherInstance() {
        ContentSeedExecution due = execution(13L, CURRENT_WEEK_START, 0);
        when(repository.findNextPending(NOW)).thenReturn(Optional.of(due));
        when(repository.claimPending(eq(13L), anyString(), eq(NOW))).thenReturn(0);
        when(repository.findNextTimedOutRunning(NOW.minusMinutes(5))).thenReturn(Optional.empty());

        dispatcher.dispatchOnce(NOW);

        assertThat(runner.handled).isEmpty();
    }

    @Test
    @DisplayName("만료 주차 행은 처리하지 않고 취소하면서 토큰을 재발급한다 (AC-009 c)")
    void dispatchOnce_CancelsExpiredWeekRowInsteadOfProcessing() {
        ContentSeedExecution lastWeek = execution(14L, CURRENT_WEEK_START.minusWeeks(1), 0);
        when(repository.findNextPending(NOW)).thenReturn(Optional.of(lastWeek));
        when(repository.claimPending(eq(14L), anyString(), eq(NOW))).thenReturn(1);

        dispatcher.dispatchOnce(NOW);

        assertThat(runner.handled).isEmpty();
        ArgumentCaptor<String> reissued = ArgumentCaptor.forClass(String.class);
        verify(repository).cancel(eq(14L), reissued.capture());
        assertThat(reissued.getValue()).isNotBlank();
        verify(repository, never()).scheduleRetry(anyLong(), anyString(), any());
    }

    @Test
    @DisplayName("처리 실패 시 대기 없이 재시도만 예약한다 (AC-010)")
    void dispatchOnce_SchedulesRetryWithoutSleepingOnFailure() {
        ContentSeedExecution due = execution(15L, CURRENT_WEEK_START, 0);
        when(repository.findNextPending(NOW)).thenReturn(Optional.of(due));
        when(repository.claimPending(eq(15L), anyString(), eq(NOW))).thenReturn(1);
        when(repository.scheduleRetry(anyLong(), anyString(), any())).thenReturn(1);
        runner.failure = new IllegalStateException("생성 실패");

        dispatcher.dispatchOnce(NOW);

        verify(repository).scheduleRetry(
                eq(15L), anyString(), eq(NOW.plus(ContentSeedDispatcher.RETRY_BACKOFF)));
        verify(repository, never()).markFailed(anyLong(), anyString());
    }

    @Test
    @DisplayName("재시도 예약은 이 작업자의 선점 토큰을 함께 넘겨 재선점된 행을 훼손하지 않는다")
    void dispatchOnce_PassesOwnClaimTokenWhenSchedulingRetry() {
        ContentSeedExecution due = execution(18L, CURRENT_WEEK_START, 0);
        ArgumentCaptor<String> issued = ArgumentCaptor.forClass(String.class);
        when(repository.findNextPending(NOW)).thenReturn(Optional.of(due));
        when(repository.claimPending(eq(18L), issued.capture(), eq(NOW))).thenReturn(1);
        when(repository.scheduleRetry(anyLong(), anyString(), any())).thenReturn(1);
        runner.failure = new IllegalStateException("생성 실패");

        dispatcher.dispatchOnce(NOW);

        // 실패 보고에 쓰인 토큰은 선점 시점에 발급한 그 토큰이어야 한다 - 그래야 그 사이 재선점이
        // 일어났을 때 토큰 가드가 이 보고를 영향 행 0으로 거부할 수 있다.
        verify(repository).scheduleRetry(
                eq(18L), eq(issued.getValue()), eq(NOW.plus(ContentSeedDispatcher.RETRY_BACKOFF)));
    }

    @Test
    @DisplayName("3회 시도를 소진하면 FAILED 로 종료한다 (AC-010)")
    void dispatchOnce_MarksFailedWhenAttemptBudgetExhausted() {
        // 이미 2회 시도한 행 — 이번 선점으로 attempt_count 가 3이 되어 예산이 소진된다.
        ContentSeedExecution lastChance = execution(16L, CURRENT_WEEK_START, 2);
        ArgumentCaptor<String> issued = ArgumentCaptor.forClass(String.class);
        when(repository.findNextPending(NOW)).thenReturn(Optional.of(lastChance));
        when(repository.claimPending(eq(16L), issued.capture(), eq(NOW))).thenReturn(1);
        when(repository.markFailed(anyLong(), anyString())).thenReturn(1);
        runner.failure = new IllegalStateException("생성 실패");

        dispatcher.dispatchOnce(NOW);

        verify(repository).markFailed(16L, issued.getValue());
        verify(repository, never()).scheduleRetry(anyLong(), anyString(), any());
    }

    @Test
    @DisplayName("재선점으로 토큰이 무효해져 실패 보고가 거부되면(영향 행 0) 재시도하거나 승격하지 않는다")
    void dispatchOnce_DiscardsStaleFailureReportWhenClaimAlreadyExpired() {
        ContentSeedExecution due = execution(19L, CURRENT_WEEK_START, 0);
        when(repository.findNextPending(NOW)).thenReturn(Optional.of(due));
        when(repository.claimPending(eq(19L), anyString(), eq(NOW))).thenReturn(1);
        when(repository.scheduleRetry(anyLong(), anyString(), any())).thenReturn(0);
        runner.failure = new IllegalStateException("생성 실패");

        dispatcher.dispatchOnce(NOW);

        verify(repository).scheduleRetry(eq(19L), anyString(), any());
        verify(repository, never()).markFailed(anyLong(), anyString());
        verify(repository, never()).cancel(anyLong(), anyString());
    }

    @Test
    @DisplayName("disabled 이면 조회조차 하지 않는다")
    void dispatch_DoesNothingWhenDisabled() {
        properties.setEnabled(false);

        dispatcher.dispatch();

        verifyNoInteractions(repository);
        assertThat(runner.handled).isEmpty();
    }

    private ContentSeedExecution execution(Long id, LocalDate weekStart, int attemptCount) {
        return ContentSeedExecution.builder()
                .id(id)
                .weekStart(weekStart)
                .executionType(ContentSeedExecutionType.POST)
                .scheduledAt(NOW.minusHours(1))
                .botMemberId(99L)
                .status(ContentSeedExecutionStatus.PENDING)
                .attemptCount(attemptCount)
                .build();
    }

    private ContentSeedExecution running(Long id, LocalDate weekStart, int attemptCount) {
        return ContentSeedExecution.builder()
                .id(id)
                .weekStart(weekStart)
                .executionType(ContentSeedExecutionType.POST)
                .scheduledAt(NOW.minusHours(1))
                .botMemberId(99L)
                .status(ContentSeedExecutionStatus.RUNNING)
                .claimToken("stale-token")
                .claimedAt(NOW.minusMinutes(30))
                .attemptCount(attemptCount)
                .build();
    }

    private static final class RecordingSingleItemRunner implements ContentSeedSingleItemRunner {

        private final List<ContentSeedExecutionClaim> handled = new ArrayList<>();
        private RuntimeException failure;

        @Override
        public void run(ContentSeedExecution execution, ContentSeedExecutionClaim claim) {
            if (failure != null) throw failure;
            handled.add(claim);
        }
    }
}
