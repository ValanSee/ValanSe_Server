package com.valanse.valanse.repository;

import com.valanse.valanse.domain.DailyVoteParticipation;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/**
 * 오늘의 밸런스 참여 기록(DailyVoteParticipation)을 조회하고 저장하는 Spring Data JPA 리포지토리 코드입니다.
 */
public interface DailyVoteParticipationRepository extends JpaRepository<DailyVoteParticipation, Long> {

    Optional<DailyVoteParticipation> findByVoteDateAndVoteIdAndMember_Id(LocalDate voteDate, Long voteId, Long memberId);

    boolean existsByVoteDateAndMember_IdAndParticipationPointGreaterThan(LocalDate voteDate, Long memberId, int point);

    List<DailyVoteParticipation> findByVoteDateAndVoteId(LocalDate voteDate, Long voteId);

    long countByVoteDateAndVoteIdAndCurrentOptionId(LocalDate voteDate, Long voteId, Long currentOptionId);

    long countByVoteDateAndMember_Id(LocalDate voteDate, Long memberId);

    /** before 이하인 참여 날짜를 최신순 distinct 로 pageable이 지정한 만큼 돌려준다. 연속 일수를 페이지 단위로 셀 때 쓴다. */
    @Query("select distinct p.voteDate from DailyVoteParticipation p "
            + "where p.member.id = :memberId and p.voteDate <= :before "
            + "order by p.voteDate desc")
    List<LocalDate> findDistinctVoteDatesUpTo(@Param("memberId") Long memberId,
                                              @Param("before") LocalDate before,
                                              Pageable pageable);
}
