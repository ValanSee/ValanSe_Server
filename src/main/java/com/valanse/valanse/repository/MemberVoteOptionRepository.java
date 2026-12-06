package com.valanse.valanse.repository;

import com.valanse.valanse.domain.mapping.MemberVoteOption;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
/**
 * MemberVoteOptionRepository 엔티티의 DB 접근을 담당하는 레포지토리 코드입니다.
 */
public interface MemberVoteOptionRepository extends JpaRepository<MemberVoteOption, Long> {
    // 특정 멤버가 특정 투표에 대해 이전에 투표한 기록이 있는지 찾습니다.
    Optional<MemberVoteOption> findByMemberIdAndVoteId(Long memberId, Long voteId);

    // claim 에서 Vote 락을 잡은 뒤 회원 표를 최신값으로 읽는다(REPEATABLE READ 스냅샷이 아닌 최신 커밋값).
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select m from MemberVoteOption m where m.member.id = :memberId and m.vote.id = :voteId")
    Optional<MemberVoteOption> findByMemberIdAndVoteIdForUpdate(@Param("memberId") Long memberId, @Param("voteId") Long voteId);
}
