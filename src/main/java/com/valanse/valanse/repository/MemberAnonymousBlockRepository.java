package com.valanse.valanse.repository;

import com.valanse.valanse.domain.mapping.MemberAnonymousBlock;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

/**
 * MemberAnonymousBlock 엔티티의 DB 접근을 담당하는 레포지토리 코드입니다.
 */
public interface MemberAnonymousBlockRepository extends JpaRepository<MemberAnonymousBlock, Long> {

    boolean existsByBlockerIdAndBlockedAnonymousId(Long blockerId, String blockedAnonymousId);

    List<MemberAnonymousBlock> findAllByBlockerIdOrderByCreatedAtDescIdDesc(Long blockerId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("delete from MemberAnonymousBlock b where b.id = :id and b.blocker.id = :blockerId")
    int deleteByIdAndBlockerId(@Param("id") Long id, @Param("blockerId") Long blockerId);
}
