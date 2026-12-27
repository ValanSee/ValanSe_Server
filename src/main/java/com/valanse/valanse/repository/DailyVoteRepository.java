package com.valanse.valanse.repository;

import com.valanse.valanse.domain.DailyVote;
import com.valanse.valanse.domain.Vote;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/**
 * 오늘의 밸런스(DailyVote) 데이터를 조회하고 저장하는 Spring Data JPA 리포지토리 코드입니다.
 */
public interface DailyVoteRepository extends JpaRepository<DailyVote, LocalDate> {

    Optional<DailyVote> findByVoteDateAndVoteId(LocalDate voteDate, Long voteId);

    List<DailyVote> findByVoteDateBetweenOrderByVoteDateAsc(LocalDate from, LocalDate to);

    Slice<DailyVote> findByVoteDateLessThanEqualOrderByVoteDateDesc(LocalDate date, Pageable pageable);

    Slice<DailyVote> findByVoteDateLessThanAndSettledAtIsNotNullOrderByVoteDateDesc(LocalDate date, Pageable pageable);

    // 아직 정산되지 않은 지난 날짜(오늘 미포함)를 오래된 순으로 조회한다 (정산 누락 복구용)
    List<DailyVote> findByVoteDateLessThanAndSettledAtIsNullOrderByVoteDateAsc(LocalDate today);

    List<DailyVote> findByVoteIdAndVoteDateGreaterThanEqual(Long voteId, LocalDate from);

    // 최근 며칠간(voteDate 기준) 실제로 선정됐던 게임들을 최신순으로 조회한다.
    // 신고로 숨겨진 글은 삭제된 글처럼 비교 대상에서 뺀다.
    // 자동 선정 시 "최근 선정 글과 주제가 비슷한 후보 제외" 비교 대상 집합을 모으는 용도(#386).
    @Query("select v from DailyVote dv, Vote v where dv.voteDate >= :sinceDate and dv.voteId = v.id and v.hiddenAt is null order by dv.voteDate desc")
    List<Vote> findSelectedVotesSince(@Param("sinceDate") LocalDate sinceDate);
}
