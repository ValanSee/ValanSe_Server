package com.valanse.valanse.repository;

import com.valanse.valanse.domain.WeeklyRankingResult;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;

/**
 * 주간 랭킹 정산 결과(WeeklyRankingResult)를 조회하고 저장하는 Spring Data JPA 리포지토리 코드입니다.
 */
public interface WeeklyRankingResultRepository extends JpaRepository<WeeklyRankingResult, Long> {

    List<WeeklyRankingResult> findByWeekStartOrderByRankingAsc(LocalDate weekStart);

    /** 회원 탈퇴 여부 확인을 위해 member 를 함께 가져옵니다. 회원이 삭제돼 member_id 가 NULL 인 행도 포함합니다. */
    @Query("select r from WeeklyRankingResult r left join fetch r.member where r.weekStart = :weekStart order by r.ranking asc")
    List<WeeklyRankingResult> findWithMemberByWeekStart(@Param("weekStart") LocalDate weekStart);
}
