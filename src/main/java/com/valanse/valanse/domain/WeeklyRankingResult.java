package com.valanse.valanse.domain;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDate;
import java.time.LocalDateTime;

@Entity
@Table(
        name = "weekly_ranking_result",
        uniqueConstraints = {
                @UniqueConstraint(name = "uk_weekly_ranking_result_week_ranking", columnNames = {"week_start", "ranking"})
        }
)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Builder
/**
 * 주간 포인트 랭킹 정산 결과(주 시작일, 순위, 닉네임 스냅샷, 주간 포인트, 보상)를 저장하는 JPA 도메인 엔티티 코드입니다.
 */
public class WeeklyRankingResult {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "week_start", nullable = false)
    private LocalDate weekStart;

    @Column(name = "ranking", nullable = false)
    private int ranking;

    // 회원이 삭제되면 DB 에서 NULL 로 바뀐다(ON DELETE SET NULL)
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "member_id")
    private Member member;

    @Column(name = "nickname_snapshot", nullable = false, length = 50)
    private String nicknameSnapshot;

    @Column(name = "points", nullable = false)
    private long points;

    @Column(name = "reward_point", nullable = false)
    private int rewardPoint;

    @Column(name = "title_id")
    private Long titleId;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;
}
