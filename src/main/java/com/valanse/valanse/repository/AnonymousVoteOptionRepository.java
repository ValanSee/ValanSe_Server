package com.valanse.valanse.repository;

import com.valanse.valanse.domain.mapping.AnonymousVoteOption;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface AnonymousVoteOptionRepository extends JpaRepository<AnonymousVoteOption, Long> {

    Optional<AnonymousVoteOption> findByAnonIdAndVoteId(String anonId, Long voteId);

    List<AnonymousVoteOption> findAllByAnonId(String anonId);

    long countByVoteIdAndIpHashAndCreatedAtAfter(Long voteId, String ipHash, LocalDateTime after);
}
