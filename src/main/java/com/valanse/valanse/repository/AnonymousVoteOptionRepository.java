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
    // a.voteId(엔티티의 읽기전용 FK 섀도우 필드)를 쓰는 이유: Hibernate 7.4.8+ 는 HHH-20806 수정으로
    // "a.vote.id" 같은 to-one 연관관계의 id 경로 탐색에서 FK 숏컷을 끄고 대상 테이블(vote)을 조인하며,
    // 그 조인에 Vote의 @SQLRestriction("deleted_at IS NULL")을 그대로 적용한다. 그 결과 삭제된 투표의
    // id 가 걸러져 claim()의 "dropped" 집계가 누락된다. 연관관계를 타지 않는 섀도우 필드로 우회한다.
    @Query("select a.voteId from AnonymousVoteOption a where a.anonId = :anonId order by a.voteId")
    List<Long> findVoteIdsByAnonIdOrderByVoteId(@Param("anonId") String anonId);

    // Vote 락을 잡은 뒤 최신 행을 다시 읽는다(동시 취소·재선택·중복 claim 대비, MySQL 스냅샷이 아닌 최신값).
    // a.voteId 를 쓰는 이유는 위와 같다 — claim() 은 삭제된 투표에 걸린 행도 이 메서드로 찾아 "dropped" 로
    // 처리해야 하므로, Vote 연관관계를 타며 @SQLRestriction 이 적용되면 안 된다.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from AnonymousVoteOption a where a.anonId = :anonId and a.voteId = :voteId")
    Optional<AnonymousVoteOption> findByAnonIdAndVoteIdForUpdate(@Param("anonId") String anonId, @Param("voteId") Long voteId);
}
