package com.valanse.valanse.service.CommentService;

import com.valanse.valanse.common.api.ApiException;
import com.valanse.valanse.common.message.AuthErrorMessage;
import com.valanse.valanse.common.push.CommentCreatedEvent;
import com.valanse.valanse.common.message.CommentErrorMessage;
import com.valanse.valanse.common.message.MemberErrorMessage;
import com.valanse.valanse.common.message.ProfileErrorMessage;
import com.valanse.valanse.common.message.VoteErrorMessage;
import com.valanse.valanse.domain.*;
import com.valanse.valanse.domain.enums.PointType;
import com.valanse.valanse.domain.enums.Role;
import com.valanse.valanse.domain.enums.VoteLabel;
import com.valanse.valanse.dto.Comment.*;
import com.valanse.valanse.repository.*;
import com.valanse.valanse.service.PointService.PointService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Transactional
/**
 * 댓글 생성, 대댓글 조회, 댓글 삭제 권한과 댓글 카운트 정책을 처리하는 서비스 코드입니다.
 */
public class CommentServiceImpl implements CommentService {

    private final MemberRepository memberRepository;
    private final VoteRepository voteRepository;
    private final CommentGroupRepository commentGroupRepository;
    private final CommentRepository commentRepository;
    private final CommentLikeRepository commentLikeRepository;
    private final PointService pointService;
    private final ApplicationEventPublisher eventPublisher;

    /**
     * 댓글 작성자 또는 관리자가 댓글을 소프트 삭제하고 관련 카운트를 감소시키는 메서드입니다.
     */
    @Override
    public void deleteMyComment(Member member, Long commentId) {
        Comment comment = findCommentForUpdate(commentId)
                .orElseThrow(() -> new ApiException(CommentErrorMessage.COMMENT_NOT_FOUND.message(), HttpStatus.NOT_FOUND));

        Long writerId = comment.getMember().getId();
        Long loginId = member.getId();

        if (!writerId.equals(loginId) && member.getRole() != Role.ADMIN) {
            throw new ApiException(AuthErrorMessage.DELETE_PERMISSION_DENIED.message(), HttpStatus.FORBIDDEN);
        }

        if (comment.getDeletedAt() != null) {
            return;
        }

        // Soft delete 처리
        comment.markDeleted();
        commentRepository.save(comment);

        // ✅ 추가: 카운트 감소 로직
        if (comment.getParent() == null) {
            // 부모 댓글인 경우: totalCommentCount 감소
            CommentGroup commentGroup = findCommentGroupForUpdate(comment.getCommentGroup().getVote().getId())
                    .orElse(comment.getCommentGroup());
            commentGroup.setTotalCommentCount(decrementCount(commentGroup.getTotalCommentCount()));
            commentGroupRepository.save(commentGroup);
        } else {
            // 대댓글인 경우: 부모 댓글의 replyCount 감소
            Comment parent = findCommentForUpdate(comment.getParent().getId())
                    .orElse(comment.getParent());
            parent.updateReplyCount(decrementCount(parent.getReplyCount()));
            commentRepository.save(parent);
        }
    }

    /**
     * 사용자가 작성한 댓글 목록을 최신순 또는 오래된순으로 조회하는 메서드입니다.
     */
    @Override
    @Transactional(readOnly = true)
    public PagedMyCommentResponse getMyComments(Member member, String sort, Pageable pageable) {
        Long memberId = member.getId();

        if (!"oldest".equalsIgnoreCase(sort) && !"latest".equalsIgnoreCase(sort)) {
            throw new ApiException(CommentErrorMessage.WRONG_SORT_PARAMETER.message(), HttpStatus.BAD_REQUEST);
        }

        Slice<MyCommentResponseDto> comments = commentRepository.findMyCommentsSlice(memberId, sort, pageable);
        return PagedMyCommentResponse.builder()
                .comments(comments.getContent())
                .page(pageable.getPageNumber())
                .size(pageable.getPageSize())
                .hasNext(comments.hasNext())
                .build();
    }

    /**
     * 투표에 부모 댓글 또는 대댓글을 작성하고 댓글 카운트와 포인트를 갱신하는 메서드입니다.
     */
    @Override
    public Long createComment(Long voteId, Long userId, CommentPostRequest request) {
        Vote vote = findVoteForUpdate(voteId)
                .orElseThrow(() -> new ApiException(VoteErrorMessage.VOTE_NOT_FOUND.message(), HttpStatus.NOT_FOUND));
        Member member = memberRepository.findById(userId)
                .orElseThrow(() -> new ApiException(MemberErrorMessage.MEMBER_NOT_FOUND.message(), HttpStatus.NOT_FOUND));

        // 1. CommentGroup 찾기 (없으면 생성)
        CommentGroup commentGroup = findCommentGroupForUpdate(voteId)
                .orElseGet(() -> {
                    CommentGroup newGroup = CommentGroup.builder()
                            .vote(vote)
                            .totalCommentCount(0)
                            .build();
                    return commentGroupRepository.save(newGroup);
                });

        // 2. 부모 댓글이 있을 경우 replyCount 증가
        Comment parent = null;
        if (request.getParentId() != null) {
            parent = findCommentForUpdate(request.getParentId())
                    .orElseThrow(() -> new ApiException(CommentErrorMessage.PARENT_COMMENT_NOT_FOUND.message(), HttpStatus.NOT_FOUND));
            validateParentCommentBelongsToVote(parent, voteId);
            parent.updateReplyCount(incrementCount(parent.getReplyCount())); // replyCount 증가
            commentRepository.save(parent);
        }

        // 3. 댓글 저장
        Comment comment = Comment.builder()
                .content(request.getContent())
                .member(member)
                .commentGroup(commentGroup)
                .parent(parent)
                .likeCount(0)
                .replyCount(0)
                .build();

        // ✅ 수정: 부모 댓글일 때만 totalCommentCount 증가
        if (request.getParentId() == null) {
            commentGroup.setTotalCommentCount(incrementCount(commentGroup.getTotalCommentCount()));
            commentGroupRepository.save(commentGroup);
        }

        Long savedCommentId = commentRepository.save(comment).getId();

        // 댓글 작성 포인트 지급 (부모 댓글일 때만)
        if (request.getParentId() == null) {
            pointService.givePoint(userId, PointType.COMMENT_CREATE);
        }

        // 푸시 알림 대기열은 커밋 이후 리스너가 처리합니다.
        eventPublisher.publishEvent(new CommentCreatedEvent(
                savedCommentId, voteId, userId, request.getParentId(), request.getContent()));

        return savedCommentId;
    }

    /**
     * 특정 투표의 부모 댓글 목록을 페이지 단위로 조회하는 메서드입니다.
     */
    @Override
    @Transactional(readOnly = true)
    public PagedCommentResponse getCommentsByVoteId(Long voteId, String sort, Pageable pageable, Long loginId, Boolean isAdmin) {

        Slice<CommentResponseDto> slice = commentRepository.findCommentsByVoteIdSlice(voteId, sort, pageable, loginId, isAdmin);
        Set<Long> likedIds = findLikedCommentIds(loginId,
                slice.getContent().stream().map(CommentResponseDto::getCommentId).toList());
        slice.getContent().forEach(c -> c.updateLiked(likedIds.contains(c.getCommentId())));
        return PagedCommentResponse.builder() // 인덱스 , 쿼리
                .comments(slice.getContent())
                .page(pageable.getPageNumber())
                .size(pageable.getPageSize())
                .hasNext(slice.hasNext())
                .build();
    }

    /**
     * 특정 투표에서 좋아요가 가장 많은 대표 댓글과 댓글 수를 조회하는 메서드입니다.
     * 로그인 회원이 차단한 작성자의 댓글은 대표 댓글이 될 수 없습니다. (댓글 수는 전체 기준)
     */
    @Override
    @Transactional(readOnly = true)
    public BestCommentResponseDto getBestCommentByVoteId(Long voteId, Long loginId) {
        // commentGroup이 없으면 아예 댓글도 없다고 판단하고 빈 응답 반환
        CommentGroup group = commentGroupRepository.findByVoteId(voteId).orElse(null);
        if (group == null) {
            return BestCommentResponseDto.builder()
                    .totalCommentCount(0)
                    .content(null)
                    .build();
        }
        Long actualCommentCount = commentRepository.countActiveCommentsByVoteId(voteId);

        return commentRepository.findMostLikedCommentByVoteId(voteId, loginId)
                .map(comment -> BestCommentResponseDto.builder()
                        .totalCommentCount(actualCommentCount.intValue())
                        .content(comment.getContent())
                        .build())
                .orElse( // 댓글이 없을 경우에도 빈 응답 반환
                        BestCommentResponseDto.builder()
                                .totalCommentCount(actualCommentCount.intValue())
                                .content(null)
                                .build()
                );
    }


    /**
     * 특정 부모 댓글의 대댓글 목록과 작성자/삭제 가능 여부 정보를 조회하는 메서드입니다.
     */
    @Override
    @Transactional(readOnly = true)
    public PagedCommentReplyResponse getReplies(Member loginUser, Long voteId, Long parentCommentId, Pageable pageable) {
        // 유효한 투표인지 확인
        voteRepository.findById(voteId)
                .orElseThrow(() -> new ApiException(VoteErrorMessage.VOTE_NOT_FOUND.message(), HttpStatus.NOT_FOUND));

        Comment parentComment = commentRepository.findById(parentCommentId)
                .orElseThrow(() -> new ApiException(CommentErrorMessage.PARENT_COMMENT_NOT_FOUND.message(), HttpStatus.NOT_FOUND));
        validateParentCommentBelongsToVote(parentComment, voteId);

        // 대댓글 조회
        Long loginId = loginUser != null ? loginUser.getId() : null;
        boolean isAdmin = loginUser != null && loginUser.getRole() == Role.ADMIN;
        Slice<CommentReplyResponseDto> replies =
                commentRepository.findRepliesByParentIdSlice(voteId, parentCommentId, pageable, loginId, isAdmin);
        Set<Long> likedIds = findLikedCommentIds(loginId,
                replies.getContent().stream().map(CommentReplyResponseDto::getId).toList());
        replies.getContent().forEach(r -> r.updateLiked(likedIds.contains(r.getId())));

        return PagedCommentReplyResponse.builder()
                .replies(replies.getContent())
                .page(pageable.getPageNumber())
                .size(pageable.getPageSize())
                .hasNext(replies.hasNext())
                .build();
    }

    /**
     * 관리자(CMS) 콘텐츠 검수용 댓글 통합 목록(부모+대댓글, 최신순)을 조회하는 메서드입니다.
     */
    @Override
    @Transactional(readOnly = true)
    public PagedAdminCommentResponse getAdminComments(Boolean isBot, Pageable pageable) {
        Slice<AdminCommentResponseDto> slice = commentRepository.findAdminCommentsSlice(isBot, pageable);
        return PagedAdminCommentResponse.builder()
                .comments(slice.getContent())
                .page(pageable.getPageNumber())
                .size(pageable.getPageSize())
                .hasNext(slice.hasNext())
                .build();
    }

    /**
     * 로그인 사용자가 좋아요를 누른 댓글 id를 한 번의 쿼리로 조회하는 메서드입니다. (N+1 방지)
     * 비로그인이거나 조회 대상이 없으면 쿼리 없이 빈 집합을 반환합니다.
     */
    private Set<Long> findLikedCommentIds(Long loginId, List<Long> commentIds) {
        if (loginId == null || commentIds.isEmpty()) {
            return Set.of();
        }
        return new HashSet<>(commentLikeRepository.findCommentIdsByUserIdAndCommentIdIn(loginId, commentIds));
    }

    private void validateParentCommentBelongsToVote(Comment parent, Long voteId) {
        if (parent.getCommentGroup() == null
                || parent.getCommentGroup().getVote() == null
                || !voteId.equals(parent.getCommentGroup().getVote().getId())) {
            throw new ApiException(CommentErrorMessage.PARENT_COMMENT_NOT_BELONG_TO_VOTE.message(), HttpStatus.BAD_REQUEST);
        }
    }

    private Optional<Vote> findVoteForUpdate(Long voteId) {
        Optional<Vote> lockedVote = voteRepository.findByIdForUpdate(voteId);
        if (lockedVote != null && lockedVote.isPresent()) {
            return lockedVote;
        }
        return voteRepository.findById(voteId);
    }

    private Optional<CommentGroup> findCommentGroupForUpdate(Long voteId) {
        Optional<CommentGroup> lockedGroup = commentGroupRepository.findByVoteIdForUpdate(voteId);
        if (lockedGroup != null && lockedGroup.isPresent()) {
            return lockedGroup;
        }
        return commentGroupRepository.findByVoteId(voteId);
    }

    private Optional<Comment> findCommentForUpdate(Long commentId) {
        Optional<Comment> lockedComment = commentRepository.findByIdForUpdate(commentId);
        if (lockedComment != null && lockedComment.isPresent()) {
            return lockedComment;
        }
        return commentRepository.findById(commentId);
    }

    private int incrementCount(Integer count) {
        return (count == null ? 0 : count) + 1;
    }

    private int decrementCount(Integer count) {
        return Math.max(0, (count == null ? 0 : count) - 1);
    }
}
