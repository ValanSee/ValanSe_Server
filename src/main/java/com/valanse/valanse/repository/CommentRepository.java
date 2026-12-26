package com.valanse.valanse.repository;

import com.valanse.valanse.domain.Comment;

import com.valanse.valanse.repository.CommentRepositoryCustom.CommentRepositoryCustom;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
/**
 * CommentRepository 엔티티의 DB 접근을 담당하는 레포지토리 코드입니다.
 */
public interface CommentRepository extends JpaRepository<Comment, Long>, CommentRepositoryCustom {

    // 댓글 그룹별 조회 (부모 댓글만)
    List<Comment> findByCommentGroupIdAndDeletedAtIsNullAndParentIsNull(Long groupId);

    // 댓글 그룹 전체 조회 (부모+자식)
    List<Comment> findByCommentGroupIdAndDeletedAtIsNull(Long groupId);

    // 내가 쓴 댓글 조회
    List<Comment> findByMemberIdAndDeletedAtIsNull(Long memberId);
    List<Comment> findByMemberIdAndDeletedAtIsNullOrderByCreatedAtAsc(Long memberId);
    List<Comment> findByMemberIdAndDeletedAtIsNullOrderByCreatedAtDesc(Long memberId);

    @EntityGraph(attributePaths = {"member", "member.memberVoteOptions", "member.memberVoteOptions.voteOption"})
    List<Comment> findAllByParentId(Long parentId);

    Optional<Comment> findByIdAndDeletedAtIsNull(Long id);

    @Query("select c from Comment c " +
            "left join fetch c.member " +
            "join fetch c.commentGroup cg " +
            "join fetch cg.vote " +
            "where c.id in :ids and c.deletedAt is null")
    List<Comment> findAllActiveByIdInWithReportDetails(@Param("ids") List<Long> ids);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from Comment c where c.id = :id")
    Optional<Comment> findByIdForUpdate(@Param("id") Long id);

    @Query("SELECT COUNT(c) FROM Comment c " +
            "WHERE c.commentGroup.vote.id = :voteId " +
            "AND c.deletedAt IS NULL " +
            "AND c.parent IS NULL")
    Long countActiveCommentsByVoteId(@Param("voteId") Long voteId);

    // SPEC-MEMBER-387: 마이 화면 활동 개수 - 내가 쓴 댓글(대댓글 포함) 수.
    // CommentRepositoryImpl.findMyCommentsSlice와 동일하게 c.commentGroup.vote로 inner join해
    // Vote의 @SQLRestriction(deleted_at IS NULL) 전역 필터로 삭제된 게임의 댓글을 자동 제외한다.
    @Query("SELECT COUNT(c) FROM Comment c JOIN c.commentGroup.vote v " +
            "WHERE c.member.id = :memberId AND c.deletedAt IS NULL")
    long countMyComments(@Param("memberId") Long memberId);

}
