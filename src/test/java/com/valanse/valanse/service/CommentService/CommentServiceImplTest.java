package com.valanse.valanse.service.CommentService;

import com.valanse.valanse.common.api.ApiException;
import com.valanse.valanse.common.message.AuthErrorMessage;
import com.valanse.valanse.common.message.CommentErrorMessage;
import com.valanse.valanse.domain.*;
import com.valanse.valanse.domain.enums.Role;
import com.valanse.valanse.domain.enums.VoteLabel;
import com.valanse.valanse.dto.Comment.BestCommentResponseDto;
import com.valanse.valanse.dto.Comment.CommentPostRequest;
import com.valanse.valanse.dto.Comment.CommentReplyResponseDto;
import com.valanse.valanse.dto.Comment.CommentResponseDto;
import com.valanse.valanse.dto.Comment.PagedCommentResponse;
import com.valanse.valanse.dto.Comment.PagedCommentReplyResponse;
import com.valanse.valanse.repository.*;
import com.valanse.valanse.service.PointService.PointService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.SliceImpl;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CommentServiceImplTest {
    @InjectMocks
    private CommentServiceImpl commentService;

    @Mock
    private CommentRepository commentRepository;
    @Mock
    private MemberRepository memberRepository;
    @Mock
    private VoteRepository voteRepository;
    @Mock
    private CommentGroupRepository commentGroupRepository;
    @Mock
    private MemberProfileRepository memberProfileRepository;
    @Mock
    private MemberProfileTitleRepository memberProfileTitleRepository;
    @Mock
    private CommentLikeRepository commentLikeRepository;
    @Mock
    private PointService pointService;
    @Mock
    private org.springframework.context.ApplicationEventPublisher eventPublisher;

    private Member member;
    private Vote vote;
    private CommentGroup commentGroup;

    @BeforeEach
    void setUp() {
        member = Member.builder()
                .id(1L)
                .email("test@email.com")
                .nickname("테스터")
                .name("test")
                .role(Role.USER)
                .build();

        vote = Vote.builder()
                .id(1L)
                .member(member)
                .build();

        commentGroup = CommentGroup.builder()
                .id(1L)
                .vote(vote)
                .totalCommentCount(0)
                .build();
    }

    // ==================== 댓글 생성 테스트 ====================

    @Test
    @DisplayName("부모 댓글 생성 시 totalCommentCount만 증가")
    void 부모댓글생성_test() {
        // given
        CommentPostRequest request = CommentPostRequest.builder()
                .content("새로운 부모 댓글")
                .parentId(null) // 부모 댓글
                .build();

        Comment newComment = Comment.builder()
                .id(10L)
                .content(request.getContent())
                .member(member)
                .commentGroup(commentGroup)
                .parent(null)
                .likeCount(0)
                .replyCount(0)
                .build();

        // stub
        when(voteRepository.findById(1L)).thenReturn(Optional.of(vote));
        when(memberRepository.findById(1L)).thenReturn(Optional.of(member));
        when(commentGroupRepository.findByVoteId(1L)).thenReturn(Optional.of(commentGroup));
        when(commentRepository.save(any())).thenReturn(newComment);

        // when
        Long commentId = commentService.createComment(1L, 1L, request);

        // then
        assertThat(commentId).isEqualTo(10L);

        // totalCommentCount가 1 증가했는지 확인
        ArgumentCaptor<CommentGroup> groupCaptor = ArgumentCaptor.forClass(CommentGroup.class);
        verify(commentGroupRepository, times(1)).save(groupCaptor.capture());
        assertThat(groupCaptor.getValue().getTotalCommentCount()).isEqualTo(1);

        // Comment 저장 확인
        verify(commentRepository, times(1)).save(any(Comment.class));
    }

    @Test
    @DisplayName("대댓글 생성 시 totalCommentCount 증가 없이 부모의 replyCount만 증가")
    void 대댓글생성_test() {
        // given
        Comment parentComment = Comment.builder()
                .id(10L)
                .content("부모 댓글")
                .member(member)
                .commentGroup(commentGroup)
                .parent(null)
                .likeCount(0)
                .replyCount(0)
                .build();

        CommentPostRequest request = CommentPostRequest.builder()
                .content("대댓글")
                .parentId(10L) // 대댓글
                .build();

        Comment replyComment = Comment.builder()
                .id(11L)
                .content(request.getContent())
                .member(member)
                .commentGroup(commentGroup)
                .parent(parentComment)
                .likeCount(0)
                .replyCount(0)
                .build();

        // stub
        when(voteRepository.findById(1L)).thenReturn(Optional.of(vote));
        when(memberRepository.findById(1L)).thenReturn(Optional.of(member));
        when(commentGroupRepository.findByVoteId(1L)).thenReturn(Optional.of(commentGroup));
        when(commentRepository.findById(10L)).thenReturn(Optional.of(parentComment));
        when(commentRepository.save(any())).thenReturn(replyComment);

        // when
        Long commentId = commentService.createComment(1L, 1L, request);

        // then
        assertThat(commentId).isEqualTo(11L);

        // 부모 댓글의 replyCount가 증가했는지 확인
        assertThat(parentComment.getReplyCount()).isEqualTo(1);

        // totalCommentCount는 증가하지 않아야 함 (대댓글이므로)
        verify(commentGroupRepository, never()).save(commentGroup);

        // 부모 댓글 저장 확인
        verify(commentRepository, times(2)).save(any(Comment.class)); // parent 저장 + reply 저장
    }

    @Test
    @DisplayName("다른 투표의 부모 댓글로 대댓글을 작성하면 예외가 발생한다")
    void 다른투표_parentId_대댓글작성실패() {
        Vote otherVote = Vote.builder().id(2L).member(member).build();
        CommentGroup otherCommentGroup = CommentGroup.builder()
                .id(2L)
                .vote(otherVote)
                .totalCommentCount(0)
                .build();
        Comment parentComment = Comment.builder()
                .id(10L)
                .content("다른 투표 부모 댓글")
                .member(member)
                .commentGroup(otherCommentGroup)
                .parent(null)
                .likeCount(0)
                .replyCount(0)
                .build();
        CommentPostRequest request = CommentPostRequest.builder()
                .content("대댓글")
                .parentId(10L)
                .build();

        when(voteRepository.findById(1L)).thenReturn(Optional.of(vote));
        when(memberRepository.findById(1L)).thenReturn(Optional.of(member));
        when(commentGroupRepository.findByVoteId(1L)).thenReturn(Optional.of(commentGroup));
        when(commentRepository.findById(10L)).thenReturn(Optional.of(parentComment));

        ApiException ex = assertThrows(ApiException.class,
                () -> commentService.createComment(1L, 1L, request));

        assertThat(ex.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(parentComment.getReplyCount()).isEqualTo(0);
        verify(commentRepository, never()).save(any());
    }

    @Test
    @DisplayName("CommentGroup이 없을 때 자동 생성 후 댓글 작성")
    void CommentGroup없을때_자동생성_test() {
        // given
        CommentPostRequest request = CommentPostRequest.builder()
                .content("첫 번째 댓글")
                .parentId(null)
                .build();

        CommentGroup newGroup = CommentGroup.builder()
                .vote(vote)
                .totalCommentCount(0)
                .build();

        Comment newComment = Comment.builder()
                .content(request.getContent())
                .member(member)
                .commentGroup(newGroup)
                .build();

        // stub
        when(voteRepository.findById(1L)).thenReturn(Optional.of(vote));
        when(memberRepository.findById(1L)).thenReturn(Optional.of(member));
        when(commentGroupRepository.findByVoteId(1L)).thenReturn(Optional.empty()); // CommentGroup 없음
        when(commentGroupRepository.save(any())).thenReturn(newGroup);
        when(commentRepository.save(any())).thenReturn(newComment);

        // when
        commentService.createComment(1L, 1L, request);

        // then
        // CommentGroup이 생성되었는지 확인
        verify(commentGroupRepository, times(2)).save(any(CommentGroup.class)); // 생성 + totalCount 증가
    }

    // ==================== 댓글 삭제 테스트 ====================

    @Test
    @DisplayName("부모 댓글 삭제 시 totalCommentCount 감소")
    void 부모댓글삭제_test() {
        // given
        commentGroup.setTotalCommentCount(5); // 기존에 5개의 댓글

        Comment comment = Comment.builder()
                .id(10L)
                .content("부모 댓글")
                .member(member)
                .commentGroup(commentGroup)
                .parent(null) // 부모 댓글
                .likeCount(0)
                .replyCount(0)
                .build();

        // stub
        when(commentRepository.findById(10L)).thenReturn(Optional.of(comment));
        when(commentRepository.save(any())).thenReturn(comment);

        // when
        commentService.deleteMyComment(member, 10L);

        // then
        // soft delete 확인
        assertThat(comment.getDeletedAt()).isNotNull();

        // totalCommentCount 감소 확인
        ArgumentCaptor<CommentGroup> groupCaptor = ArgumentCaptor.forClass(CommentGroup.class);
        verify(commentGroupRepository, times(1)).save(groupCaptor.capture());
        assertThat(groupCaptor.getValue().getTotalCommentCount()).isEqualTo(4);
    }

    @Test
    @DisplayName("대댓글 삭제 시 부모 댓글의 replyCount 감소")
    void 대댓글삭제_test() {
        // given
        Comment parentComment = Comment.builder()
                .id(10L)
                .content("부모 댓글")
                .member(member)
                .commentGroup(commentGroup)
                .parent(null)
                .replyCount(3) // 기존 대댓글 3개
                .build();

        Comment replyComment = Comment.builder()
                .id(11L)
                .content("대댓글")
                .member(member)
                .commentGroup(commentGroup)
                .parent(parentComment) // 대댓글
                .likeCount(0)
                .replyCount(0)
                .build();

        // stub
        when(commentRepository.findById(11L)).thenReturn(Optional.of(replyComment));
        when(commentRepository.save(any())).thenReturn(replyComment);

        // when
        commentService.deleteMyComment(member, 11L);

        // then
        // soft delete 확인
        assertThat(replyComment.getDeletedAt()).isNotNull();

        // 부모 댓글의 replyCount 감소 확인
        assertThat(parentComment.getReplyCount()).isEqualTo(2);
        verify(commentRepository, times(2)).save(any(Comment.class)); // reply 저장 + parent 저장
    }

    @Test
    @DisplayName("관리자가 다른 사용자의 댓글 삭제 가능")
    void 관리자댓글삭제_test() {
        // given
        Member admin = Member.builder()
                .id(999L)
                .role(Role.ADMIN)
                .build();

        Comment comment = Comment.builder()
                .id(10L)
                .content("다른 사용자 댓글")
                .member(member) // 작성자는 일반 사용자
                .commentGroup(commentGroup)
                .parent(null)
                .build();

        // stub
        when(commentRepository.findById(10L)).thenReturn(Optional.of(comment));
        when(commentRepository.save(any())).thenReturn(comment);

        // when
        commentService.deleteMyComment(admin, 10L);

        // then
        assertThat(comment.getDeletedAt()).isNotNull();
        verify(commentRepository, times(1)).save(any(Comment.class));
    }

    @Test
    @DisplayName("일반 사용자는 다른 사용자의 댓글 삭제 불가")
    void 권한없는사용자_댓글삭제실패_test() {
        // given
        Member otherUser = Member.builder()
                .id(999L)
                .role(Role.USER)
                .build();

        Comment comment = Comment.builder()
                .id(10L)
                .content("다른 사용자 댓글")
                .member(member) // 작성자는 member (id=1)
                .build();

        // stub
        when(commentRepository.findById(10L)).thenReturn(Optional.of(comment));

        // when & then
        ApiException exception = assertThrows(
                ApiException.class,
                () -> commentService.deleteMyComment(otherUser, 10L)
        );

        assertThat(exception.getMessage()).isEqualTo(AuthErrorMessage.DELETE_PERMISSION_DENIED.message());
        assertThat(exception.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    @DisplayName("존재하지 않는 댓글 삭제 시도 시 404 예외 발생")
    void 존재하지않는댓글삭제_test() {
        // given
        when(commentRepository.findById(999L)).thenReturn(Optional.empty());

        // when & then
        ApiException exception = assertThrows(
                ApiException.class,
                () -> commentService.deleteMyComment(member, 999L)
        );

        assertThat(exception.getMessage()).isEqualTo(CommentErrorMessage.COMMENT_NOT_FOUND.message());
        assertThat(exception.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
        verify(commentRepository, never()).save(any());
        verify(commentGroupRepository, never()).save(any());
    }

    // ==================== 복합 시나리오 테스트 ====================

    @Test
    @DisplayName("부모 댓글과 대댓글 2개를 작성 후 대댓글 1개 삭제")
    void 복합시나리오_댓글생성후삭제_test() {
        // given
        commentGroup.setTotalCommentCount(0);

        // 1. 부모 댓글 생성
        Comment parentComment = Comment.builder()
                .id(10L)
                .content("부모 댓글")
                .member(member)
                .commentGroup(commentGroup)
                .parent(null)
                .replyCount(0)
                .build();

        CommentPostRequest parentRequest = CommentPostRequest.builder()
                .content("부모 댓글")
                .parentId(null)
                .build();

        when(voteRepository.findById(1L)).thenReturn(Optional.of(vote));
        when(memberRepository.findById(1L)).thenReturn(Optional.of(member));
        when(commentGroupRepository.findByVoteId(1L)).thenReturn(Optional.of(commentGroup));
        when(commentRepository.save(any())).thenReturn(parentComment);

        // when 1: 부모 댓글 생성
        commentService.createComment(1L, 1L, parentRequest);

        // then 1: totalCommentCount = 1
        assertThat(commentGroup.getTotalCommentCount()).isEqualTo(1);

        // 2. 대댓글 2개 생성
        when(commentRepository.findById(10L)).thenReturn(Optional.of(parentComment));
        CommentPostRequest replyRequest = CommentPostRequest.builder()
                .content("대댓글")
                .parentId(10L)
                .build();

        // when 2: 대댓글 2개 생성
        commentService.createComment(1L, 1L, replyRequest);
        commentService.createComment(1L, 1L, replyRequest);

        // then 2: replyCount = 2, totalCommentCount = 1 (변화 없음)
        assertThat(parentComment.getReplyCount()).isEqualTo(2);
        assertThat(commentGroup.getTotalCommentCount()).isEqualTo(1);

        // 3. 대댓글 1개 삭제
        Comment replyToDelete = Comment.builder()
                .id(11L)
                .member(member)
                .commentGroup(commentGroup)
                .parent(parentComment)
                .build();

        when(commentRepository.findById(11L)).thenReturn(Optional.of(replyToDelete));

        // when 3: 대댓글 삭제
        commentService.deleteMyComment(member, 11L);

        // then 3: replyCount = 1, totalCommentCount = 1 (변화 없음)
        assertThat(parentComment.getReplyCount()).isEqualTo(1);
        assertThat(commentGroup.getTotalCommentCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("getBestCommentByVoteId - actualCommentCount 사용 확인")
    void getBestComment_actualCount_test() {
        // given
        commentGroup.setTotalCommentCount(10); // DB에 저장된 값 (오래된 값)

        Comment bestComment = Comment.builder()
                .id(1L)
                .content("인기 댓글")
                .likeCount(100)
                .build();

        when(commentGroupRepository.findByVoteId(1L)).thenReturn(Optional.of(commentGroup));
        when(commentRepository.countActiveCommentsByVoteId(1L)).thenReturn(7L); // 실제 활성 댓글 수
        when(commentRepository.findMostLikedCommentByVoteId(1L, null)).thenReturn(Optional.of(bestComment));

        // when
        BestCommentResponseDto response = commentService.getBestCommentByVoteId(1L);

        // then
        assertThat(response.totalCommentCount()).isEqualTo(7);
        assertThat(response.content()).isEqualTo("인기 댓글");
    }

    @Test
    @DisplayName("다른 투표의 부모 댓글로 replies를 조회하면 예외가 발생한다")
    void 다른투표_parentCommentId_replies조회실패() {
        Vote otherVote = Vote.builder().id(2L).member(member).build();
        CommentGroup otherCommentGroup = CommentGroup.builder()
                .id(2L)
                .vote(otherVote)
                .totalCommentCount(0)
                .build();
        Comment parentComment = Comment.builder()
                .id(10L)
                .content("다른 투표 부모 댓글")
                .member(member)
                .commentGroup(otherCommentGroup)
                .parent(null)
                .replyCount(0)
                .build();

        when(voteRepository.findById(1L)).thenReturn(Optional.of(vote));
        when(commentRepository.findById(10L)).thenReturn(Optional.of(parentComment));

        ApiException ex = assertThrows(ApiException.class,
                () -> commentService.getReplies(member, 1L, 10L, PageRequest.of(0, 10)));

        assertThat(ex.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
        verify(commentRepository, never()).findAllByParentId(any());
        verify(commentRepository, never()).findRepliesByParentIdSlice(anyLong(), anyLong(), any(), any(), anyBoolean());
    }

    @Test
    @DisplayName("삭제된 대댓글 응답의 isDeleted는 true")
    void 삭제된대댓글_isDeleted_true() {
        Comment parent = Comment.builder()
                .id(10L)
                .member(member)
                .commentGroup(commentGroup)
                .build();
        Comment reply = Comment.builder()
                .id(11L)
                .member(member)
                .commentGroup(commentGroup)
                .parent(parent)
                .likeCount(0)
                .replyCount(0)
                .build();
        reply.markDeleted();
        ReflectionTestUtils.setField(reply, "createdAt", LocalDateTime.now().minusHours(1));
        MemberProfile profile = MemberProfile.builder().member(member).nickname("테스터").build();

        when(voteRepository.findById(1L)).thenReturn(Optional.of(vote));
        when(commentRepository.findById(10L)).thenReturn(Optional.of(parent));
        CommentReplyResponseDto pagedReply = new CommentReplyResponseDto(
                11L,
                "테스터",
                null,
                null,
                reply.getCreatedAt(),
                reply.getContent(),
                0,
                0,
                true,
                reply.getDeletedAt(),
                VoteLabel.A,
                0L,
                1L,
                true
        );
        when(commentRepository.findRepliesByParentIdSlice(eq(1L), eq(10L), any(), eq(1L), eq(false)))
                .thenReturn(new SliceImpl<>(List.of(pagedReply), PageRequest.of(0, 10), false));

        PagedCommentReplyResponse response = commentService.getReplies(member, 1L, 10L, PageRequest.of(0, 10));

        assertThat(response.getPage()).isZero();
        assertThat(response.getSize()).isEqualTo(10);
        assertThat(response.isHasNext()).isFalse();
        assertThat(response.getReplies()).singleElement().satisfies(replyResponse -> {
            assertThat(replyResponse.isDeleted()).isTrue();
            assertThat(replyResponse.getDeletedAt()).isNotNull();
        });
    }

    @Test
    @DisplayName("로그인 사용자의 댓글 목록 조회 시 좋아요한 댓글만 liked=true (좋아요 id는 한 번에 조회)")
    void 댓글목록_로그인_liked() {
        CommentResponseDto liked = commentDto(100L);
        CommentResponseDto notLiked = commentDto(101L);
        when(commentRepository.findCommentsByVoteIdSlice(eq(1L), eq("latest"), any(), eq(1L), eq(false)))
                .thenReturn(new SliceImpl<>(List.of(liked, notLiked), PageRequest.of(0, 10), false));
        when(commentLikeRepository.findCommentIdsByUserIdAndCommentIdIn(1L, List.of(100L, 101L)))
                .thenReturn(List.of(100L));

        PagedCommentResponse response =
                commentService.getCommentsByVoteId(1L, "latest", PageRequest.of(0, 10), 1L, false);

        assertThat(response.getComments()).extracting(CommentResponseDto::isLiked).containsExactly(true, false);
        verify(commentLikeRepository, times(1)).findCommentIdsByUserIdAndCommentIdIn(anyLong(), anyList());
    }

    @Test
    @DisplayName("비로그인 댓글 목록 조회 시 liked=false 이고 좋아요 조회 쿼리를 실행하지 않는다")
    void 댓글목록_비로그인_liked_false() {
        when(commentRepository.findCommentsByVoteIdSlice(eq(1L), eq("latest"), any(), isNull(), eq(false)))
                .thenReturn(new SliceImpl<>(List.of(commentDto(100L)), PageRequest.of(0, 10), false));

        PagedCommentResponse response =
                commentService.getCommentsByVoteId(1L, "latest", PageRequest.of(0, 10), null, false);

        assertThat(response.getComments()).extracting(CommentResponseDto::isLiked).containsExactly(false);
        verifyNoInteractions(commentLikeRepository);
    }

    @Test
    @DisplayName("로그인 사용자의 대댓글 조회 시 좋아요한 대댓글만 liked=true")
    void 대댓글_로그인_liked() {
        Comment parent = Comment.builder()
                .id(10L)
                .member(member)
                .commentGroup(commentGroup)
                .build();
        when(voteRepository.findById(1L)).thenReturn(Optional.of(vote));
        when(commentRepository.findById(10L)).thenReturn(Optional.of(parent));
        CommentReplyResponseDto liked = CommentReplyResponseDto.builder().id(11L).build();
        CommentReplyResponseDto notLiked = CommentReplyResponseDto.builder().id(12L).build();
        when(commentRepository.findRepliesByParentIdSlice(eq(1L), eq(10L), any(), eq(1L), eq(false)))
                .thenReturn(new SliceImpl<>(List.of(liked, notLiked), PageRequest.of(0, 10), false));
        when(commentLikeRepository.findCommentIdsByUserIdAndCommentIdIn(1L, List.of(11L, 12L)))
                .thenReturn(List.of(11L));

        PagedCommentReplyResponse response = commentService.getReplies(member, 1L, 10L, PageRequest.of(0, 10));

        assertThat(response.getReplies()).extracting(CommentReplyResponseDto::isLiked).containsExactly(true, false);
    }

    @Test
    @DisplayName("비로그인 대댓글 조회 시 liked=false 이고 좋아요 조회 쿼리를 실행하지 않는다")
    void 대댓글_비로그인_liked_false() {
        Comment parent = Comment.builder()
                .id(10L)
                .member(member)
                .commentGroup(commentGroup)
                .build();
        when(voteRepository.findById(1L)).thenReturn(Optional.of(vote));
        when(commentRepository.findById(10L)).thenReturn(Optional.of(parent));
        when(commentRepository.findRepliesByParentIdSlice(eq(1L), eq(10L), any(), isNull(), eq(false)))
                .thenReturn(new SliceImpl<>(List.of(CommentReplyResponseDto.builder().id(11L).build()),
                        PageRequest.of(0, 10), false));

        PagedCommentReplyResponse response = commentService.getReplies(null, 1L, 10L, PageRequest.of(0, 10));

        assertThat(response.getReplies()).extracting(CommentReplyResponseDto::isLiked).containsExactly(false);
        verifyNoInteractions(commentLikeRepository);
    }

    private CommentResponseDto commentDto(Long commentId) {
        return new CommentResponseDto(commentId, 1L, "닉네임", false, null,
                null, null, "내용", 0, 0, null, null, 0L, 0L, false);
    }
}
