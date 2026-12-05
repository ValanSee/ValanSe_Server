package com.valanse.valanse.repository;

import com.valanse.valanse.domain.mapping.AnonymousVoteOption;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface AnonymousVoteOptionRepository extends JpaRepository<AnonymousVoteOption, Long> {

    Optional<AnonymousVoteOption> findByAnonIdAndVoteId(String anonId, Long voteId);

    List<AnonymousVoteOption> findAllByAnonId(String anonId);

    long countByVoteIdAndIpHashAndCreatedAtAfter(Long voteId, String ipHash, LocalDateTime after);

    // claim 이 교착 없이 순서대로 잠글 수 있도록 vote id 만 오름차순으로 가져온다(Vote 를 조인·로딩하지 않음).
    @Query("select a.vote.id from AnonymousVoteOption a where a.anonId = :anonId order by a.vote.id")
    List<Long> findVoteIdsByAnonIdOrderByVoteId(@Param("anonId") String anonId);

    // Vote 락을 잡은 뒤 최신 행을 다시 읽는다(동시 취소·재선택·중복 claim 대비, MySQL 스냅샷이 아닌 최신값).
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from AnonymousVoteOption a where a.anonId = :anonId and a.vote.id = :voteId")
    Optional<AnonymousVoteOption> findByAnonIdAndVoteIdForUpdate(@Param("anonId") String anonId, @Param("voteId") Long voteId);
}
