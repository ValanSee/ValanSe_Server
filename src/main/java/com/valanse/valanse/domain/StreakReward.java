package com.valanse.valanse.domain;

import com.valanse.valanse.domain.enums.StreakRewardKind;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDate;
import java.time.LocalDateTime;

@Entity
@Table(
        name = "streak_reward",
        uniqueConstraints = {
                @UniqueConstraint(name = "uk_streak_reward_member_kind_date", columnNames = {"member_id", "kind", "achieved_date"})
        }
)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Builder
/**
 * 연속 출석·연속 참여 보너스 지급 이력(종류, 달성일, 포인트, 지급 칭호)을 저장하는 JPA 도메인 엔티티 코드입니다.
 */
public class StreakReward {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "member_id", nullable = false)
    private Member member;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "kind", nullable = false, length = 30)
    private StreakRewardKind kind;

    @Column(name = "achieved_date", nullable = false)
    private LocalDate achievedDate;

    @Column(name = "point", nullable = false)
    private int point;

    @Column(name = "title_id")
    private Long titleId;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;
}
