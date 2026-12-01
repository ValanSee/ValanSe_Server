package com.valanse.valanse.domain;

import com.valanse.valanse.domain.enums.ContentSeedExecutionStatus;
import com.valanse.valanse.domain.enums.ContentSeedExecutionType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.type.SqlTypes;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 주간 콘텐츠 시드 실행 계획 1건을 저장하는 JPA 도메인 엔티티 코드입니다.
 * 주당 20행(게시글 5 + 댓글 15)이 미리 생성되고, 디스패처가 예약 시각이 지난 행을 한 틱에 1건씩 선점해 처리합니다.
 */
@Entity
@Table(
        name = "content_seed_execution",
        indexes = {
                @Index(name = "idx_content_seed_execution_dispatch", columnList = "status,scheduled_at"),
                @Index(name = "idx_content_seed_execution_week", columnList = "week_start,execution_type")
        }
)
@Getter
@Builder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ContentSeedExecution {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 주차 기준일(Asia/Seoul 월요일). 주차 단위 조회·취소의 키입니다. */
    @Column(name = "week_start", nullable = false)
    private LocalDate weekStart;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "execution_type", nullable = false, length = 16)
    private ContentSeedExecutionType executionType;

    @Column(name = "scheduled_at", nullable = false)
    private LocalDateTime scheduledAt;

    @Column(name = "bot_member_id", nullable = false)
    private Long botMemberId;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false, length = 16)
    private ContentSeedExecutionStatus status;

    /**
     * 선점할 때마다 새로 발급되는 fencing token 입니다.
     * 취소 전이 시에도 재발급해, 그 행을 선점한 채 돌아온 작업자의 저장을 거부합니다.
     */
    @Column(name = "claim_token", length = 36)
    private String claimToken;

    /** 선점 시각. RUNNING 타임아웃 판정에 씁니다. */
    @Column(name = "claimed_at")
    private LocalDateTime claimedAt;

    /** 시도 횟수(최초 1 + 재시도 2 = 최대 3). */
    @Column(name = "attempt_count", nullable = false)
    private int attemptCount;

    @Column(name = "next_attempt_at")
    private LocalDateTime nextAttemptAt;

    /** 트렌드 키워드 시도 대상 여부. */
    @Column(name = "is_trend_attempt", nullable = false)
    private boolean isTrendAttempt;

    /** 게시글 5건 중 정확히 1건만 true 입니다. */
    @Column(name = "is_controversial_post", nullable = false)
    private boolean isControversialPost;

    /** 완료 시 생성된 Vote/Comment id. */
    @Column(name = "result_entity_id")
    private Long resultEntityId;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at")
    private LocalDateTime updatedAt;
}
