package com.valanse.valanse.service.ContentSeedService;

import com.valanse.valanse.domain.ContentSeedExecution;
import com.valanse.valanse.domain.Member;
import com.valanse.valanse.domain.Vote;
import com.valanse.valanse.domain.enums.ContentSeedExecutionStatus;
import com.valanse.valanse.domain.enums.ContentSeedExecutionType;
import com.valanse.valanse.domain.enums.PinType;
import com.valanse.valanse.domain.enums.Role;
import com.valanse.valanse.domain.enums.SocialType;
import com.valanse.valanse.domain.enums.VoteCategory;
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
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 여러 인스턴스가 같은 실행 행을 동시에 집거나 동시에 저장을 끝내려 할 때의 불변식을 검증합니다
 * (SPEC-CONTENT-361 M6 — AC-009 e 의 통합 범위, AC-005 의 최후 방어선).
 *
 * <p>두 방어선이 서로 다른 경합을 맡는다는 점이 이 테스트의 요지다.
 * <b>선점 토큰 가드(M2)</b>는 "토큰이 달라진" 경합 — 재선점·취소로 토큰이 무효가 된 작업자 — 를 거른다.
 * 그러나 같은 토큰을 든 두 작업자(ShedLock 공백이나 인스턴스 중복 기동으로 같은 선점이 두 번 흘러간 경우)는
 * 토큰만으로 구별할 수 없고, 이때 중복 저장을 막는 것은 <b>DB UNIQUE 제약(M1)</b>이다.
 * 둘 중 하나만 있으면 막히지 않는 경합이 남는다.
 */
@SpringBootTest
@ActiveProfiles("test")
class ContentSeedMultiInstanceIntegrationTest {

    private static final LocalDate WEEK_START = LocalDate.of(2026, 11, 30);
    private static final LocalDateTime SCHEDULED_AT = LocalDateTime.of(2026, 12, 1, 9, 0);

    @Autowired private ContentSeedPersistenceService persistenceService;
    @Autowired private ContentSeedExecutionRepository executionRepository;
    @Autowired private MemberRepository memberRepository;
    @Autowired private VoteRepository voteRepository;
    @Autowired private VoteOptionRepository voteOptionRepository;
    @Autowired private MemberVoteOptionRepository memberVoteOptionRepository;
    @Autowired private CommentRepository commentRepository;
    @Autowired private CommentGroupRepository commentGroupRepository;
    @Autowired private PointHistoryRepository pointHistoryRepository;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private EntityManager entityManager;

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
    @DisplayName("두 인스턴스가 같은 PENDING 행을 동시에 선점하면 정확히 한 쪽만 성공한다 (AC-009 e)")
    void claimPending_ConcurrentAttemptsOnSameRow_ExactlyOneSucceeds() throws Exception {
        Member bot = saveBot("multi-bot-501");
        ContentSeedExecution pending = savePending(bot.getId());
        LocalDateTime now = SCHEDULED_AT.plusMinutes(1);

        List<Integer> affectedRows = new CopyOnWriteArrayList<>();
        runConcurrently(List.of(
                claimTask(pending.getId(), "instance-A-token", now, affectedRows),
                claimTask(pending.getId(), "instance-B-token", now, affectedRows)));

        assertThat(affectedRows)
                .as("조건부 UPDATE 의 영향 행 합이 2면 두 인스턴스가 같은 건을 중복 처리한다")
                .containsExactlyInAnyOrder(1, 0);

        ContentSeedExecution claimed = executionRepository.findById(pending.getId()).orElseThrow();
        assertThat(claimed.getStatus()).isEqualTo(ContentSeedExecutionStatus.RUNNING);
        assertThat(claimed.getClaimToken()).isIn("instance-A-token", "instance-B-token");
        assertThat(claimed.getAttemptCount())
                .as("선점에 실패한 쪽이 attempt_count 를 올리면 재시도 예산이 잘못 소진된다")
                .isEqualTo(1);
    }

    @Test
    @DisplayName("같은 토큰을 든 두 작업자가 동시에 저장을 끝내도 콘텐츠는 한 번만 영속된다 (AC-005 + AC-009 e)")
    void completeBotPost_ConcurrentCompletionsOnSameExecution_PersistsContentExactlyOnce() throws Exception {
        Member bot = saveBot("multi-bot-502");
        ContentSeedExecution running = saveRunning(bot.getId(), "shared-token");

        List<Throwable> failures = new CopyOnWriteArrayList<>();
        List<Long> savedVoteIds = new CopyOnWriteArrayList<>();
        runConcurrently(List.of(
                completeTask(running.getId(), bot.getId(), "shared-token", "동시저장-A", savedVoteIds, failures),
                completeTask(running.getId(), bot.getId(), "shared-token", "동시저장-B", savedVoteIds, failures)));

        assertThat(savedVoteIds).hasSize(1);
        // 패자가 UNIQUE 제약(같은 실행 건 id 로 두 번째 게시글 저장)에 걸릴 수도, 완료 전이 가드
        // (이미 COMPLETED 라 영향 행 0)에 걸릴 수도 있다 — 스레드 순서에 따라 어느 방어선이 먼저
        // 닿는지만 달라지며, 어느 쪽이든 콘텐츠는 영속되지 않는다.
        assertThat(failures).hasSize(1);
        assertThat(failures.get(0))
                .isInstanceOfAny(DataIntegrityViolationException.class, ContentSeedClaimRejectedException.class);

        List<Vote> votes = voteRepository.findAll();
        assertThat(votes).hasSize(1);
        assertThat(votes.get(0).getContentSeedExecutionId()).isEqualTo(running.getId());

        ContentSeedExecution completed = executionRepository.findById(running.getId()).orElseThrow();
        assertThat(completed.getStatus()).isEqualTo(ContentSeedExecutionStatus.COMPLETED);
        assertThat(completed.getResultEntityId()).isEqualTo(savedVoteIds.get(0));
    }

    @Test
    @DisplayName("같은 실행 건 id 를 두 게시글에 새기려 하면 DB UNIQUE 제약이 막는다 — 최후 방어선 (AC-005)")
    void voteUniqueConstraint_RejectsSecondStampOfSameExecutionId() {
        Member author = saveBot("multi-bot-503");
        Vote first = saveVoteWithOptions(author, "첫 글");
        Vote second = saveVoteWithOptions(author, "둘째 글");
        ContentSeedExecution running = saveRunning(author.getId(), "token-1");

        stampExecutionId(first.getId(), running.getId());

        assertThatThrownBy(() -> stampExecutionId(second.getId(), running.getId()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    private Callable<Void> claimTask(Long executionId, String token, LocalDateTime now, List<Integer> affectedRows) {
        return () -> {
            // 조건부 UPDATE 는 각 인스턴스의 독립 트랜잭션에서 커밋돼야 경합이 재현된다.
            affectedRows.add(inTransaction(() -> executionRepository.claimPending(executionId, token, now)));
            return null;
        };
    }

    private Callable<Void> completeTask(
            Long executionId, Long botId, String token, String title,
            List<Long> savedVoteIds, List<Throwable> failures) {
        return () -> {
            try {
                savedVoteIds.add(persistenceService.completeBotPost(
                        new ContentSeedExecutionClaim(executionId, token, botId), post(title)));
            } catch (Throwable failure) {
                failures.add(failure);
            }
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

    private void stampExecutionId(Long voteId, Long executionId) {
        inTransaction(() -> {
            voteRepository.findById(voteId).orElseThrow().markContentSeedExecution(executionId);
            voteRepository.flush();
            return null;
        });
    }

    private ContentSeedExecution savePending(Long botMemberId) {
        return inTransaction(() -> executionRepository.saveAndFlush(row(botMemberId)
                .status(ContentSeedExecutionStatus.PENDING)
                .attemptCount(0)
                .build()));
    }

    private ContentSeedExecution saveRunning(Long botMemberId, String claimToken) {
        return inTransaction(() -> executionRepository.saveAndFlush(row(botMemberId)
                .status(ContentSeedExecutionStatus.RUNNING)
                .claimToken(claimToken)
                .claimedAt(SCHEDULED_AT)
                .attemptCount(1)
                .build()));
    }

    private ContentSeedExecution.ContentSeedExecutionBuilder row(Long botMemberId) {
        return ContentSeedExecution.builder()
                .weekStart(WEEK_START)
                .executionType(ContentSeedExecutionType.POST)
                .scheduledAt(SCHEDULED_AT)
                .botMemberId(botMemberId);
    }

    private Member saveBot(String socialId) {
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
            Member managed = memberRepository.findById(member.getId()).orElseThrow();
            Vote vote = Vote.builder()
                    .member(managed)
                    .title(title)
                    .content("content")
                    .category(VoteCategory.FOOD)
                    .totalVoteCount(0)
                    .pinType(PinType.NONE)
                    .build();
            vote.addVoteOption(com.valanse.valanse.domain.VoteOption.builder()
                    .content("option-A").label(com.valanse.valanse.domain.enums.VoteLabel.A).voteCount(0).build());
            vote.addVoteOption(com.valanse.valanse.domain.VoteOption.builder()
                    .content("option-B").label(com.valanse.valanse.domain.enums.VoteLabel.B).voteCount(0).build());
            return voteRepository.saveAndFlush(vote);
        });
    }

    private GeneratedPost post(String title) {
        return new GeneratedPost(title, "본문입니다", "A를 고른다", "B를 고른다", GeneratableVoteCategory.FOOD, null);
    }

    private <T> T inTransaction(Supplier<T> supplier) {
        return new TransactionTemplate(transactionManager).execute(status -> supplier.get());
    }
}
