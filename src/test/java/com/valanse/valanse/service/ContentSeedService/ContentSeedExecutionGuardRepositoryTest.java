package com.valanse.valanse.service.ContentSeedService;

import com.valanse.valanse.domain.ContentSeedExecution;
import com.valanse.valanse.domain.enums.ContentSeedExecutionStatus;
import com.valanse.valanse.domain.enums.ContentSeedExecutionType;
import com.valanse.valanse.repository.ContentSeedExecutionRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;

import static com.valanse.valanse.service.ContentSeedService.ContentSeedDispatcher.MAX_ATTEMPTS;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * 완료 전이 가드와 취소·재시도 전이 쿼리를 검증합니다(SPEC-CONTENT-361 M2).
 * 모든 전이는 JPA 변경 감지가 아니라 조건부 UPDATE 의 영향 행 수로만 판정합니다.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class ContentSeedExecutionGuardRepositoryTest {

    private static final LocalDate WEEK_START = LocalDate.of(2026, 11, 30);
    private static final LocalDateTime SCHEDULED_AT = LocalDateTime.of(2026, 12, 1, 9, 0);

    @Autowired private ContentSeedExecutionRepository repository;

    @Test
    @DisplayName("토큰과 RUNNING 상태가 모두 맞으면 완료 전이가 1행을 갱신한다")
    void completeClaimed_SucceedsWhenTokenAndRunningStatusMatch() {
        ContentSeedExecution running = save(running("token-1", SCHEDULED_AT));

        assertThat(repository.completeClaimed(running.getId(), "token-1", 42L)).isEqualTo(1);

        ContentSeedExecution completed = repository.findById(running.getId()).orElseThrow();
        assertThat(completed.getStatus()).isEqualTo(ContentSeedExecutionStatus.COMPLETED);
        assertThat(completed.getResultEntityId()).isEqualTo(42L);
    }

    @Test
    @DisplayName("재선점으로 토큰이 바뀐 뒤 옛 토큰으로 완료를 시도하면 영향 행이 0이다 (AC-006)")
    void completeClaimed_RejectsStaleTokenAfterReclaim() {
        ContentSeedExecution running = save(running("token-A", SCHEDULED_AT));
        LocalDateTime now = SCHEDULED_AT.plusMinutes(10);
        repository.reclaimTimedOut(running.getId(), "token-B", now, now.minusMinutes(5), MAX_ATTEMPTS);

        assertThat(repository.completeClaimed(running.getId(), "token-A", 42L)).isZero();

        ContentSeedExecution unchanged = repository.findById(running.getId()).orElseThrow();
        assertThat(unchanged.getStatus()).isEqualTo(ContentSeedExecutionStatus.RUNNING);
        assertThat(unchanged.getResultEntityId()).isNull();
    }

    @Test
    @DisplayName("취소된 행은 옛 토큰으로도 새 토큰으로도 완료 전이가 거부된다 (AC-007)")
    void completeClaimed_RejectsCancelledRowUnderBothGuards() {
        ContentSeedExecution running = save(running("token-A", SCHEDULED_AT));

        assertThat(repository.cancel(running.getId(), "token-cancelled")).isEqualTo(1);

        // 상태 가드 단독: 취소 전이가 재발급한 토큰이 일치해도 status 가 RUNNING 이 아니므로 거부된다.
        assertThat(repository.completeClaimed(running.getId(), "token-cancelled", 42L)).isZero();
        // 토큰 가드 단독: 작업자가 들고 있는 옛 토큰은 재발급으로 이미 무효가 되었다.
        assertThat(repository.completeClaimed(running.getId(), "token-A", 42L)).isZero();

        ContentSeedExecution cancelled = repository.findById(running.getId()).orElseThrow();
        assertThat(cancelled.getStatus()).isEqualTo(ContentSeedExecutionStatus.CANCELLED);
        assertThat(cancelled.getClaimToken()).isEqualTo("token-cancelled");
        assertThat(cancelled.getResultEntityId()).isNull();
    }

    @Test
    @DisplayName("취소는 PENDING·RUNNING 행에만 적용되고 중복 취소 시도는 영향 행 0으로 무해하다")
    void cancel_AppliesOnlyToPendingOrRunningAndIsIdempotent() {
        ContentSeedExecution pending = save(pending(WEEK_START, SCHEDULED_AT));
        ContentSeedExecution completed = save(completed());

        assertThat(repository.cancel(pending.getId(), "token-1")).isEqualTo(1);
        assertThat(repository.cancel(pending.getId(), "token-2")).isZero();
        assertThat(repository.cancel(completed.getId(), "token-3")).isZero();

        assertThat(repository.findById(pending.getId()).orElseThrow().getClaimToken()).isEqualTo("token-1");
        assertThat(repository.findById(completed.getId()).orElseThrow().getStatus())
                .isEqualTo(ContentSeedExecutionStatus.COMPLETED);
    }

    @Test
    @DisplayName("재시도 예약은 상태를 PENDING 으로 되돌리고 토큰을 무효화한다 (AC-010)")
    void scheduleRetry_ReturnsRowToPendingAndInvalidatesToken() {
        ContentSeedExecution running = save(running("token-1", SCHEDULED_AT));
        LocalDateTime nextAttemptAt = SCHEDULED_AT.plusMinutes(2);

        assertThat(repository.scheduleRetry(running.getId(), "token-1", nextAttemptAt)).isEqualTo(1);

        ContentSeedExecution retried = repository.findById(running.getId()).orElseThrow();
        assertThat(retried.getStatus()).isEqualTo(ContentSeedExecutionStatus.PENDING);
        assertThat(retried.getNextAttemptAt()).isEqualTo(nextAttemptAt);
        assertThat(retried.getClaimToken()).isNull();
        assertThat(repository.completeClaimed(running.getId(), "token-1", 42L)).isZero();
    }

    @Test
    @DisplayName("재시도 예산을 소진하면 FAILED 로 종료된다 (AC-010)")
    void markFailed_TerminatesRunningRow() {
        ContentSeedExecution running = save(running("token-1", SCHEDULED_AT));

        assertThat(repository.markFailed(running.getId(), "token-1")).isEqualTo(1);

        assertThat(repository.findById(running.getId()).orElseThrow().getStatus())
                .isEqualTo(ContentSeedExecutionStatus.FAILED);
        assertThat(repository.markFailed(running.getId(), "token-1")).isZero();
    }

    @Test
    @DisplayName("재선점으로 토큰이 바뀐 뒤 옛 토큰으로 재시도를 예약하면 영향 행이 0이다")
    void scheduleRetry_RejectsStaleTokenAfterReclaim() {
        ContentSeedExecution running = save(running("token-A", SCHEDULED_AT));
        LocalDateTime now = SCHEDULED_AT.plusMinutes(10);
        assertThat(repository.reclaimTimedOut(running.getId(), "token-B", now, now.minusMinutes(5), MAX_ATTEMPTS))
                .isEqualTo(1);

        assertThat(repository.scheduleRetry(running.getId(), "token-A", now.plusMinutes(2))).isZero();

        // 재선점한 작업자(token-B)의 진행 중인 행이 옛 작업자의 뒤늦은 실패 보고로 훼손되지 않아야 한다.
        ContentSeedExecution unchanged = repository.findById(running.getId()).orElseThrow();
        assertThat(unchanged.getStatus()).isEqualTo(ContentSeedExecutionStatus.RUNNING);
        assertThat(unchanged.getClaimToken()).isEqualTo("token-B");
        assertThat(unchanged.getNextAttemptAt()).isNull();
    }

    @Test
    @DisplayName("재선점으로 토큰이 바뀐 뒤 옛 토큰으로 최종 실패를 기록하면 영향 행이 0이다")
    void markFailed_RejectsStaleTokenAfterReclaim() {
        ContentSeedExecution running = save(running("token-A", SCHEDULED_AT));
        LocalDateTime now = SCHEDULED_AT.plusMinutes(10);
        assertThat(repository.reclaimTimedOut(running.getId(), "token-B", now, now.minusMinutes(5), MAX_ATTEMPTS))
                .isEqualTo(1);

        assertThat(repository.markFailed(running.getId(), "token-A")).isZero();

        ContentSeedExecution unchanged = repository.findById(running.getId()).orElseThrow();
        assertThat(unchanged.getStatus()).isEqualTo(ContentSeedExecutionStatus.RUNNING);
        assertThat(unchanged.getClaimToken()).isEqualTo("token-B");
    }

    @Test
    @DisplayName("재시도 예산을 이미 소진한 행은 타임아웃되어도 재선점되지 않는다 (AC-012)")
    void reclaimTimedOut_StopsOnceAttemptBudgetIsExhausted() {
        LocalDateTime now = SCHEDULED_AT.plusHours(1);
        ContentSeedExecution exhausted = save(runningWithAttempts("token-A", now.minusMinutes(30), MAX_ATTEMPTS));

        assertThat(repository.reclaimTimedOut(exhausted.getId(), "token-B", now, now.minusMinutes(5), MAX_ATTEMPTS))
                .isZero();

        ContentSeedExecution unchanged = repository.findById(exhausted.getId()).orElseThrow();
        assertThat(unchanged.getClaimToken()).isEqualTo("token-A");
        assertThat(unchanged.getAttemptCount()).isEqualTo(MAX_ATTEMPTS);
    }

    @Test
    @DisplayName("예산을 소진한 채 타임아웃된 행은 최종 실패로 종료되어 영구 RUNNING 으로 남지 않는다 (AC-012)")
    void failTimedOutExhausted_TerminatesStuckRowAtBudgetCeiling() {
        LocalDateTime now = SCHEDULED_AT.plusHours(1);
        LocalDateTime claimedBefore = now.minusMinutes(5);
        ContentSeedExecution exhausted = save(runningWithAttempts("token-A", now.minusMinutes(30), MAX_ATTEMPTS));

        assertThat(repository.failTimedOutExhausted(exhausted.getId(), claimedBefore, MAX_ATTEMPTS)).isEqualTo(1);

        ContentSeedExecution failed = repository.findById(exhausted.getId()).orElseThrow();
        assertThat(failed.getStatus()).isEqualTo(ContentSeedExecutionStatus.FAILED);
        assertThat(failed.getClaimToken()).isNull();
        // 옛 토큰을 들고 늦게 돌아온 작업자의 저장은 status 가드가 계속 막는다(취소 되살림 방지와 같은 보호).
        assertThat(repository.completeClaimed(exhausted.getId(), "token-A", 42L)).isZero();
    }

    @Test
    @DisplayName("예산이 남았거나 타임아웃 전인 행은 종료 전이 대상이 아니다 (AC-012)")
    void failTimedOutExhausted_SkipsRowsWithRemainingBudgetOrFreshClaim() {
        LocalDateTime now = SCHEDULED_AT.plusHours(1);
        LocalDateTime claimedBefore = now.minusMinutes(5);
        ContentSeedExecution withBudget = save(runningWithAttempts("token-A", now.minusMinutes(30), MAX_ATTEMPTS - 1));
        ContentSeedExecution freshClaim = save(runningWithAttempts("token-B", now.minusMinutes(1), MAX_ATTEMPTS));

        assertThat(repository.failTimedOutExhausted(withBudget.getId(), claimedBefore, MAX_ATTEMPTS)).isZero();
        assertThat(repository.failTimedOutExhausted(freshClaim.getId(), claimedBefore, MAX_ATTEMPTS)).isZero();

        assertThat(repository.findById(withBudget.getId()).orElseThrow().getStatus())
                .isEqualTo(ContentSeedExecutionStatus.RUNNING);
        assertThat(repository.findById(freshClaim.getId()).orElseThrow().getStatus())
                .isEqualTo(ContentSeedExecutionStatus.RUNNING);
    }

    @Test
    @DisplayName("신규 선점 후보는 예약 시각이 지나고 재시도 대기가 끝난 PENDING 행 중 가장 오래된 1건이다")
    void findNextPending_PicksOldestDueRowAndSkipsFutureNextAttempt() {
        LocalDateTime now = LocalDateTime.of(2026, 12, 2, 12, 0);
        ContentSeedExecution future = save(pending(WEEK_START, now.plusHours(1)));
        ContentSeedExecution backingOff = save(pendingWithNextAttempt(now.minusHours(3), now.plusMinutes(5)));
        ContentSeedExecution due = save(pending(WEEK_START, now.minusHours(2)));
        ContentSeedExecution olderDue = save(pending(WEEK_START, now.minusHours(4)));

        assertThat(repository.findNextPending(now)).get()
                .extracting(ContentSeedExecution::getId)
                .isEqualTo(olderDue.getId());

        // 예약 시각이 미래인 행과 next_attempt_at 이 미래인 행은 후보에서 제외된다.
        repository.cancel(olderDue.getId(), "x");
        repository.cancel(due.getId(), "y");
        assertThat(repository.findNextPending(now)).isEmpty();
        assertThat(repository.findById(future.getId()).orElseThrow().getStatus())
                .isEqualTo(ContentSeedExecutionStatus.PENDING);
        assertThat(repository.findById(backingOff.getId()).orElseThrow().getStatus())
                .isEqualTo(ContentSeedExecutionStatus.PENDING);
    }

    @Test
    @DisplayName("재선점 후보는 claimed_at 이 타임아웃을 넘긴 RUNNING 행 중 가장 오래된 1건이다")
    void findNextTimedOutRunning_PicksOldestStaleRunningRow() {
        LocalDateTime now = LocalDateTime.of(2026, 12, 2, 12, 0);
        LocalDateTime claimedBefore = now.minusMinutes(5);
        save(running("fresh", now.minusMinutes(1)));
        ContentSeedExecution stale = save(running("stale", now.minusMinutes(30)));
        save(running("less-stale", now.minusMinutes(10)));

        assertThat(repository.findNextTimedOutRunning(claimedBefore)).get()
                .extracting(ContentSeedExecution::getId)
                .isEqualTo(stale.getId());
    }

    private ContentSeedExecution save(ContentSeedExecution execution) {
        return repository.saveAndFlush(execution);
    }

    private ContentSeedExecution pending(LocalDate weekStart, LocalDateTime scheduledAt) {
        return builder().weekStart(weekStart).scheduledAt(scheduledAt)
                .status(ContentSeedExecutionStatus.PENDING).build();
    }

    private ContentSeedExecution pendingWithNextAttempt(LocalDateTime scheduledAt, LocalDateTime nextAttemptAt) {
        return builder().weekStart(WEEK_START).scheduledAt(scheduledAt)
                .status(ContentSeedExecutionStatus.PENDING).nextAttemptAt(nextAttemptAt).attemptCount(1).build();
    }

    private ContentSeedExecution running(String claimToken, LocalDateTime claimedAt) {
        return builder().weekStart(WEEK_START).scheduledAt(SCHEDULED_AT)
                .status(ContentSeedExecutionStatus.RUNNING)
                .claimToken(claimToken).claimedAt(claimedAt).attemptCount(1).build();
    }

    private ContentSeedExecution runningWithAttempts(String claimToken, LocalDateTime claimedAt, int attemptCount) {
        return builder().weekStart(WEEK_START).scheduledAt(SCHEDULED_AT)
                .status(ContentSeedExecutionStatus.RUNNING)
                .claimToken(claimToken).claimedAt(claimedAt).attemptCount(attemptCount).build();
    }

    private ContentSeedExecution completed() {
        return builder().weekStart(WEEK_START).scheduledAt(SCHEDULED_AT)
                .status(ContentSeedExecutionStatus.COMPLETED).attemptCount(1).resultEntityId(7L).build();
    }

    private ContentSeedExecution.ContentSeedExecutionBuilder builder() {
        return ContentSeedExecution.builder()
                .executionType(ContentSeedExecutionType.POST)
                .botMemberId(1L);
    }
}
