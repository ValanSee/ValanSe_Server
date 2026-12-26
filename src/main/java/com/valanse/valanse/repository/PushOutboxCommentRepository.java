package com.valanse.valanse.repository;

import com.valanse.valanse.domain.PushOutboxComment;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface PushOutboxCommentRepository extends JpaRepository<PushOutboxComment, Long> {

    boolean existsByOutboxIdAndCommentId(Long outboxId, Long commentId);

    /** 대기 행에 묶인 댓글 id 목록(기록된 순). 이 표가 생기기 전에 쌓인 행이면 비어 있습니다. */
    @Query("select c.commentId from PushOutboxComment c where c.outboxId = :outboxId order by c.id asc")
    List<Long> findCommentIdsByOutboxId(@Param("outboxId") Long outboxId);
}
