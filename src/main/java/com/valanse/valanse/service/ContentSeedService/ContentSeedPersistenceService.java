package com.valanse.valanse.service.ContentSeedService;

import com.valanse.valanse.domain.Comment;
import com.valanse.valanse.domain.Member;
import com.valanse.valanse.domain.Vote;
import com.valanse.valanse.domain.VoteOption;
import com.valanse.valanse.domain.enums.VoteLabel;
import com.valanse.valanse.dto.Comment.CommentPostRequest;
import com.valanse.valanse.dto.Vote.VoteCreateRequest;
import com.valanse.valanse.repository.CommentRepository;
import com.valanse.valanse.repository.ContentSeedExecutionRepository;
import com.valanse.valanse.repository.MemberRepository;
import com.valanse.valanse.repository.VoteOptionRepository;
import com.valanse.valanse.repository.VoteRepository;
import com.valanse.valanse.service.CommentService.CommentService;
import com.valanse.valanse.service.VoteService.VoteService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

// 생성된 콘텐츠 1건(게시글 또는 상호작용)을 저장한다. 이 클래스는 외부(Claude) API를
// 호출하지 않는다 - 호출자가 생성까지 마친 뒤 결과 1건만 이 클래스로 넘겨야, DB
// 트랜잭션이 외부 API 호출 시간 동안 열려있지 않는다.
//
// 저장 본문(persistBotPost / persistBotInteraction)과 트랜잭션 경계를 분리하고 진입점을
// 둘 둔다:
//   1) 관리자 수동 배치용 saveBotPost / saveBotInteraction - REQUIRES_NEW(독립 트랜잭션).
//      여러 건을 순서대로 저장하다 뒤쪽에서 실패해도 앞서 커밋된 항목이 유지되어야 하는
//      기존 요구 때문이며, 이 동작은 바꾸지 않는다.
//   2) 자동 단건용 completeBotPost / completeBotInteraction - REQUIRED. 실행 1건 = 저장
//      1건이므로 격리 필요성이 없고, 대신 "콘텐츠 저장 + 실행 행 완료 전이(토큰·상태 검증)"가
//      한 트랜잭션으로 묶여야 한다.
//
// [HARD] 추출된 내부 저장 메서드에는 @Transactional을 붙이지 않는다. 붙이면 같은 빈 안에서의
// 자기호출이 Spring AOP 프록시를 우회해 그 애노테이션이 조용히 무시되고, "트랜잭션 경계가
// 있다고 읽히지만 실제로는 없는" 상태가 된다. 경계는 오직 위 두 종류의 바깥 래퍼에만 있고,
// 내부 메서드는 "호출자의 트랜잭션에 참여하는 순수 저장 로직"으로만 읽혀야 한다.
@Component
@RequiredArgsConstructor
public class ContentSeedPersistenceService {

    private final VoteService voteService;
    private final CommentService commentService;
    private final ContentSeedVotePersister votePersister;
    private final VoteRepository voteRepository;
    private final VoteOptionRepository voteOptionRepository;
    private final CommentRepository commentRepository;
    private final MemberRepository memberRepository;
    private final ContentSeedExecutionRepository executionRepository;

    // 봇 게시글 1건 저장(관리자 수동 배치 진입점). 독립 트랜잭션으로 커밋한다.
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Long saveBotPost(Long botMemberId, GeneratedPost post) {
        return persistBotPost(botMemberId, post, null);
    }

    // 봇 상호작용(투표 1건 + 댓글 1건) 저장(관리자 수동 배치 진입점). 독립 트랜잭션으로 커밋한다.
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Long saveBotInteraction(Long botMemberId, GeneratedInteraction interaction) {
        return persistBotInteraction(botMemberId, interaction, null);
    }

    // 자동 단건 게시글 저장 진입점. 콘텐츠 저장과 실행 행 완료 전이를 한 트랜잭션에 묶는다.
    @Transactional(propagation = Propagation.REQUIRED)
    public Long completeBotPost(ContentSeedExecutionClaim claim, GeneratedPost post) {
        Long voteId = persistBotPost(claim.botMemberId(), post, claim.executionId());
        requireCompletionAccepted(claim, voteId);
        return voteId;
    }

    // 자동 단건 상호작용 저장 진입점. 콘텐츠 저장과 실행 행 완료 전이를 한 트랜잭션에 묶는다.
    @Transactional(propagation = Propagation.REQUIRED)
    public Long completeBotInteraction(ContentSeedExecutionClaim claim, GeneratedInteraction interaction) {
        Long commentId = persistBotInteraction(claim.botMemberId(), interaction, claim.executionId());
        requireCompletionAccepted(claim, commentId);
        return commentId;
    }

    // 완료 전이는 토큰 일치와 status='RUNNING'을 함께 가드한다. 영향 행이 0이면 예외를 던져
    // 이 트랜잭션 전체(= 바로 위에서 저장한 콘텐츠까지)를 롤백시킨다 - 그래야 재선점으로
    // 토큰이 무효가 된 작업자나 취소된 행을 들고 돌아온 작업자의 결과가 버려진다.
    //
    // 완료 전이 UPDATE는 result_entity_id를 함께 기록하므로 콘텐츠 저장 뒤에 수행해야 한다
    // (저장 전에는 결과 id가 존재하지 않는다). 두 작업이 한 트랜잭션에 있으므로 순서와
    // 무관하게 양방향 원자성은 성립한다 - 전이가 거부되면 콘텐츠도 영속되지 않고, 콘텐츠
    // 저장이 실패하면 전이도 반영되지 않는다.
    private void requireCompletionAccepted(ContentSeedExecutionClaim claim, Long resultEntityId) {
        int affected = executionRepository.completeClaimed(
                claim.executionId(), claim.claimToken(), resultEntityId);
        if (affected == 0) {
            throw new ContentSeedClaimRejectedException(claim.executionId());
        }
    }

    // 게시글 저장 본문. 기존 VoteService.createVote를 재사용한다(작성 포인트는 PointService가
    // 봇에게는 이미 지급하지 않는다). contentSeedExecutionId가 있으면 저장된 글에 새겨,
    // DB UNIQUE 제약이 같은 실행 건의 중복 저장을 막는 최후 방어선으로 작동하게 한다.
    //
    // [HARD] 이 메서드에는 @Transactional을 붙이지 않는다(클래스 주석 참고).
    private Long persistBotPost(Long botMemberId, GeneratedPost post, Long contentSeedExecutionId) {
        Long voteId = voteService.createVote(botMemberId, toVoteCreateRequest(post));
        if (contentSeedExecutionId != null) {
            voteRepository.findById(voteId)
                    .orElseThrow(() -> new IllegalStateException("방금 저장한 게시글을 찾을 수 없습니다: " + voteId))
                    .markContentSeedExecution(contentSeedExecutionId);
        }
        return voteId;
    }

    // 상호작용 저장 본문. 투표는 ContentSeedVotePersister로 부작용 없이, 댓글은 기존
    // CommentService.createComment로 저장한다.
    //
    // Vote/VoteOption을 이 트랜잭션에서 처음 읽을 때부터 findByIdForUpdate /
    // findByVoteIdAndLabelForUpdate로 잠궈야 한다. 먼저 findById로 잠금 없이
    // 읽어버리면 그 엔티티가 영속성 컨텍스트에 캐시되고, 이후 votePersister
    // .saveVote() 안에서 findByIdForUpdate를 다시 호출해도 Hibernate는 DB
    // 락만 잡을 뿐 이미 캐시된(옛 카운트) 엔티티를 그대로 돌려준다 - 그 결과
    // 락을 기다린 뒤에도 오래된 카운트로 증가시키는 Lost Update가 남는다(#351).
    // 자동 단건 경로의 REQUIRED 진입점도 이 메서드를 통해 투표를 처음 읽으므로, 대상 선정과
    // 그 밖의 잠금 없는 Vote 조회는 반드시 저장 트랜잭션 개시 전에 끝나 있어야 한다.
    //
    // [HARD] 이 메서드에는 @Transactional을 붙이지 않는다(클래스 주석 참고).
    private Long persistBotInteraction(
            Long botMemberId, GeneratedInteraction interaction, Long contentSeedExecutionId) {
        Member bot = memberRepository.findById(botMemberId)
                .orElseThrow(() -> new IllegalArgumentException("존재하지 않는 봇 회원입니다: " + botMemberId));
        Vote vote = voteRepository.findByIdForUpdate(interaction.targetPostId())
                .orElseThrow(() -> new IllegalArgumentException("존재하지 않는 게시글입니다: " + interaction.targetPostId()));
        VoteOption selectedOption = findOptionForUpdate(vote.getId(), interaction.selectedOption());

        votePersister.saveVote(bot, vote, selectedOption);

        Long commentId = commentService.createComment(vote.getId(), botMemberId,
                CommentPostRequest.builder().content(interaction.comment()).build());
        if (contentSeedExecutionId != null) {
            Comment saved = commentRepository.findById(commentId)
                    .orElseThrow(() -> new IllegalStateException("방금 저장한 댓글을 찾을 수 없습니다: " + commentId));
            saved.markContentSeedExecution(contentSeedExecutionId);
        }
        return commentId;
    }

    private VoteOption findOptionForUpdate(Long voteId, GeneratedInteraction.SelectedOption selected) {
        VoteLabel label = selected == GeneratedInteraction.SelectedOption.A ? VoteLabel.A : VoteLabel.B;
        return voteOptionRepository.findByVoteIdAndLabelForUpdate(voteId, label)
                .orElseThrow(() -> new IllegalStateException(
                        "게시글 " + voteId + "에 " + label + " 선택지가 없습니다."));
    }

    private VoteCreateRequest toVoteCreateRequest(GeneratedPost post) {
        return VoteCreateRequest.builder()
                .title(post.title())
                .content(post.body())
                .category(post.category().toVoteCategory())
                .options(List.of(
                        VoteCreateRequest.OptionRequest.builder().content(post.optionA()).build(),
                        VoteCreateRequest.OptionRequest.builder().content(post.optionB()).build()
                ))
                .build();
    }
}
