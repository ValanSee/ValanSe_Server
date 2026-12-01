package com.valanse.valanse.service.ContentSeedService;

import com.valanse.valanse.domain.Comment;
import com.valanse.valanse.domain.ContentSeedExecution;
import com.valanse.valanse.domain.Member;
import com.valanse.valanse.domain.Vote;
import com.valanse.valanse.domain.VoteOption;
import com.valanse.valanse.domain.enums.ContentSeedExecutionStatus;
import com.valanse.valanse.domain.enums.ContentSeedExecutionType;
import com.valanse.valanse.domain.enums.PinType;
import com.valanse.valanse.domain.enums.Role;
import com.valanse.valanse.domain.enums.SocialType;
import com.valanse.valanse.domain.enums.VoteCategory;
import com.valanse.valanse.domain.enums.VoteLabel;
import com.valanse.valanse.repository.CommentGroupRepository;
import com.valanse.valanse.repository.CommentRepository;
import com.valanse.valanse.repository.ContentSeedExecutionRepository;
import com.valanse.valanse.repository.MemberRepository;
import com.valanse.valanse.repository.MemberVoteOptionRepository;
import com.valanse.valanse.repository.PointHistoryRepository;
import com.valanse.valanse.repository.VoteOptionRepository;
import com.valanse.valanse.repository.VoteRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.lang.reflect.Method;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 자동 단건 저장 경로(신규 REQUIRED 진입점)가 "콘텐츠 저장 + 완료 전이"를 한 트랜잭션으로 묶는지 검증합니다
 * (SPEC-CONTENT-361 M2 — AC-006, AC-007, AC-008).
 * 기존 관리자 수동 배치 경로의 REQUIRES_NEW 동작은 ContentSeedPersistenceServiceTest 가 계속 지킵니다.
 */
@SpringBootTest
@ActiveProfiles("test")
class ContentSeedAutomaticPersistenceTest {

    private static final LocalDate WEEK_START = LocalDate.of(2026, 11, 30);
    private static final LocalDateTime SCHEDULED_AT = LocalDateTime.of(2026, 12, 1, 9, 0);

    @Autowired private ContentSeedPersistenceService persistenceService;
    @Autowired private ContentSeedExecutionRepository executionRepository;
    @Autowired private MemberRepository memberRepository;
    @Autowired private VoteRepository voteRepository;
    @Autowired private VoteOptionRepository voteOptionRepository;
    @Autowired private MemberVoteOptionRepository memberVoteOptionRepository;
    @Autowired private CommentGroupRepository commentGroupRepository;
    @Autowired private CommentRepository commentRepository;
    @Autowired private PointHistoryRepository pointHistoryRepository;
    @Autowired private PlatformTransactionManager transactionManager;

    @BeforeEach
    @AfterEach
    void cleanUp() {
        inTransaction(() -> {
            memberVoteOptionRepository.deleteAllInBatch();
            pointHistoryRepository.deleteAllInBatch();
            commentRepository.deleteAllInBatch();
            commentGroupRepository.deleteAllInBatch();
            voteOptionRepository.deleteAllInBatch();
            voteRepository.deleteAllInBatch();
            memberRepository.deleteAllInBatch();
            executionRepository.deleteAllInBatch();
            return null;
        });
    }

    @Test
    @DisplayName("[HARD] 추출된 내부 저장 메서드에는 @Transactional 이 없다 — 자기호출이 프록시를 우회하므로 조용히 무시된다")
    void extractedInternalSaveMethodsCarryNoTransactionalAnnotation() {
        for (String name : new String[]{"persistBotPost", "persistBotInteraction"}) {
            Method method = findDeclaredMethod(name);
            assertThat(method.isAnnotationPresent(Transactional.class))
                    .as("%s 에 @Transactional 이 붙으면 트랜잭션 경계가 있다고 읽히지만 실제로는 없다", name)
                    .isFalse();
            assertThat(method.isAnnotationPresent(jakarta.transaction.Transactional.class))
                    .as("%s (jakarta)", name)
                    .isFalse();
        }
    }

    @Test
    @DisplayName("토큰과 RUNNING 상태가 맞으면 게시글 저장과 완료 전이가 함께 커밋된다")
    void completeBotPost_CommitsContentAndCompletionTogether() {
        Member bot = saveMember("auto-bot-401");
        ContentSeedExecution execution = saveExecution(ContentSeedExecutionType.POST, "token-1", bot.getId());
        GeneratedPost post = post("자동저장제목");

        Long voteId = persistenceService.completeBotPost(
                new ContentSeedExecutionClaim(execution.getId(), "token-1", bot.getId()), post);

        ContentSeedExecution completed = executionRepository.findById(execution.getId()).orElseThrow();
        assertThat(completed.getStatus()).isEqualTo(ContentSeedExecutionStatus.COMPLETED);
        assertThat(completed.getResultEntityId()).isEqualTo(voteId);
        inTransaction(() -> {
            Vote saved = voteRepository.findById(voteId).orElseThrow();
            assertThat(saved.getTitle()).isEqualTo("자동저장제목");
            assertThat(saved.getContentSeedExecutionId()).isEqualTo(execution.getId());
            return null;
        });
    }

    @Test
    @DisplayName("재선점으로 토큰이 바뀐 뒤 늦게 돌아온 작업자의 결과는 버려진다 (AC-006)")
    void completeBotPost_DiscardsLateWorkerResultAfterReclaim() {
        Member bot = saveMember("auto-bot-402");
        ContentSeedExecution execution = saveExecution(ContentSeedExecutionType.POST, "token-B", bot.getId());

        Assertions.assertThrows(ContentSeedClaimRejectedException.class, () ->
                persistenceService.completeBotPost(
                        new ContentSeedExecutionClaim(execution.getId(), "token-A", bot.getId()),
                        post("버려질제목")));

        assertThat(voteRepository.findAll()).isEmpty();
        ContentSeedExecution unchanged = executionRepository.findById(execution.getId()).orElseThrow();
        assertThat(unchanged.getStatus()).isEqualTo(ContentSeedExecutionStatus.RUNNING);
        assertThat(unchanged.getResultEntityId()).isNull();
    }

    @Test
    @DisplayName("취소된 행은 옛 토큰으로 되살아나지 않고 콘텐츠도 저장되지 않는다 (AC-007)")
    void completeBotPost_RejectsCancelledExecution() {
        Member bot = saveMember("auto-bot-403");
        ContentSeedExecution execution = saveExecution(ContentSeedExecutionType.POST, "token-1", bot.getId());
        inTransaction(() -> executionRepository.cancel(execution.getId(), "token-reissued"));

        Assertions.assertThrows(ContentSeedClaimRejectedException.class, () ->
                persistenceService.completeBotPost(
                        new ContentSeedExecutionClaim(execution.getId(), "token-1", bot.getId()),
                        post("취소된주차제목")));

        assertThat(voteRepository.findAll()).isEmpty();
        assertThat(executionRepository.findById(execution.getId()).orElseThrow().getStatus())
                .isEqualTo(ContentSeedExecutionStatus.CANCELLED);
    }

    @Test
    @DisplayName("콘텐츠 저장이 실패하면 실행 행이 COMPLETED 로 전이되지 않는다 (AC-008 역방향)")
    void completeBotInteraction_ContentFailureLeavesExecutionUncompleted() {
        Member bot = saveMember("auto-bot-404");
        ContentSeedExecution execution = saveExecution(ContentSeedExecutionType.COMMENT, "token-1", bot.getId());
        GeneratedInteraction badInteraction = new GeneratedInteraction(
                -1L, GeneratedInteraction.SelectedOption.A, "존재하지 않는 게시글");

        Assertions.assertThrows(IllegalArgumentException.class, () ->
                persistenceService.completeBotInteraction(
                        new ContentSeedExecutionClaim(execution.getId(), "token-1", bot.getId()), badInteraction));

        ContentSeedExecution unchanged = executionRepository.findById(execution.getId()).orElseThrow();
        assertThat(unchanged.getStatus()).isEqualTo(ContentSeedExecutionStatus.RUNNING);
        assertThat(unchanged.getResultEntityId()).isNull();
        assertThat(commentRepository.findAll()).isEmpty();
    }

    @Test
    @DisplayName("자동 단건 상호작용 저장은 투표 카운트를 올리고 댓글에 실행 건 id 를 새긴다")
    void completeBotInteraction_PersistsVoteAndStampsComment() {
        Member author = saveMember("auto-author-405");
        Vote target = saveVoteWithOptions(author, "자동대상제목");
        Member bot = saveMember("auto-bot-405");
        ContentSeedExecution execution = saveExecution(ContentSeedExecutionType.COMMENT, "token-1", bot.getId());

        Long commentId = persistenceService.completeBotInteraction(
                new ContentSeedExecutionClaim(execution.getId(), "token-1", bot.getId()),
                new GeneratedInteraction(target.getId(), GeneratedInteraction.SelectedOption.A, "저는 A가 좋아요"));

        ContentSeedExecution completed = executionRepository.findById(execution.getId()).orElseThrow();
        assertThat(completed.getStatus()).isEqualTo(ContentSeedExecutionStatus.COMPLETED);
        assertThat(completed.getResultEntityId()).isEqualTo(commentId);
        Comment comment = commentRepository.findById(commentId).orElseThrow();
        assertThat(comment.getContentSeedExecutionId()).isEqualTo(execution.getId());
        assertThat(memberVoteOptionRepository.findByMemberIdAndVoteId(bot.getId(), target.getId())).isPresent();
        assertThat(voteRepository.findById(target.getId()).orElseThrow().getTotalVoteCount()).isEqualTo(1);
    }

    private Method findDeclaredMethod(String name) {
        for (Method method : ContentSeedPersistenceService.class.getDeclaredMethods()) {
            if (method.getName().equals(name)) return method;
        }
        throw new AssertionError("추출된 내부 저장 메서드를 찾을 수 없습니다: " + name);
    }

    private ContentSeedExecution saveExecution(ContentSeedExecutionType type, String claimToken, Long botMemberId) {
        return inTransaction(() -> executionRepository.saveAndFlush(ContentSeedExecution.builder()
                .weekStart(WEEK_START)
                .executionType(type)
                .scheduledAt(SCHEDULED_AT)
                .botMemberId(botMemberId)
                .status(ContentSeedExecutionStatus.RUNNING)
                .claimToken(claimToken)
                .claimedAt(SCHEDULED_AT)
                .attemptCount(1)
                .build()));
    }

    private GeneratedPost post(String title) {
        return new GeneratedPost(title, "본문입니다", "A를 고른다", "B를 고른다", GeneratableVoteCategory.FOOD, null);
    }

    private Member saveMember(String socialId) {
        return inTransaction(() -> memberRepository.save(Member.builder()
                .socialId(socialId)
                .email(socialId + "@example.com")
                .name(socialId)
                .nickname(socialId)
                .role(Role.USER)
                .socialType(SocialType.KAKAO)
                .isBot(true)
                .build()));
    }

    private Vote saveVoteWithOptions(Member member, String title) {
        return inTransaction(() -> {
            Member managedMember = memberRepository.findById(member.getId()).orElseThrow();
            Vote vote = Vote.builder()
                    .member(managedMember)
                    .title(title)
                    .content("content")
                    .category(VoteCategory.FOOD)
                    .totalVoteCount(0)
                    .pinType(PinType.NONE)
                    .build();
            vote.addVoteOption(VoteOption.builder().content("option-A").label(VoteLabel.A).voteCount(0).build());
            vote.addVoteOption(VoteOption.builder().content("option-B").label(VoteLabel.B).voteCount(0).build());
            return voteRepository.saveAndFlush(vote);
        });
    }

    private <T> T inTransaction(Supplier<T> supplier) {
        return new TransactionTemplate(transactionManager).execute(status -> supplier.get());
    }
}
