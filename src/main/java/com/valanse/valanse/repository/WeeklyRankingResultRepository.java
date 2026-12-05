package com.valanse.valanse.repository;

import com.valanse.valanse.domain.WeeklyRankingResult;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDate;
import java.util.List;

/**
 * 주간 랭킹 정산 결과(WeeklyRankingResult)를 조회하고 저장하는 Spring Data JPA 리포지토리 코드입니다.
 */
public interface WeeklyRankingResultRepository extends JpaRepository<WeeklyRankingResult, Long> {

    List<WeeklyRankingResult> findByWeekStartOrderByRankingAsc(LocalDate weekStart);
}
