package com.valanse.valanse.service.ContentSeedService;

import com.valanse.valanse.common.config.ContentSeedProperties;
import com.valanse.valanse.domain.ContentSeedExecution;
import com.valanse.valanse.repository.ContentSeedExecutionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.TemporalAdjusters;
import java.util.Optional;
import java.util.UUID;

// 예약된 실행 행을 1분 간격으로 한 틱에 1건씩 집어 처리하는 디스패처.
//
// [HARD] 전용 락 이름(contentSeedDispatch)을 쓴다 - ContentSeedScheduler.LOCK_NAME
// ("contentSeedRun")은 관리자 수동 실행이 lockAtMostFor=PT2H로 함께 점유하므로, 그 락을
// 공유하면 (a) 수동 실행 1회가 최대 2시간 동안 모든 예약 건 처리를 멈추고, (b) 한 틱
// 작업량(생성 1회분)에 2시간 락이 걸려 그 인스턴스가 죽으면 2시간 동안 아무 인스턴스도
// 그 틱을 못 집는다. 두 락은 서로를 차단하지 않는다.
//
// lockAtMostFor(PT5M)는 RUNNING 재선점 타임아웃(CLAIM_TIMEOUT)과 같은 크기로 맞춘다 -
// ShedLock 락이 먼저 풀렸는데 행이 아직 RUNNING으로 묶여 있으면 아무도 그 행을 못 집는
// 공백이 생기고, 반대로 더 길면 재선점 가능 시점에 틱이 안 돌아 공백이 생긴다.
//
// ShedLock은 "같은 틱을 여러 인스턴스가 동시에 안 돈다"만 보장하므로, 행 단위 선점은
// 조건부 UPDATE의 영향 행 수로 별도 판정한다.
@Slf4j
@Component
@RequiredArgsConstructor
public class ContentSeedDispatcher {

    public static final String LOCK_NAME = "contentSeedDispatch";

    /** RUNNING 재선점 타임아웃. ShedLock lockAtMostFor와 같은 크기여야 한다. */
    static final Duration CLAIM_TIMEOUT = Duration.ofMinutes(5);

    /** 실패 후 다음 시도까지의 간격. 그 자리에서 대기하지 않고 next_attempt_at으로만 기록한다. */
    static final Duration RETRY_BACKOFF = Duration.ofMinutes(2);

    /** 최초 1회 + 재시도 2회. */
    static final int MAX_ATTEMPTS = 3;

    private final ContentSeedExecutionRepository executionRepository;
    private final ContentSeedSingleItemRunner singleItemRunner;
    private final ContentSeedProperties properties;
    private final Clock clock;

    @Scheduled(
            cron = "${content-seed.dispatch-cron:0 * * * * *}",
            zone = "${content-seed.zone:Asia/Seoul}"
    )
    @SchedulerLock(
            name = LOCK_NAME,
            lockAtMostFor = "${content-seed.dispatch-lock-at-most-for:PT5M}"
    )
    public void dispatch() {
        if (!properties.isEnabled()) return;
        dispatchOnce(LocalDateTime.now(clock));
    }

    // 한 틱에 한 건만 처리한다 - 밀린 건이 한꺼번에 쏟아지지 않게 하는 장치.
    void dispatchOnce(LocalDateTime now) {
        Claimed claimed = claimNext(now);
        if (claimed == null) return;

        ContentSeedExecution execution = claimed.execution();
        // 월요일 00:00~04:00 사이에는 아직 계획 생성기가 지난주 건을 취소하지 않았을 수 있으므로,
        // 디스패처가 스스로 만료 주차 건을 걸러내고 취소한다(취소 시 토큰 재발급 - 되살림 방지 보조 방어선).
        if (!currentWeekStart(now).equals(execution.getWeekStart())) {
            executionRepository.cancel(execution.getId(), newClaimToken());
            log.info("만료 주차 실행 행을 취소했습니다. id={}, weekStart={}",
                    execution.getId(), execution.getWeekStart());
            return;
        }

        try {
            singleItemRunner.run(execution, claimed.claim());
        } catch (Exception e) {
            handleFailure(execution, claimed.claim().claimToken(), claimed.attemptsAfterClaim(), now, e);
        }
    }

    // 신규 선점을 먼저 시도하고, 집을 PENDING 행이 없으면 타임아웃된 RUNNING 행을 재선점한다.
    // 조건부 UPDATE의 영향 행이 0이면 다른 인스턴스가 먼저 집은 것이므로 이 틱은 비워 둔다.
    private Claimed claimNext(LocalDateTime now) {
        String claimToken = newClaimToken();

        Optional<ContentSeedExecution> pending = executionRepository.findNextPending(now);
        if (pending.isPresent()) {
            ContentSeedExecution candidate = pending.get();
            if (executionRepository.claimPending(candidate.getId(), claimToken, now) == 1) {
                return toClaimed(candidate, claimToken);
            }
            return null;
        }

        LocalDateTime claimedBefore = now.minus(CLAIM_TIMEOUT);
        Optional<ContentSeedExecution> timedOut = executionRepository.findNextTimedOutRunning(claimedBefore);
        if (timedOut.isPresent()) {
            ContentSeedExecution candidate = timedOut.get();
            // 작업자가 예외를 던지지 않고 멈추면 실패 처리 경로를 거치지 않으므로, 재시도 예산 판정을
            // 재선점 경로에서도 해야 한다. 예산을 소진한 행은 다시 집지 않고 여기서 최종 실패로 끝낸다 -
            // 그러지 않으면 아무도 집지 않는 RUNNING 행으로 영구히 남는다.
            if (candidate.getAttemptCount() >= MAX_ATTEMPTS) {
                if (executionRepository.failTimedOutExhausted(candidate.getId(), claimedBefore, MAX_ATTEMPTS) == 1) {
                    log.warn("타임아웃된 실행 행이 재시도 예산을 소진해 실패로 종료합니다. id={}, attempts={}",
                            candidate.getId(), candidate.getAttemptCount());
                }
                return null;
            }
            if (executionRepository.reclaimTimedOut(candidate.getId(), claimToken, now, claimedBefore, MAX_ATTEMPTS) == 1) {
                return toClaimed(candidate, claimToken);
            }
        }
        return null;
    }

    // 실패 시 그 자리에서 대기(sleep)하지 않는다. 예산이 남았으면 상태를 PENDING으로 되돌리고
    // next_attempt_at만 기록해 다음 틱이 자연스럽게 다시 집게 하고, 소진했으면 FAILED로 끝낸다.
    //
    // 두 전이 모두 선점 토큰을 함께 넘긴다 - 이 작업자가 생성에 오래 걸려 그 사이 다른 틱이 행을
    // 재선점했다면, 토큰이 안 맞아 영향 행 0이 되고 그 보고는 폐기된다. 재시도하거나 승격하지 않는다:
    // 그 행은 이미 다른 작업자의 것이고, 그쪽이 자기 결과를 자기 토큰으로 책임진다.
    private void handleFailure(
            ContentSeedExecution execution,
            String claimToken,
            int attemptsAfterClaim,
            LocalDateTime now,
            Exception cause) {
        if (attemptsAfterClaim >= MAX_ATTEMPTS) {
            if (executionRepository.markFailed(execution.getId(), claimToken) == 0) {
                logStaleFailureReport(execution, attemptsAfterClaim, cause);
                return;
            }
            log.warn("실행 행의 재시도 예산을 소진해 실패로 종료합니다. id={}, attempts={}",
                    execution.getId(), attemptsAfterClaim, cause);
            return;
        }
        if (executionRepository.scheduleRetry(execution.getId(), claimToken, now.plus(RETRY_BACKOFF)) == 0) {
            logStaleFailureReport(execution, attemptsAfterClaim, cause);
            return;
        }
        log.warn("실행 행 처리가 실패해 재시도를 예약했습니다. id={}, attempts={}",
                execution.getId(), attemptsAfterClaim, cause);
    }

    private void logStaleFailureReport(ContentSeedExecution execution, int attemptsAfterClaim, Exception cause) {
        log.info("선점이 이미 만료된 행의 실패 보고라 반영하지 않습니다. id={}, attempts={}",
                execution.getId(), attemptsAfterClaim, cause);
    }

    // 선점 UPDATE가 attempt_count를 1 올리므로, 선점 직후 시도 횟수는 조회 시점 + 1이다.
    private Claimed toClaimed(ContentSeedExecution candidate, String claimToken) {
        return new Claimed(
                candidate,
                new ContentSeedExecutionClaim(candidate.getId(), claimToken, candidate.getBotMemberId()),
                candidate.getAttemptCount() + 1);
    }

    private LocalDate currentWeekStart(LocalDateTime now) {
        return now.toLocalDate().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
    }

    private String newClaimToken() {
        return UUID.randomUUID().toString();
    }

    private record Claimed(
            ContentSeedExecution execution,
            ContentSeedExecutionClaim claim,
            int attemptsAfterClaim
    ) {
    }
}
