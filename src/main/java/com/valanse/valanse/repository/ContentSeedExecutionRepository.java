package com.valanse.valanse.repository;

import com.valanse.valanse.domain.ContentSeedExecution;
import com.valanse.valanse.domain.enums.ContentSeedExecutionStatus;
import com.valanse.valanse.domain.enums.ContentSeedExecutionType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * 주간 콘텐츠 시드 실행 계획 행을 조회하고 선점하는 리포지토리 코드입니다.
 * 선점은 JPA 변경 감지가 아니라 조건부 UPDATE 로 수행해, 여러 인스턴스가 같은 행을 집으려 할 때
 * 먼저 커밋한 쪽만 1행을 갱신하도록 합니다.
 *
 * <p><b>상태 전이 메서드마다 {@code @Transactional}(REQUIRED) 을 붙이는 이유</b>: 디스패처는 자신에게
 * 트랜잭션 경계를 두지 않습니다 — 경계를 두면 AI 생성 시간 동안 DB 트랜잭션이 열린 채 남습니다(D4 [HARD]).
 * 그래서 디스패처가 호출할 때는 열린 트랜잭션이 없고, {@code @Modifying} 쿼리는 그 상태에서
 * {@code TransactionRequiredException} 으로 실패합니다. REQUIRED 를 걸면 전이 1건이 그 자리에서
 * 열고 닫히는 한 문장 너비의 트랜잭션이 되고(선점이 생성 시작 전에 커밋돼야 다른 인스턴스에게 보입니다),
 * 반대로 호출자가 이미 트랜잭션을 들고 있으면(계획 생성기의 취소, 저장 트랜잭션의 완료 전이) 그 트랜잭션에
 * 참여해 원자성이 유지됩니다. 특히 {@link #completeClaimed} 는 콘텐츠 저장과 같은 트랜잭션이어야 하므로
 * 독립 트랜잭션(REQUIRES_NEW)으로 바꾸면 안 됩니다.
 */
public interface ContentSeedExecutionRepository extends JpaRepository<ContentSeedExecution, Long> {

    List<ContentSeedExecution> findByWeekStartAndExecutionTypeOrderByScheduledAtAsc(
            LocalDate weekStart,
            ContentSeedExecutionType executionType
    );

    List<ContentSeedExecution> findByWeekStartOrderByScheduledAtAsc(LocalDate weekStart);

    /** 주간 계획 생성의 멱등 판정 — 이번 주 행이 이미 있으면 재생성하지 않습니다. */
    boolean existsByWeekStart(LocalDate weekStart);

    /**
     * 지난 주차의 미완료 행 목록 — 주간 계획 생성기가 주 전환 시점에 일괄 취소할 대상입니다.
     * 취소는 행마다 새 {@code claim_token} 을 발급해야 하므로 일괄 UPDATE 가 아니라 이 조회 + 행별 {@link #cancel} 로 수행합니다.
     */
    List<ContentSeedExecution> findByWeekStartLessThanAndStatusIn(
            LocalDate weekStart,
            Collection<ContentSeedExecutionStatus> statuses
    );

    /**
     * 신규 선점(PENDING → RUNNING). 영향 행이 1이면 이 인스턴스가 선점에 성공한 것입니다.
     */
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
            UPDATE content_seed_execution
               SET status = 'RUNNING',
                   claim_token = :claimToken,
                   claimed_at = :now,
                   attempt_count = attempt_count + 1
             WHERE id = :id
               AND status = 'PENDING'
            """, nativeQuery = true)
    int claimPending(
            @Param("id") Long id,
            @Param("claimToken") String claimToken,
            @Param("now") LocalDateTime now
    );

    /**
     * 타임아웃된 RUNNING 행 재선점. 상태는 RUNNING 으로 두고 토큰만 갈아끼워,
     * 옛 토큰을 들고 늦게 돌아온 작업자의 저장이 거부되게 합니다.
     *
     * <p>{@code attempt_count < :maxAttempts} 가드가 재시도 예산을 재선점 경로에도 적용합니다.
     * 이 가드가 없으면 작업자가 예외를 던지지 않고 멈춘 경우(응답 없는 AI 호출, 교착, 프로세스 강제 종료)
     * 재시도 회계가 도는 실패 처리 경로를 아예 거치지 않으므로, 타임아웃마다 무한히 재선점되어
     * "최초 1회 + 재시도 2회" 예산을 넘깁니다. 이 조건으로 제외된 행은 {@link #failTimedOutExhausted} 가 종료합니다.
     *
     * @param claimedBefore 이 시각 이전에 선점된 행만 재선점 대상(= now - 타임아웃)
     * @param maxAttempts   재시도 예산(소진한 행은 재선점하지 않습니다)
     */
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
            UPDATE content_seed_execution
               SET claim_token = :claimToken,
                   claimed_at = :now,
                   attempt_count = attempt_count + 1
             WHERE id = :id
               AND status = 'RUNNING'
               AND claimed_at < :claimedBefore
               AND attempt_count < :maxAttempts
            """, nativeQuery = true)
    int reclaimTimedOut(
            @Param("id") Long id,
            @Param("claimToken") String claimToken,
            @Param("now") LocalDateTime now,
            @Param("claimedBefore") LocalDateTime claimedBefore,
            @Param("maxAttempts") int maxAttempts
    );

    /**
     * 재시도 예산을 소진한 채 타임아웃된 RUNNING 행을 최종 실패로 종료합니다.
     * {@link #reclaimTimedOut} 의 예산 가드가 제외한 행은 아무도 집지 않으므로, 이 전이가 없으면 영구히 RUNNING 으로 남습니다.
     *
     * <p>{@link #cancel} 과 같은 이유로 토큰 가드가 필요 없습니다 — 경과 시간과 소진된 예산만으로 판정하는 종료 전이이고,
     * 옛 토큰을 들고 늦게 돌아온 작업자의 저장은 {@link #completeClaimed} 의 {@code status = 'RUNNING'} 가드가 막습니다.
     *
     * @param claimedBefore 이 시각 이전에 선점된 행만 대상(= now - 타임아웃)
     * @param maxAttempts   재시도 예산(이 횟수에 도달한 행만 종료 대상)
     */
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
            UPDATE content_seed_execution
               SET status = 'FAILED',
                   claim_token = NULL
             WHERE id = :id
               AND status = 'RUNNING'
               AND claimed_at < :claimedBefore
               AND attempt_count >= :maxAttempts
            """, nativeQuery = true)
    int failTimedOutExhausted(
            @Param("id") Long id,
            @Param("claimedBefore") LocalDateTime claimedBefore,
            @Param("maxAttempts") int maxAttempts
    );

    /**
     * 최종 저장의 완료 전이. 토큰 일치와 {@code status = 'RUNNING'} 가드를 함께 걸어,
     * 재선점으로 토큰이 바뀐 행(옛 토큰)과 취소된 행(RUNNING 아님)을 모두 거부합니다.
     * 영향 행이 0이면 호출자가 저장 트랜잭션 전체를 롤백해야 합니다 — 그래야 늦게 돌아온 작업자의 콘텐츠가 영속되지 않습니다.
     */
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
            UPDATE content_seed_execution
               SET status = 'COMPLETED',
                   result_entity_id = :resultEntityId
             WHERE id = :id
               AND claim_token = :claimToken
               AND status = 'RUNNING'
            """, nativeQuery = true)
    int completeClaimed(
            @Param("id") Long id,
            @Param("claimToken") String claimToken,
            @Param("resultEntityId") Long resultEntityId
    );

    /**
     * 만료 주차 행 취소. 취소하면서 {@code claim_token} 을 재발급해, 그 행을 선점한 채 돌아온 작업자의 저장을 거부합니다.
     * {@code status IN ('PENDING','RUNNING')} 조건부이므로 계획 생성기와 디스패처가 같은 행을 중복 취소해도 영향 행 0으로 무해합니다.
     */
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
            UPDATE content_seed_execution
               SET status = 'CANCELLED',
                   claim_token = :claimToken
             WHERE id = :id
               AND status IN ('PENDING', 'RUNNING')
            """, nativeQuery = true)
    int cancel(@Param("id") Long id, @Param("claimToken") String claimToken);

    /**
     * 실패한 행의 재시도 예약. 그 자리에서 대기하지 않고 상태를 PENDING 으로 되돌려 다음 틱이 자연스럽게 다시 집게 합니다.
     * 토큰을 비워 두므로 실패한 시도가 뒤늦게 완료 전이를 시도해도 거부됩니다.
     *
     * <p>토큰 가드가 {@link #completeClaimed} 와 같은 이유로 필요합니다 — 이 행이 재선점되었다면 실패를 보고하는 작업자는
     * 이미 그 행의 소유자가 아니므로, 상태 가드만으로는 재선점한 작업자의 진행 중인 RUNNING 행을 PENDING 으로 되돌려 버립니다.
     * 영향 행이 0이면 이 작업자의 뒤늦은 실패 보고는 그대로 폐기합니다(재시도·승격 없음).
     */
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
            UPDATE content_seed_execution
               SET status = 'PENDING',
                   next_attempt_at = :nextAttemptAt,
                   claim_token = NULL
             WHERE id = :id
               AND claim_token = :claimToken
               AND status = 'RUNNING'
            """, nativeQuery = true)
    int scheduleRetry(
            @Param("id") Long id,
            @Param("claimToken") String claimToken,
            @Param("nextAttemptAt") LocalDateTime nextAttemptAt
    );

    /**
     * 재시도 예산(최초 1 + 재시도 2 = 3회)을 소진한 행을 최종 실패로 종료합니다.
     * {@link #scheduleRetry} 와 같은 이유로 토큰 가드를 함께 걸어, 재선점된 행을 옛 작업자가 FAILED 로 끝내지 못하게 합니다.
     */
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
            UPDATE content_seed_execution
               SET status = 'FAILED',
                   claim_token = NULL
             WHERE id = :id
               AND claim_token = :claimToken
               AND status = 'RUNNING'
            """, nativeQuery = true)
    int markFailed(@Param("id") Long id, @Param("claimToken") String claimToken);

    /**
     * 디스패처의 신규 선점 후보 1건 — 예약 시각이 지나고 재시도 대기도 끝난 PENDING 행 중 가장 오래된 행입니다.
     * 한 틱에 1건만 처리하므로 조회도 1건으로 제한합니다.
     */
    @Query(value = """
            SELECT * FROM content_seed_execution
             WHERE status = 'PENDING'
               AND scheduled_at <= :now
               AND (next_attempt_at IS NULL OR next_attempt_at <= :now)
             ORDER BY scheduled_at ASC
             LIMIT 1
            """, nativeQuery = true)
    Optional<ContentSeedExecution> findNextPending(@Param("now") LocalDateTime now);

    /**
     * 디스패처의 재선점 후보 1건 — {@code claimed_at} 이 타임아웃을 넘긴 RUNNING 행 중 가장 오래된 행입니다.
     *
     * @param claimedBefore 이 시각 이전에 선점된 행만 후보(= now - 타임아웃)
     */
    @Query(value = """
            SELECT * FROM content_seed_execution
             WHERE status = 'RUNNING'
               AND claimed_at < :claimedBefore
             ORDER BY claimed_at ASC
             LIMIT 1
            """, nativeQuery = true)
    Optional<ContentSeedExecution> findNextTimedOutRunning(@Param("claimedBefore") LocalDateTime claimedBefore);
}
