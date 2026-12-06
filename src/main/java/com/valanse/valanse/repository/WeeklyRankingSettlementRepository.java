package com.valanse.valanse.repository;

import com.valanse.valanse.domain.WeeklyRankingSettlement;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDate;

/**
 * 주간 랭킹 정산 완료 표시(WeeklyRankingSettlement)를 조회하고 저장하는 Spring Data JPA 리포지토리 코드입니다.
 */
public interface WeeklyRankingSettlementRepository extends JpaRepository<WeeklyRankingSettlement, LocalDate> {
}
