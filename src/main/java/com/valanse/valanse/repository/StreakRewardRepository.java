package com.valanse.valanse.repository;

import com.valanse.valanse.domain.StreakReward;
import com.valanse.valanse.domain.enums.StreakRewardKind;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDate;

/**
 * 연속 보상 지급 이력(StreakReward)을 조회하고 저장하는 Spring Data JPA 리포지토리 코드입니다.
 */
public interface StreakRewardRepository extends JpaRepository<StreakReward, Long> {

    boolean existsByMember_IdAndKindAndAchievedDate(Long memberId, StreakRewardKind kind, LocalDate achievedDate);
}
