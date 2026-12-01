package com.valanse.valanse.service.ContentSeedService;

import com.valanse.valanse.common.config.ContentSeedProperties;
import com.valanse.valanse.domain.Member;
import com.valanse.valanse.domain.Vote;
import com.valanse.valanse.domain.enums.Role;
import com.valanse.valanse.domain.enums.SocialType;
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
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.lang.reflect.Method;
import java.time.LocalDate;
import java.util.List;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 관리자 수동 실행 경로가 본 SPEC의 변경 이후에도 그대로인지 지키는 호환성 테스트입니다
 * (SPEC-CONTENT-361 M6 — AC-015).
 *
 * <p>503/409/202 응답과 락 이름은 {@code ContentSeedAdminControllerTest}, 배치 교차 저장과 항목 단위
 * 실패 격리는 {@code ContentSeedOrchestratorTest} · {@code ContentSeedPersistenceServiceTest},
 * 에폭 셔플의 분포 성질은 {@code BotAccountSelectorTest} 가 이미 지킨다. 여기서는 그 테스트들이
 * <b>직접 단정하지 않는 구조적 전제</b>만 못 박는다 — D4 가 트랜잭션 경계를 재구성하고 D7 이 봇 선정
 * 메서드를 추가하면서 조용히 깨질 수 있는 지점들이다.
 */
@SpringBootTest
@ActiveProfiles("test")
class ContentSeedManualRunCompatibilityTest {

    @Autowired private ContentSeedPersistenceService persistenceService;
    @Autowired private BotAccountSelector botAccountSelector;
    @Autowired private ContentSeedProperties properties;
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
    @DisplayName("[HARD] 수동 배치 진입점은 REQUIRES_NEW, 자동 단건 진입점은 REQUIRED 를 유지한다 (AC-015 b)")
    void entryPoints_KeepTheirTransactionBoundaries() {
        // REQUIRES_NEW 가 REQUIRED 로 바뀌면 수동 실행 중 1건 실패가 앞서 커밋된 항목까지 롤백시킨다.
        assertPropagation("saveBotPost", Propagation.REQUIRES_NEW);
        assertPropagation("saveBotInteraction", Propagation.REQUIRES_NEW);
        // REQUIRED 가 REQUIRES_NEW 로 바뀌면 콘텐츠 저장과 완료 전이가 서로 다른 트랜잭션에 놓여 원자성이 사라진다.
        assertPropagation("completeBotPost", Propagation.REQUIRED);
        assertPropagation("completeBotInteraction", Propagation.REQUIRED);
    }

    @Test
    @DisplayName("BotAccountSelector 의 에폭 기반 메서드가 시그니처·동작 그대로 남아 있다 (AC-015 c)")
    void botAccountSelector_KeepsEpochBasedMethodsUnchanged() {
        saveBots(5);

        // D7 은 신규 배정 메서드를 추가했을 뿐, 수동 실행이 공유하는 두 메서드는 그대로여야 한다.
        assertThat(declaredMethod(BotAccountSelector.class, "selectActiveBots").getReturnType())
                .isEqualTo(List.class);
        assertThat(declaredMethod(BotAccountSelector.class, "selectActiveBots", LocalDate.class).getReturnType())
                .isEqualTo(List.class);

        LocalDate monday = LocalDate.of(2026, 12, 7);
        List<Long> fromMonday = botIds(botAccountSelector.selectActiveBots(monday));
        List<Long> fromThursday = botIds(botAccountSelector.selectActiveBots(monday.plusDays(3)));

        assertThat(fromMonday)
                .as("같은 주의 자동 실행과 수동 실행은 항상 같은 봇 조합을 받아야 한다")
                .isEqualTo(fromThursday);
        assertThat(fromMonday).hasSize(Math.min(properties.getBotsPerRun(), 5));
        assertThat(botIds(botAccountSelector.selectActiveBots())).hasSize(fromMonday.size());
    }

    @Test
    @DisplayName("수동 실행 결과는 실행 건 id 가 NULL 이라 UNIQUE 제약에 걸리지 않고 여러 건 공존한다 (AC-005 + AC-015)")
    void manualRunResults_AreNotStampedWithExecutionId() {
        Member bot = saveBot("manual-bot-601");

        List<Long> voteIds = List.of(
                persistenceService.saveBotPost(bot.getId(), post("수동 글 1")),
                persistenceService.saveBotPost(bot.getId(), post("수동 글 2")),
                persistenceService.saveBotPost(bot.getId(), post("수동 글 3")));

        for (Long voteId : voteIds) {
            Vote saved = voteRepository.findById(voteId).orElseThrow();
            assertThat(saved.getContentSeedExecutionId())
                    .as("수동 실행 결과에 실행 건 id 가 새겨지면 두 번째 건부터 UNIQUE 제약에 걸려 저장이 실패한다")
                    .isNull();
        }
        assertThat(executionRepository.count())
                .as("수동 실행은 주간 실행 계획 행을 만들거나 소비하지 않는다(#368 범위 밖)")
                .isZero();
    }

    private void assertPropagation(String methodName, Propagation expected) {
        Transactional annotation = methodByName(ContentSeedPersistenceService.class, methodName)
                .getAnnotation(Transactional.class);
        assertThat(annotation).as("%s 의 @Transactional", methodName).isNotNull();
        assertThat(annotation.propagation()).as("%s 의 전파 속성", methodName).isEqualTo(expected);
    }

    private Method methodByName(Class<?> type, String name) {
        for (Method method : type.getDeclaredMethods()) {
            if (method.getName().equals(name)) {
                return method;
            }
        }
        throw new AssertionError(type.getSimpleName() + " 에 " + name + " 메서드가 없습니다.");
    }

    private Method declaredMethod(Class<?> type, String name, Class<?>... parameterTypes) {
        try {
            return type.getDeclaredMethod(name, parameterTypes);
        } catch (NoSuchMethodException e) {
            throw new AssertionError(type.getSimpleName() + " 에 " + name + " 메서드가 없습니다.", e);
        }
    }

    private List<Long> botIds(List<Member> bots) {
        return bots.stream().map(Member::getId).toList();
    }

    private void saveBots(int count) {
        for (int i = 0; i < count; i++) {
            saveBot("compat-bot-" + i);
        }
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

    private GeneratedPost post(String title) {
        return new GeneratedPost(title, "본문입니다", "A를 고른다", "B를 고른다", GeneratableVoteCategory.FOOD, null);
    }

    private <T> T inTransaction(Supplier<T> supplier) {
        return new TransactionTemplate(transactionManager).execute(status -> supplier.get());
    }
}
