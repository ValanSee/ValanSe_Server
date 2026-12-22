package com.valanse.valanse.service.ContentSeedService;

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
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mockingDetails;

/**
 * 이슈 #351 Lost Update 가 D4 트랜잭션 경계 재구성 이후에도 재발하지 않는지 검증합니다
 * (SPEC-CONTENT-361 M6 — AC-016).
 *
 * <p>{@code ConcurrencyIntegrityTest} 는 관리자 수동 배치 경로({@code saveBotInteraction}, REQUIRES_NEW)를
 * 지키고 있다. 여기서 보는 것은 D4 가 새로 만든 <b>자동 단건 경로</b>({@code completeBotInteraction}, REQUIRED)다 —
 * 같은 저장 본문을 공유하지만 트랜잭션 경계가 다르므로, 수동 경로가 그린이어도 이 경로에서 보호가 깨질 수 있다.
 *
 * <p>검증은 두 겹이다. (1) 같은 게시글을 대상으로 두 봇 투표를 경합시켜 카운트가 정확히 2 증가하는지 보고,
 * (2) 저장 트랜잭션 안에서 {@code Vote}/{@code VoteOption} 을 <b>처음 읽을 때</b> 잠금 조회를 쓰는지 호출 순서로 본다.
 * (2)가 따로 필요한 이유: 잠금 없는 선행 조회가 끼어들면 그 엔티티가 영속성 컨텍스트에 캐시되고, 이후
 * {@code findByIdForUpdate} 가 DB 락만 잡은 채 <b>캐시된 옛 카운트</b>를 돌려주어 락을 기다린 뒤에도
 * Lost Update 가 남는다. 이 결함은 스레드 타이밍에 따라 (1)에서 간헐적으로만 드러나므로 구조로 못 박아 둔다.
 */
@SpringBootTest
@ActiveProfiles("test")
class ContentSeedLostUpdateNonRegressionTest {

    private static final LocalDate WEEK_START = LocalDate.of(2026, 11, 30);
    private static final LocalDateTime SCHEDULED_AT = LocalDateTime.of(2026, 12, 1, 9, 0);

    @Autowired private ContentSeedPersistenceService persistenceService;
    @Autowired private ContentSeedExecutionRepository executionRepository;
    @Autowired private MemberRepository memberRepository;
    @Autowired private MemberVoteOptionRepository memberVoteOptionRepository;
    @Autowired private CommentRepository commentRepository;
    @Autowired private CommentGroupRepository commentGroupRepository;
    @Autowired private PointHistoryRepository pointHistoryRepository;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private EntityManager entityManager;

    // 호출 순서를 읽기 위한 spy. 기본 동작은 실제 메서드 그대로이므로 저장 경로는 운영과 동일하게 돈다.
    @MockitoSpyBean private VoteRepository voteRepository;
    @MockitoSpyBean private VoteOptionRepository voteOptionRepository;

    @BeforeEach
    @AfterEach
    void cleanUp() {
        inTransaction(() -> {
            memberVoteOptionRepository.deleteAllInBatch();
            pointHistoryRepository.deleteAllInBatch();
            commentRepository.deleteAllInBatch();
            commentGroupRepository.deleteAllInBatch();
            voteOptionRepository.deleteAllInBatch();
            entityManager.createNativeQuery("DELETE FROM vote").executeUpdate();
            memberRepository.deleteAllInBatch();
            executionRepository.deleteAllInBatch();
            return null;
        });
    }

    @Test
    @DisplayName("같은 게시글 대상 봇 투표 2건이 경합해도 카운트가 정확히 2 증가한다 — #351 비회귀 (AC-016)")
    void completeBotInteraction_ConcurrentBotVotesOnSamePost_IncrementCountByExactlyTwo() throws Exception {
        Member author = saveMember("lost-update-author", false);
        Vote target = saveVoteWithOptions(author, "경합 대상 게시글");
        VoteOption optionA = target.getVoteOptions().get(0);

        Member firstBot = saveMember("lost-update-bot-1", true);
        Member secondBot = saveMember("lost-update-bot-2", true);
        ContentSeedExecution firstExecution = saveRunning(firstBot.getId(), "token-bot-1");
        ContentSeedExecution secondExecution = saveRunning(secondBot.getId(), "token-bot-2");

        runConcurrently(List.of(
                interactionTask(firstExecution.getId(), firstBot.getId(), "token-bot-1", target.getId()),
                interactionTask(secondExecution.getId(), secondBot.getId(), "token-bot-2", target.getId())));

        Vote reloaded = voteRepository.findById(target.getId()).orElseThrow();
        VoteOption reloadedOption = voteOptionRepository.findById(optionA.getId()).orElseThrow();
        long voteRows = memberVoteOptionRepository.findAll().stream()
                .filter(row -> row.getVote().getId().equals(target.getId()))
                .count();

        assertThat(voteRows).isEqualTo(2);
        assertThat(reloaded.getTotalVoteCount())
                .as("카운트가 1이면 한쪽 증가분이 사라진 Lost Update 다(#351)")
                .isEqualTo(2);
        assertThat(reloadedOption.getVoteCount()).isEqualTo(2);
        assertThat(executionRepository.findById(firstExecution.getId()).orElseThrow().getStatus())
                .isEqualTo(ContentSeedExecutionStatus.COMPLETED);
        assertThat(executionRepository.findById(secondExecution.getId()).orElseThrow().getStatus())
                .isEqualTo(ContentSeedExecutionStatus.COMPLETED);
    }

    @Test
    @DisplayName("[HARD] 저장 트랜잭션의 첫 Vote·VoteOption 읽기는 잠금 조회다 (AC-016 구조 검증)")
    void completeBotInteraction_FirstVoteReadInsideTransactionIsTheLockingRead() {
        Member author = saveMember("locking-read-author", false);
        Vote target = saveVoteWithOptions(author, "잠금 조회 대상");
        Member bot = saveMember("locking-read-bot", true);
        ContentSeedExecution execution = saveRunning(bot.getId(), "token-1");

        // 준비 단계의 조회를 지워, 저장 경로 안에서 일어난 호출만 순서대로 남게 한다.
        clearInvocations(voteRepository, voteOptionRepository);

        persistenceService.completeBotInteraction(
                new ContentSeedExecutionClaim(execution.getId(), "token-1", bot.getId()),
                new GeneratedInteraction(target.getId(), GeneratedInteraction.SelectedOption.A, "저는 A가 좋아요"));

        assertThat(readMethodNames(voteRepository, "findById", "findByIdForUpdate"))
                .isNotEmpty()
                .element(0)
                .as("잠금 없는 findById 가 먼저 오면 옛 카운트가 캐시되어 락이 무력화된다(#351)")
                .isEqualTo("findByIdForUpdate");
        assertThat(readMethodNames(
                voteOptionRepository, "findById", "findByIdForUpdate", "findByVoteIdAndLabelForUpdate"))
                .isNotEmpty()
                .element(0)
                .as("VoteOption 도 같은 이유로 첫 읽기부터 잠궈야 한다")
                .isEqualTo("findByVoteIdAndLabelForUpdate");
    }

    /** spy 에 기록된 호출 중 조회 메서드만 호출 순서대로 뽑는다. */
    private List<String> readMethodNames(Object spy, String... readMethods) {
        List<String> candidates = List.of(readMethods);
        return mockingDetails(spy).getInvocations().stream()
                .map(invocation -> invocation.getMethod().getName())
                .filter(candidates::contains)
                .toList();
    }

    private Callable<Void> interactionTask(Long executionId, Long botId, String token, Long targetPostId) {
        return () -> {
            persistenceService.completeBotInteraction(
                    new ContentSeedExecutionClaim(executionId, token, botId),
                    new GeneratedInteraction(targetPostId, GeneratedInteraction.SelectedOption.A, "저는 A가 좋아요"));
            return null;
        };
    }

    // 고정 크기 풀 + try-finally 종료. 백그라운드로 남는 스레드를 만들지 않는다.
    private void runConcurrently(List<Callable<Void>> tasks) throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(tasks.size());
        try {
            CountDownLatch ready = new CountDownLatch(tasks.size());
            CountDownLatch start = new CountDownLatch(1);
            List<Future<Void>> futures = new ArrayList<>(tasks.size());
            for (Callable<Void> task : tasks) {
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    start.await();
                    return task.call();
                }));
            }
            assertThat(ready.await(15, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            for (Future<Void> future : futures) {
                future.get(30, TimeUnit.SECONDS);
            }
        } finally {
            executor.shutdownNow();
        }
    }

    private ContentSeedExecution saveRunning(Long botMemberId, String claimToken) {
        return inTransaction(() -> executionRepository.saveAndFlush(ContentSeedExecution.builder()
                .weekStart(WEEK_START)
                .executionType(ContentSeedExecutionType.COMMENT)
                .scheduledAt(SCHEDULED_AT)
                .botMemberId(botMemberId)
                .status(ContentSeedExecutionStatus.RUNNING)
                .claimToken(claimToken)
                .claimedAt(SCHEDULED_AT)
                .attemptCount(1)
                .build()));
    }

    private Member saveMember(String socialId, boolean isBot) {
        return inTransaction(() -> memberRepository.save(Member.builder()
                .socialId(socialId)
                .email(socialId + "@example.com")
                .name(socialId)
                .nickname(socialId)
                .role(Role.USER)
                .socialType(SocialType.KAKAO)
                .isBot(isBot)
                .build()));
    }

    private Vote saveVoteWithOptions(Member member, String title) {
        return inTransaction(() -> {
            Member managed = memberRepository.findById(member.getId()).orElseThrow();
            Vote vote = Vote.builder()
                    .member(managed)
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
