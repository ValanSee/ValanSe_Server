package com.valanse.valanse.repository;

import com.valanse.valanse.domain.ContentSeedExecution;
import com.valanse.valanse.domain.enums.ContentSeedExecutionType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 주간 콘텐츠 시드 실행 계획 행을 조회하고 선점하는 리포지토리 코드입니다.
 * 선점은 JPA 변경 감지가 아니라 조건부 UPDATE 로 수행해, 여러 인스턴스가 같은 행을 집으려 할 때
 * 먼저 커밋한 쪽만 1행을 갱신하도록 합니다.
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
     * 신규 선점(PENDING → RUNNING). 영향 행이 1이면 이 인스턴스가 선점에 성공한 것입니다.
     */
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
     * @param claimedBefore 이 시각 이전에 선점된 행만 재선점 대상(= now - 타임아웃)
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
            UPDATE content_seed_execution
               SET claim_token = :claimToken,
                   claimed_at = :now,
                   attempt_count = attempt_count + 1
             WHERE id = :id
               AND status = 'RUNNING'
               AND claimed_at < :claimedBefore
            """, nativeQuery = true)
    int reclaimTimedOut(
            @Param("id") Long id,
            @Param("claimToken") String claimToken,
            @Param("now") LocalDateTime now,
            @Param("claimedBefore") LocalDateTime claimedBefore
    );
}
