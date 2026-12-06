package com.valanse.valanse.domain;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.time.LocalDateTime;

@Entity
@Table(name = "weekly_ranking_settlement")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Builder
/**
 * 주간 포인트 랭킹 정산 완료 표시(주 시작일이 기본키)를 저장하는 JPA 도메인 엔티티 코드입니다.
 */
public class WeeklyRankingSettlement {

    @Id
    @Column(name = "week_start", nullable = false)
    private LocalDate weekStart;

    @Column(name = "settled_at", nullable = false)
    private LocalDateTime settledAt;
}
