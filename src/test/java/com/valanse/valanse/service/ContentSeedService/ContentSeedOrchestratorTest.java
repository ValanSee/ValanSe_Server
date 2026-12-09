package com.valanse.valanse.service.ContentSeedService;

import com.valanse.valanse.common.config.ContentSeedProperties;
import com.valanse.valanse.common.config.SearchKeywordProperties;
import com.valanse.valanse.domain.Member;
import com.valanse.valanse.domain.MemberProfile;
import com.valanse.valanse.domain.enums.Age;
import com.valanse.valanse.domain.enums.Gender;
import com.valanse.valanse.domain.enums.Role;
import com.valanse.valanse.domain.enums.SearchKeywordSource;
import com.valanse.valanse.service.SearchKeywordService.KeywordCandidate;
import com.valanse.valanse.service.SearchKeywordService.SearchKeywordSelector;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * PR3-4 "전체 생성 오케스트레이션"의 규칙(모든 봇 게시글 생성 후 상호작용 생성,
 * 봇·배치·항목별 실패 격리, 목표/실제 생성량 모델)이 실제로 지켜지는지 검증하는
 * 단위 테스트입니다. Claude 응답 객체(StructuredMessage 등)는 Kotlin internal
 * 생성자라 목킹이 어려우므로(ClaudeContentGeneratorTest의 기존 결정과 동일),
 * ClaudeContentGenerator 자체를 목으로 대체해 오케스트레이션 로직만 검증합니다.
 */
@ExtendWith(MockitoExtension.class)
class ContentSeedOrchestratorTest {

    @Mock private BotAccountSelector botAccountSelector;
    @Mock private ClaudeContentGenerator contentGenerator;
    @Mock private ContentSeedCandidateQueryService candidateQueryService;
    @Mock private ContentSeedPersistenceService persistenceService;
    @Mock private SearchKeywordSelector keywordSelector;

    private ContentSeedOrchestrator orchestrator;
    private ContentSeedProperties properties;
    private SearchKeywordProperties keywordProperties;

    @BeforeEach
    void setUp() {
        properties = new ContentSeedProperties();
        properties.setPostsPerBot(2);
        properties.setInteractionsPerBot(2);
        keywordProperties = new SearchKeywordProperties();
        // runCommentsOnly 경로는 선택기를 호출하지 않으므로 lenient로 둔다.
        lenient().when(keywordSelector.selectForPrompt()).thenReturn(List.of());
        // runCommentsOnly 경로는 게시글 생성 단계를 타지 않으므로(findPostsCreatedToday를 호출하지
        // 않음) lenient로 둔다 - #386 교차저장 재검사의 기본값.
        lenient().when(candidateQueryService.findPostsCreatedToday()).thenReturn(List.of());
        orchestrator = new ContentSeedOrchestrator(
                botAccountSelector, contentGenerator, new ContentQualityGate(),
                candidateQueryService, persistenceService, properties, keywordSelector, keywordProperties,
                // 의미상 중복 가드도 실제 구현을 조립한다 - 플래그·fail-open 분기가 그 쪽에 있으므로
                // 목으로 바꾸면 배선이 아니라 목 자신을 검증하는 테스트가 된다.
                new SemanticDuplicateGuard(contentGenerator, properties));
    }

    @Test
    void 모든_봇의_게시글_생성이_끝난_뒤에_상호작용_생성을_시작한다() {
        // postsPerBot 목표를 못 채우는 빈 배치라 부족분 재시도가 발생하므로,
        // generatePosts 호출 횟수 자체가 아니라 "게시글 단계 전체가 상호작용 단계보다
        // 먼저 끝나는지"만 atLeastOnce로 확인한다(정확한 호출 횟수는 다른 테스트가 검증함).
        Member bot1 = bot(1L, "한입만판사");
        Member bot2 = bot(2L, "연애배심원");
        when(botAccountSelector.selectActiveBots()).thenReturn(List.of(bot1, bot2));
        when(contentGenerator.generatePosts(any(), anyInt(), any()))
                .thenReturn(new GenerationResult<>(new GeneratedPostBatch(List.of()), 1, 1));
        when(candidateQueryService.findInteractionCandidates(any(), any())).thenReturn(List.of());

        orchestrator.run();

        InOrder order = inOrder(contentGenerator, candidateQueryService);
        order.verify(contentGenerator, org.mockito.Mockito.atLeastOnce()).generatePosts(any(), anyInt(), any());
        order.verify(candidateQueryService).findInteractionCandidates(eq(1L), any()); // bot1 interaction
        order.verify(candidateQueryService).findInteractionCandidates(eq(2L), any()); // bot2 interaction
    }

    @Test
    void 품질_미달_게시글은_저장하지_않고_실패로_기록하며_나머지는_저장한다() {
        // targetCount를 1로 두어 saved(1)==target이 되게 하고, PR3-5의 부족분 재시도가
        // 이 테스트(항목 단위 격리)에 끼어들지 않게 한다 - 재시도는 별도 테스트로 검증함.
        properties.setPostsPerBot(1);
        Member bot = bot(1L, "한입만판사");
        when(botAccountSelector.selectActiveBots()).thenReturn(List.of(bot));
        when(candidateQueryService.findInteractionCandidates(any(), any())).thenReturn(List.of());

        GeneratedPost tooLongTitle = new GeneratedPost(
                "가".repeat(30), "본문", "A", "B", GeneratableVoteCategory.FOOD, null);
        GeneratedPost validPost = new GeneratedPost("정상 제목", "본문", "A", "B", GeneratableVoteCategory.FOOD, null);
        when(contentGenerator.generatePosts(any(), anyInt(), any()))
                .thenReturn(new GenerationResult<>(new GeneratedPostBatch(List.of(tooLongTitle, validPost)), 1, 1));
        when(persistenceService.saveBotPost(eq(1L), eq(validPost))).thenReturn(100L);

        ContentSeedRunResult result = orchestrator.run();

        ContentSeedBatchOutcome outcome = result.postOutcomes().get(0);
        assertThat(outcome.savedCount()).isEqualTo(1);
        assertThat(outcome.targetCount()).isEqualTo(1);
        assertThat(outcome.failures()).hasSize(1);
        assertThat(result.savedPostIds()).containsExactly(100L);
        verify(persistenceService, never()).saveBotPost(eq(1L), eq(tooLongTitle));
    }

    @Test
    void 저장_중_예외가_발생해도_다른_항목_저장은_계속된다() {
        properties.setPostsPerBot(1); // 재시도는 별도 테스트로 검증하므로 target==saved로 맞춤
        Member bot = bot(1L, "한입만판사");
        when(botAccountSelector.selectActiveBots()).thenReturn(List.of(bot));
        when(candidateQueryService.findInteractionCandidates(any(), any())).thenReturn(List.of());

        GeneratedPost failingPost = new GeneratedPost("실패할 제목", "본문", "A", "B", GeneratableVoteCategory.FOOD, null);
        GeneratedPost okPost = new GeneratedPost("성공할 제목", "본문", "A", "B", GeneratableVoteCategory.FOOD, null);
        when(contentGenerator.generatePosts(any(), anyInt(), any()))
                .thenReturn(new GenerationResult<>(new GeneratedPostBatch(List.of(failingPost, okPost)), 1, 1));
        doThrow(new RuntimeException("DB 오류")).when(persistenceService).saveBotPost(eq(1L), eq(failingPost));
        when(persistenceService.saveBotPost(eq(1L), eq(okPost))).thenReturn(200L);

        ContentSeedRunResult result = orchestrator.run();

        ContentSeedBatchOutcome outcome = result.postOutcomes().get(0);
        assertThat(outcome.savedCount()).isEqualTo(1);
        assertThat(outcome.failures()).hasSize(1);
        assertThat(outcome.failures().get(0).reason()).contains("DB 오류");
    }

    @Test
    void 이번_실행에서_다른_봇이_먼저_저장한_글과_의미상_중복이면_거절한다() {
        // 제보 사례(#386)를 흉내낸다: 두 봇이 생성 단계에서는 서로의 결과를 보지 못한 채
        // 표현만 다른 같은 주제("연애할 때 연락 빈도" vs "커플 연락 빈도")의 글을 각자
        // 만들어낸다. 교차저장 순서상 bot1이 먼저 저장되므로, bot2의 글은 그 직후
        // "이번 실행에서 이미 저장된 글"과의 재검사에서 걸려야 한다.
        properties.setPostsPerBot(1);
        Member bot1 = bot(1L, "한입만판사");
        Member bot2 = bot(2L, "연애배심원");
        when(botAccountSelector.selectActiveBots()).thenReturn(List.of(bot1, bot2));
        when(candidateQueryService.findInteractionCandidates(any(), any())).thenReturn(List.of());

        GeneratedPost bot1Post = new GeneratedPost(
                "연애할 때 연락 빈도 어느 정도", "본문", "매일 연락", "필요할 때만 연락", GeneratableVoteCategory.LOVE, null);
        GeneratedPost bot2Post = new GeneratedPost(
                "커플 연락 빈도 어느 정도가 적당할까", "본문", "매일 여러 번 연락", "필요할 때만 연락", GeneratableVoteCategory.LOVE, null);
        when(contentGenerator.generatePosts(any(), anyInt(), any()))
                .thenReturn(new GenerationResult<>(new GeneratedPostBatch(List.of(bot1Post)), 1, 1))
                .thenReturn(new GenerationResult<>(new GeneratedPostBatch(List.of(bot2Post)), 1, 1));
        when(persistenceService.saveBotPost(eq(1L), eq(bot1Post))).thenReturn(100L);
        when(contentGenerator.checkSemanticDuplicate(eq(bot2Post), any()))
                .thenReturn(new GenerationResult<>(new SemanticDuplicateVerdict(true, "같은 질문"), 1, 1));

        ContentSeedRunResult result = orchestrator.run();

        ContentSeedBatchOutcome bot1Outcome = result.postOutcomes().get(0);
        assertThat(bot1Outcome.savedCount()).isEqualTo(1);

        ContentSeedBatchOutcome bot2Outcome = result.postOutcomes().get(1);
        assertThat(bot2Outcome.savedCount()).isZero();
        assertThat(bot2Outcome.failures()).isNotEmpty();
        assertThat(bot2Outcome.failures()).anyMatch(f -> f.reason().contains("중복"));
        verify(persistenceService, never()).saveBotPost(eq(2L), eq(bot2Post));
    }

    @Test
    void 오늘_별도_실행이_이미_저장한_글과_의미상_중복이면_거절한다() {
        // 위 테스트는 "같은 실행 내 다른 봇"만 확인한다. 이 테스트는 그와 구분되는 경로를
        // 검증한다: 자동 디스패처나 다른 관리자 실행처럼 이번 실행과 무관한 "별도 실행"이
        // 오늘 이미 저장한 글(findPostsCreatedToday로만 보이고, acceptedThisRun에는 없는
        // 글)과 중복이어도 거절돼야 한다(#386).
        properties.setPostsPerBot(1);
        Member bot = bot(1L, "한입만판사");
        when(botAccountSelector.selectActiveBots()).thenReturn(List.of(bot));
        when(candidateQueryService.findInteractionCandidates(any(), any())).thenReturn(List.of());

        RecentPost savedBySeparateExecution = new RecentPost(
                "연애할 때 연락 빈도 어느 정도", GeneratableVoteCategory.LOVE, "매일 연락", "필요할 때만 연락");
        when(candidateQueryService.findPostsCreatedToday()).thenReturn(List.of(savedBySeparateExecution));

        GeneratedPost draft = new GeneratedPost(
                "커플 연락 빈도 어느 정도가 적당할까", "본문", "매일 여러 번 연락", "필요할 때만 연락", GeneratableVoteCategory.LOVE, null);
        when(contentGenerator.generatePosts(any(), anyInt(), any()))
                .thenReturn(new GenerationResult<>(new GeneratedPostBatch(List.of(draft)), 1, 1));
        when(contentGenerator.checkSemanticDuplicate(eq(draft), eq(List.of(savedBySeparateExecution))))
                .thenReturn(new GenerationResult<>(new SemanticDuplicateVerdict(true, "같은 질문"), 1, 1));

        ContentSeedRunResult result = orchestrator.run();

        ContentSeedBatchOutcome outcome = result.postOutcomes().get(0);
        assertThat(outcome.savedCount()).isZero();
        assertThat(outcome.failures()).isNotEmpty();
        assertThat(outcome.failures()).anyMatch(f -> f.reason().contains("중복"));
        verify(persistenceService, never()).saveBotPost(eq(1L), eq(draft));
    }

    @Test
    void 한_봇의_생성_호출이_실패해도_다른_봇_처리는_계속된다() {
        properties.setPostsPerBot(1); // 재시도는 별도 테스트로 검증하므로 target==saved로 맞춤
        Member failingBot = bot(1L, "한입만판사");
        Member okBot = bot(2L, "연애배심원");
        when(botAccountSelector.selectActiveBots()).thenReturn(List.of(failingBot, okBot));
        when(candidateQueryService.findInteractionCandidates(any(), any())).thenReturn(List.of());

        GeneratedPost okPost = new GeneratedPost("정상 제목", "본문", "A", "B", GeneratableVoteCategory.LOVE, null);
        when(contentGenerator.generatePosts(any(), anyInt(), any()))
                .thenThrow(new RuntimeException("Claude 호출 실패"))
                .thenReturn(new GenerationResult<>(new GeneratedPostBatch(List.of(okPost)), 1, 1));
        when(persistenceService.saveBotPost(eq(2L), eq(okPost))).thenReturn(300L);

        ContentSeedRunResult result = orchestrator.run();

        ContentSeedBatchOutcome failingOutcome = result.postOutcomes().get(0);
        assertThat(failingOutcome.savedCount()).isZero();
        assertThat(failingOutcome.failures()).hasSize(1);

        ContentSeedBatchOutcome okOutcome = result.postOutcomes().get(1);
        assertThat(okOutcome.savedCount()).isEqualTo(1);
        assertThat(okOutcome.failures()).isEmpty();
    }

    @Test
    void 상호작용_후보가_없으면_생성_호출_없이_0건으로_처리한다() {
        Member bot = bot(1L, "한입만판사");
        when(botAccountSelector.selectActiveBots()).thenReturn(List.of(bot));
        when(contentGenerator.generatePosts(any(), anyInt(), any()))
                .thenReturn(new GenerationResult<>(new GeneratedPostBatch(List.of()), 1, 1));
        when(candidateQueryService.findInteractionCandidates(eq(1L), any())).thenReturn(List.of());

        ContentSeedRunResult result = orchestrator.run();

        verify(contentGenerator, never()).generateInteractions(any(), anyInt(), any());
        ContentSeedBatchOutcome outcome = result.interactionOutcomes().get(0);
        assertThat(outcome.savedCount()).isZero();
        assertThat(outcome.targetCount()).isEqualTo(2);
        assertThat(outcome.failures()).isEmpty();
    }

    @Test
    void 후보에_없거나_중복된_대상_상호작용은_거부한다() {
        Member bot = bot(1L, "한입만판사");
        when(botAccountSelector.selectActiveBots()).thenReturn(List.of(bot));
        when(contentGenerator.generatePosts(any(), anyInt(), any()))
                .thenReturn(new GenerationResult<>(new GeneratedPostBatch(List.of()), 1, 1));

        CandidatePost candidate = new CandidatePost(10L, "제목", "본문", "A", "B", List.of());
        when(candidateQueryService.findInteractionCandidates(eq(1L), any())).thenReturn(List.of(candidate));

        GeneratedInteraction validInteraction =
                new GeneratedInteraction(10L, GeneratedInteraction.SelectedOption.A, "정상 댓글");
        GeneratedInteraction duplicateInteraction =
                new GeneratedInteraction(10L, GeneratedInteraction.SelectedOption.B, "중복 댓글");
        GeneratedInteraction unknownTargetInteraction =
                new GeneratedInteraction(999L, GeneratedInteraction.SelectedOption.A, "알 수 없는 대상");
        when(contentGenerator.generateInteractions(any(), anyInt(), any()))
                .thenReturn(new GenerationResult<>(new GeneratedInteractionBatch(
                        List.of(validInteraction, duplicateInteraction, unknownTargetInteraction)), 1, 1));
        when(persistenceService.saveBotInteraction(eq(1L), eq(validInteraction))).thenReturn(500L);

        ContentSeedRunResult result = orchestrator.run();

        ContentSeedBatchOutcome outcome = result.interactionOutcomes().get(0);
        assertThat(outcome.savedCount()).isEqualTo(1);
        assertThat(outcome.failures()).hasSize(2);
        verify(persistenceService, never()).saveBotInteraction(eq(1L), eq(duplicateInteraction));
        verify(persistenceService, never()).saveBotInteraction(eq(1L), eq(unknownTargetInteraction));
    }

    @Test
    void 목표에_못_미치면_부족분만_최대_1회_재요청한다() {
        properties.setPostsPerBot(3);
        Member bot = bot(1L, "한입만판사");
        when(botAccountSelector.selectActiveBots()).thenReturn(List.of(bot));
        when(candidateQueryService.findInteractionCandidates(any(), any())).thenReturn(List.of());

        GeneratedPost onlyPost = new GeneratedPost("제목", "본문", "A", "B", GeneratableVoteCategory.FOOD, null);
        when(contentGenerator.generatePosts(any(), anyInt(), any()))
                .thenReturn(new GenerationResult<>(new GeneratedPostBatch(List.of(onlyPost)), 1, 1))
                .thenReturn(new GenerationResult<>(new GeneratedPostBatch(List.of()), 1, 1));
        when(persistenceService.saveBotPost(eq(1L), eq(onlyPost))).thenReturn(100L);

        ContentSeedRunResult result = orchestrator.run();

        ArgumentCaptor<Integer> countCaptor = ArgumentCaptor.forClass(Integer.class);
        verify(contentGenerator, times(2)).generatePosts(any(), countCaptor.capture(), any());
        assertThat(countCaptor.getAllValues()).containsExactly(3, 2); // 1차 목표 3, 재시도는 부족분 2만
        assertThat(result.postOutcomes().get(0).savedCount()).isEqualTo(1); // 재시도도 못 채웠지만 더는 재요청하지 않음
    }

    @Test
    void 사용량_토큰과_예상_비용을_집계한다() {
        properties.setPostsPerBot(1);
        properties.setInteractionsPerBot(1);
        Member bot = bot(1L, "한입만판사");
        when(botAccountSelector.selectActiveBots()).thenReturn(List.of(bot));

        GeneratedPost post = new GeneratedPost("제목", "본문", "A", "B", GeneratableVoteCategory.FOOD, null);
        when(contentGenerator.generatePosts(any(), anyInt(), any()))
                .thenReturn(new GenerationResult<>(new GeneratedPostBatch(List.of(post)), 1000, 500));
        when(persistenceService.saveBotPost(eq(1L), eq(post))).thenReturn(100L);

        CandidatePost candidate = new CandidatePost(10L, "제목", "본문", "A", "B", List.of());
        when(candidateQueryService.findInteractionCandidates(eq(1L), any())).thenReturn(List.of(candidate));
        GeneratedInteraction interaction =
                new GeneratedInteraction(10L, GeneratedInteraction.SelectedOption.A, "댓글");
        when(contentGenerator.generateInteractions(any(), anyInt(), any()))
                .thenReturn(new GenerationResult<>(new GeneratedInteractionBatch(List.of(interaction)), 200, 100));
        when(persistenceService.saveBotInteraction(eq(1L), eq(interaction))).thenReturn(500L);

        ContentSeedUsageSummary usage = orchestrator.run().usage();

        assertThat(usage.apiCallCount()).isEqualTo(2);
        assertThat(usage.inputTokens()).isEqualTo(1200);
        assertThat(usage.outputTokens()).isEqualTo(600);
        // 기본 단가: 입력 $2/M, 출력 $10/M -> (1200*2 + 600*10) / 1,000,000 = 0.0084
        assertThat(usage.estimatedCostUsd()).isEqualByComparingTo(new BigDecimal("0.0084"));
    }

    @Test
    void 댓글_전용_실행은_게시글_생성을_호출하지_않는다() {
        Member bot = bot(1L, "한입만판사");
        when(botAccountSelector.selectActiveBots()).thenReturn(List.of(bot));
        when(candidateQueryService.findInteractionCandidates(eq(1L), any(), eq(false))).thenReturn(List.of());

        ContentSeedRunResult result = orchestrator.runCommentsOnly();

        verify(contentGenerator, never()).generatePosts(any(), anyInt(), any());
        assertThat(result.postOutcomes()).isEmpty();
        assertThat(result.targetPostCount()).isZero();
        assertThat(result.savedPostCount()).isZero();
        assertThat(result.savedPostIds()).isEmpty();
    }

    @Test
    void 댓글_전용_실행도_기존_대상_선정_정책으로_투표와_댓글을_저장한다() {
        properties.setInteractionsPerBot(1);
        Member bot = bot(1L, "한입만판사");
        when(botAccountSelector.selectActiveBots()).thenReturn(List.of(bot));

        CandidatePost candidate = new CandidatePost(10L, "제목", "본문", "A", "B", List.of());
        when(candidateQueryService.findInteractionCandidates(eq(1L), any(), eq(false))).thenReturn(List.of(candidate));
        GeneratedInteraction interaction =
                new GeneratedInteraction(10L, GeneratedInteraction.SelectedOption.A, "댓글");
        when(contentGenerator.generateInteractions(any(), anyInt(), any()))
                .thenReturn(new GenerationResult<>(new GeneratedInteractionBatch(List.of(interaction)), 10, 5));
        when(persistenceService.saveBotInteraction(eq(1L), eq(interaction))).thenReturn(500L);

        ContentSeedRunResult result = orchestrator.runCommentsOnly();

        verify(candidateQueryService).findInteractionCandidates(eq(1L), any(), eq(false));
        verify(persistenceService).saveBotInteraction(eq(1L), eq(interaction));
        ContentSeedBatchOutcome outcome = result.interactionOutcomes().get(0);
        assertThat(outcome.savedCount()).isEqualTo(1);
        assertThat(outcome.targetCount()).isEqualTo(1);
    }

    @Test
    void 댓글_전용_실행은_targetVoteLookbackDays_제한_없이_전체_게시글을_후보로_조회한다() {
        // 이슈 #328: 관리자 댓글 전용 수동 실행은 최근 7일 제한을 적용하는 2-인자
        // 메서드가 아니라, 제한을 끄는 3-인자(applyRecencyLimit=false) 메서드를 호출해야 한다.
        Member bot = bot(1L, "한입만판사");
        when(botAccountSelector.selectActiveBots()).thenReturn(List.of(bot));
        when(candidateQueryService.findInteractionCandidates(eq(1L), any(), eq(false))).thenReturn(List.of());

        orchestrator.runCommentsOnly();

        verify(candidateQueryService, never()).findInteractionCandidates(any(), any());
        verify(candidateQueryService).findInteractionCandidates(eq(1L), any(), eq(false));
    }

    @Test
    void 전체_생성_실행은_여전히_최근_7일_제한_정책으로_후보를_조회한다() {
        // 이슈 #328: 주간 자동 콘텐츠 생성(run())은 기존 2-인자(제한 적용) 메서드를
        // 그대로 호출해야 한다 - 제한을 끄는 3-인자 메서드를 호출하면 안 된다.
        Member bot = bot(1L, "한입만판사");
        when(botAccountSelector.selectActiveBots()).thenReturn(List.of(bot));
        when(contentGenerator.generatePosts(any(), anyInt(), any()))
                .thenReturn(new GenerationResult<>(new GeneratedPostBatch(List.of()), 1, 1));
        when(candidateQueryService.findInteractionCandidates(eq(1L), any())).thenReturn(List.of());

        orchestrator.run();

        verify(candidateQueryService).findInteractionCandidates(eq(1L), any());
        verify(candidateQueryService, never()).findInteractionCandidates(any(), any(), anyBoolean());
    }

    @Test
    void 닉네임이_바뀌어도_관심사_매핑은_봇_식별자_기준으로_유지된다() {
        // REQ-001/AC-004: 관심사·말투 힌트는 닉네임이 아니라 안정적인 social_id로
        // 조회되어야 한다. 과거 매핑 키였던 닉네임("한입만판사")이 아닌 다른
        // 닉네임을 쓰더라도 social_id가 같으면 동일한 관심사 힌트를 받아야 한다.
        properties.setPostsPerBot(1);
        Member bot = Member.builder()
                .id(1L)
                .socialId("content-seed-bot-001")
                .nickname("새로운닉네임")
                .isBot(true)
                .role(Role.USER)
                .profile(MemberProfile.builder().gender(Gender.FEMALE).age(Age.TWENTY).mbti("ENFP").build())
                .build();
        when(botAccountSelector.selectActiveBots()).thenReturn(List.of(bot));
        when(candidateQueryService.findInteractionCandidates(any(), any())).thenReturn(List.of());
        when(contentGenerator.generatePosts(any(), anyInt(), any()))
                .thenReturn(new GenerationResult<>(new GeneratedPostBatch(List.of()), 1, 1));

        orchestrator.run();

        ArgumentCaptor<BotPersonaContext> personaCaptor = ArgumentCaptor.forClass(BotPersonaContext.class);
        verify(contentGenerator, org.mockito.Mockito.atLeastOnce())
                .generatePosts(personaCaptor.capture(), anyInt(), any());
        BotPersonaContext capturedPersona = personaCaptor.getValue();
        assertThat(capturedPersona.nickname()).isEqualTo("새로운닉네임");
        assertThat(capturedPersona.interestHint())
                .isEqualTo(BotPersonaCatalog.traitsFor("content-seed-bot-001").interestHint());
        assertThat(capturedPersona.interestHint()).isNotBlank();
    }

    // M3/REQ-006/AC-013: "같은 봇 게시글 연속" 패턴이 생기지 않도록, 여러 봇의
    // 게시글 생성 항목이 저장되는 순서가 봇 간에 교차되어야 한다 - 동일 봇의 저장
    // 호출이 연속 2개를 넘지 않아야 한다.
    @Test
    void 여러_봇_게시글_생성에서_동일_봇_저장이_연속_2개를_넘지_않는다() {
        properties.setPostsPerBot(2);
        Member bot1 = bot(1L, "닉네임1");
        Member bot2 = bot(2L, "닉네임2");
        Member bot3 = bot(3L, "닉네임3");
        when(botAccountSelector.selectActiveBots()).thenReturn(List.of(bot1, bot2, bot3));
        when(candidateQueryService.findRecentActivePosts()).thenReturn(List.of());
        when(candidateQueryService.findInteractionCandidates(any(), any())).thenReturn(List.of());

        // 세 봇이 서로 다른 제목의 글을 만든다 - 교차 저장 순서(인터리빙)만 검증하는 테스트이므로,
        // 봇마다 겹치지 않는 제목을 줘서 #386의 "이번 실행 내 중복" 재검사에 걸리지 않게 한다.
        when(contentGenerator.generatePosts(any(), eq(2), any()))
                .thenReturn(new GenerationResult<>(new GeneratedPostBatch(List.of(
                        new GeneratedPost("제목A1", "본문", "A", "B", GeneratableVoteCategory.FOOD, null),
                        new GeneratedPost("제목B1", "본문", "A", "B", GeneratableVoteCategory.FOOD, null))), 1, 1))
                .thenReturn(new GenerationResult<>(new GeneratedPostBatch(List.of(
                        new GeneratedPost("제목A2", "본문", "A", "B", GeneratableVoteCategory.FOOD, null),
                        new GeneratedPost("제목B2", "본문", "A", "B", GeneratableVoteCategory.FOOD, null))), 1, 1))
                .thenReturn(new GenerationResult<>(new GeneratedPostBatch(List.of(
                        new GeneratedPost("제목A3", "본문", "A", "B", GeneratableVoteCategory.FOOD, null),
                        new GeneratedPost("제목B3", "본문", "A", "B", GeneratableVoteCategory.FOOD, null))), 1, 1));
        when(persistenceService.saveBotPost(any(), any())).thenReturn(1L, 2L, 3L, 4L, 5L, 6L);

        orchestrator.run();

        ArgumentCaptor<Long> botIdCaptor = ArgumentCaptor.forClass(Long.class);
        verify(persistenceService, times(6)).saveBotPost(botIdCaptor.capture(), any());
        assertMaxConsecutiveRun(botIdCaptor.getAllValues(), 2);
    }

    // M3/REQ-006/AC-013/AC-016: run()의 상호작용 단계에서도 동일하게 동일 봇 저장이
    // 연속 2개를 넘지 않아야 한다(봇과 후보 게시글 조합을 교차 배정).
    @Test
    void 여러_봇_상호작용_생성에서도_동일_봇_저장이_연속_2개를_넘지_않는다() {
        properties.setPostsPerBot(0);
        properties.setInteractionsPerBot(2);
        Member bot1 = bot(1L, "닉네임1");
        Member bot2 = bot(2L, "닉네임2");
        Member bot3 = bot(3L, "닉네임3");
        when(botAccountSelector.selectActiveBots()).thenReturn(List.of(bot1, bot2, bot3));
        when(candidateQueryService.findRecentActivePosts()).thenReturn(List.of());
        when(contentGenerator.generatePosts(any(), anyInt(), any()))
                .thenReturn(new GenerationResult<>(new GeneratedPostBatch(List.of()), 1, 1));

        CandidatePost candidateA = new CandidatePost(10L, "제목A", "본문", "A", "B", List.of());
        CandidatePost candidateB = new CandidatePost(11L, "제목B", "본문", "A", "B", List.of());
        when(candidateQueryService.findInteractionCandidates(any(), any()))
                .thenReturn(List.of(candidateA, candidateB));

        GeneratedInteraction interactionA =
                new GeneratedInteraction(10L, GeneratedInteraction.SelectedOption.A, "댓글A");
        GeneratedInteraction interactionB =
                new GeneratedInteraction(11L, GeneratedInteraction.SelectedOption.B, "댓글B");
        when(contentGenerator.generateInteractions(any(), eq(2), any()))
                .thenReturn(new GenerationResult<>(new GeneratedInteractionBatch(List.of(interactionA, interactionB)), 1, 1));

        orchestrator.run();

        ArgumentCaptor<Long> botIdCaptor = ArgumentCaptor.forClass(Long.class);
        verify(persistenceService, times(6)).saveBotInteraction(botIdCaptor.capture(), any());
        assertMaxConsecutiveRun(botIdCaptor.getAllValues(), 2);
    }

    // M3/REQ-006/AC-016: runCommentsOnly()에도 run()과 동일한 분산 규칙이 적용되어야
    // 한다(게시글 생성 없이 상호작용만).
    @Test
    void 댓글_전용_실행에서도_동일_봇_저장이_연속_2개를_넘지_않는다() {
        properties.setInteractionsPerBot(2);
        Member bot1 = bot(1L, "닉네임1");
        Member bot2 = bot(2L, "닉네임2");
        Member bot3 = bot(3L, "닉네임3");
        when(botAccountSelector.selectActiveBots()).thenReturn(List.of(bot1, bot2, bot3));

        CandidatePost candidateA = new CandidatePost(10L, "제목A", "본문", "A", "B", List.of());
        CandidatePost candidateB = new CandidatePost(11L, "제목B", "본문", "A", "B", List.of());
        when(candidateQueryService.findInteractionCandidates(any(), any(), eq(false)))
                .thenReturn(List.of(candidateA, candidateB));

        GeneratedInteraction interactionA =
                new GeneratedInteraction(10L, GeneratedInteraction.SelectedOption.A, "댓글A");
        GeneratedInteraction interactionB =
                new GeneratedInteraction(11L, GeneratedInteraction.SelectedOption.B, "댓글B");
        when(contentGenerator.generateInteractions(any(), eq(2), any()))
                .thenReturn(new GenerationResult<>(new GeneratedInteractionBatch(List.of(interactionA, interactionB)), 1, 1));

        orchestrator.runCommentsOnly();

        verify(contentGenerator, never()).generatePosts(any(), anyInt(), any());
        ArgumentCaptor<Long> botIdCaptor = ArgumentCaptor.forClass(Long.class);
        verify(persistenceService, times(6)).saveBotInteraction(botIdCaptor.capture(), any());
        assertMaxConsecutiveRun(botIdCaptor.getAllValues(), 2);
    }

    // 코드리뷰 지적: 봇별 유효 항목 수가 크게 다르면(예: 4건 vs 1건) 기존
    // interleaveRoundRobin(라운드마다 모든 그룹의 round번째 인덱스를 순서대로 추가)이
    // 짧은 그룹이 먼저 바닥나는 즉시 남은 긴 그룹의 나머지 전부를 꼬리에 몰아
    // 연속 2개를 넘기는 사례(REQ-006/AC-013 위반)를 재현한다. [4,1]은 수학적으로
    // 달성 가능한(feasible) 분포다 - maxCount=4, total=5, rest=1이고
    // 4 <= 2*(5-4+1)=4 를 만족하므로, 올바른 알고리즘이면 연속 2개를 넘지 않는
    // 배치(예: A,A,B,A,A)를 만들 수 있어야 한다.
    @Test
    void 봇별_유효_항목_수가_크게_달라도_feasible한_경우_동일_봇_저장이_연속_2개를_넘지_않는다() {
        properties.setPostsPerBot(1); // target을 실제 달성량보다 낮게 둬 부족분 재시도가 끼어들지 않게 함
        Member bot1 = bot(1L, "닉네임1");
        Member bot2 = bot(2L, "닉네임2");
        when(botAccountSelector.selectActiveBots()).thenReturn(List.of(bot1, bot2));
        when(candidateQueryService.findRecentActivePosts()).thenReturn(List.of());
        when(candidateQueryService.findInteractionCandidates(any(), any())).thenReturn(List.of());

        GeneratedPost a0 = new GeneratedPost("제목A0", "본문", "A", "B", GeneratableVoteCategory.FOOD, null);
        GeneratedPost a1 = new GeneratedPost("제목A1", "본문", "A", "B", GeneratableVoteCategory.FOOD, null);
        GeneratedPost a2 = new GeneratedPost("제목A2", "본문", "A", "B", GeneratableVoteCategory.FOOD, null);
        GeneratedPost a3 = new GeneratedPost("제목A3", "본문", "A", "B", GeneratableVoteCategory.FOOD, null);
        GeneratedPost b0 = new GeneratedPost("제목B0", "본문", "A", "B", GeneratableVoteCategory.FOOD, null);
        when(contentGenerator.generatePosts(any(), anyInt(), any()))
                .thenReturn(new GenerationResult<>(new GeneratedPostBatch(List.of(a0, a1, a2, a3)), 1, 1))
                .thenReturn(new GenerationResult<>(new GeneratedPostBatch(List.of(b0)), 1, 1));
        when(persistenceService.saveBotPost(any(), any())).thenReturn(1L, 2L, 3L, 4L, 5L);

        orchestrator.run();

        ArgumentCaptor<Long> botIdCaptor = ArgumentCaptor.forClass(Long.class);
        verify(persistenceService, times(5)).saveBotPost(botIdCaptor.capture(), any());
        assertMaxConsecutiveRun(botIdCaptor.getAllValues(), 2);
    }

    // [5,1](maxCount=5, total=6, rest=1)은 5 <= 2*(6-5+1)=4가 거짓이므로 연속 2개
    // 이하로는 어떤 알고리즘도 배치할 수 없는 수학적으로 불가능한(infeasible) 분포다.
    // 이 경우 달성 가능한 최선은 "최소 가능한 최대 연속 길이" 공식
    // ceil(maxCount / (total - maxCount + 1)) = ceil(5/2) = 3 이다 - 즉 올바른
    // 탐욕 알고리즘이라면 연속 3개(그 이상은 아님)까지만 허용해야 한다. 기존
    // interleaveRoundRobin은 이 사례에서 연속 4개(A,A,A,A)를 만들어 그 최적값보다도
    // 나쁘다 - 이 테스트는 "feasible 영역이 아니라도 가능한 한 최선으로 분산"하는지
    // 검증한다.
    @Test
    void 봇별_유효_항목_수_편차가_극단적인_infeasible_분포에서도_수학적_최선의_분산을_달성한다() {
        properties.setPostsPerBot(1);
        Member bot1 = bot(1L, "닉네임1");
        Member bot2 = bot(2L, "닉네임2");
        when(botAccountSelector.selectActiveBots()).thenReturn(List.of(bot1, bot2));
        when(candidateQueryService.findRecentActivePosts()).thenReturn(List.of());
        when(candidateQueryService.findInteractionCandidates(any(), any())).thenReturn(List.of());

        GeneratedPost a0 = new GeneratedPost("제목A0", "본문", "A", "B", GeneratableVoteCategory.FOOD, null);
        GeneratedPost a1 = new GeneratedPost("제목A1", "본문", "A", "B", GeneratableVoteCategory.FOOD, null);
        GeneratedPost a2 = new GeneratedPost("제목A2", "본문", "A", "B", GeneratableVoteCategory.FOOD, null);
        GeneratedPost a3 = new GeneratedPost("제목A3", "본문", "A", "B", GeneratableVoteCategory.FOOD, null);
        GeneratedPost a4 = new GeneratedPost("제목A4", "본문", "A", "B", GeneratableVoteCategory.FOOD, null);
        GeneratedPost b0 = new GeneratedPost("제목B0", "본문", "A", "B", GeneratableVoteCategory.FOOD, null);
        when(contentGenerator.generatePosts(any(), anyInt(), any()))
                .thenReturn(new GenerationResult<>(new GeneratedPostBatch(List.of(a0, a1, a2, a3, a4)), 1, 1))
                .thenReturn(new GenerationResult<>(new GeneratedPostBatch(List.of(b0)), 1, 1));
        when(persistenceService.saveBotPost(any(), any())).thenReturn(1L, 2L, 3L, 4L, 5L, 6L);

        orchestrator.run();

        ArgumentCaptor<Long> botIdCaptor = ArgumentCaptor.forClass(Long.class);
        verify(persistenceService, times(6)).saveBotPost(botIdCaptor.capture(), any());
        // feasible 상한(2)이 아니라 infeasible 분포의 수학적 최적값(3)으로 검증한다.
        assertMaxConsecutiveRun(botIdCaptor.getAllValues(), 3);
    }

    private void assertMaxConsecutiveRun(List<Long> saveOrder, int maxAllowed) {
        int run = 1;
        for (int i = 1; i < saveOrder.size(); i++) {
            if (saveOrder.get(i).equals(saveOrder.get(i - 1))) {
                run++;
            } else {
                run = 1;
            }
            assertThat(run)
                    .as("저장 순서 %s 중 인덱스 %d에서 동일 봇(%d) 연속 횟수", saveOrder, i, saveOrder.get(i))
                    .isLessThanOrEqualTo(maxAllowed);
        }
    }

    @Test
    void 실패_사유별_개수를_집계한다() {
        ContentSeedBatchOutcome postOutcome = new ContentSeedBatchOutcome(1L, 2, 1, List.of(
                new ContentSeedItemFailure("제목1", "제목 길이 위반(1~25자)")));
        ContentSeedBatchOutcome interactionOutcome = new ContentSeedBatchOutcome(1L, 2, 1, List.of(
                new ContentSeedItemFailure("10", "제목 길이 위반(1~25자)"),
                new ContentSeedItemFailure("11", "선택 옵션 누락")));
        ContentSeedRunResult result = new ContentSeedRunResult(
                List.of(postOutcome), List.of(interactionOutcome), ContentSeedUsageSummary.empty(), List.of());

        Map<String, Long> counts = result.rejectionReasonCounts();

        assertThat(counts).containsEntry("제목 길이 위반(1~25자)", 2L);
        assertThat(counts).containsEntry("선택 옵션 누락", 1L);
    }

    @Test
    void no_keywords_keeps_existing_flow() {
        properties.setPostsPerBot(1);
        Member bot = bot(1L, "한입만판사");
        when(botAccountSelector.selectActiveBots()).thenReturn(List.of(bot));
        when(candidateQueryService.findInteractionCandidates(any(), any())).thenReturn(List.of());
        when(contentGenerator.generatePosts(any(), anyInt(), any()))
                .thenReturn(postBatch(post("정상 제목", null)));
        when(persistenceService.saveBotPost(eq(1L), any())).thenReturn(100L);

        orchestrator.run();

        verify(contentGenerator, never()).generatePosts(any(), anyInt(), any(), any());
        verify(keywordSelector, never()).markUsed(any());
    }

    @Test
    void runCommentsOnly_does_not_call_keyword_selector() {
        when(botAccountSelector.selectActiveBots()).thenReturn(List.of(bot(1L, "한입만판사")));
        when(candidateQueryService.findInteractionCandidates(any(), any(), anyBoolean())).thenReturn(List.of());

        orchestrator.runCommentsOnly();

        verify(keywordSelector, never()).selectForPrompt();
    }

    @Test
    void only_first_bot_first_attempt_gets_keywords() {
        Member bot1 = bot(1L, "한입만판사");
        Member bot2 = bot(2L, "연애배심원");
        List<KeywordCandidate> keywords = List.of(keyword(7L, "커플밸런스게임"));
        givenBotsAndKeywords(List.of(bot1, bot2), keywords);
        when(contentGenerator.generatePosts(any(), anyInt(), any(), any()))
                .thenReturn(postBatch(post("커플 질문", "커플밸런스게임")));
        when(contentGenerator.generatePosts(any(), anyInt(), any()))
                .thenReturn(postBatch(post("다른 질문", null)));
        when(persistenceService.saveBotPost(any(), any())).thenReturn(100L);

        orchestrator.run();

        // postsPerBot=2라 봇1은 1개 부족 -> 재시도는 3인자. 봇2는 1차·재시도 모두 3인자.
        verify(contentGenerator, times(1)).generatePosts(any(), anyInt(), any(), eq(keywords));
        verify(contentGenerator, times(1)).generatePosts(any(), anyInt(), any(), any());
        verify(contentGenerator, times(3)).generatePosts(any(), anyInt(), any());
    }

    @Test
    void hands_off_to_next_bot_on_batch_failure() {
        properties.setPostsPerBot(1);
        Member bot1 = bot(1L, "한입만판사");
        Member bot2 = bot(2L, "연애배심원");
        List<KeywordCandidate> keywords = List.of(keyword(7L, "커플밸런스게임"));
        givenBotsAndKeywords(List.of(bot1, bot2), keywords);
        when(contentGenerator.generatePosts(any(), anyInt(), any(), any()))
                .thenThrow(new RuntimeException("Claude 호출 실패"))
                .thenReturn(postBatch(post("커플 질문", "커플밸런스게임")));
        when(persistenceService.saveBotPost(any(), any())).thenReturn(100L);

        ContentSeedRunResult result = orchestrator.run();

        verify(contentGenerator, times(2)).generatePosts(any(), anyInt(), any(), eq(keywords));
        verify(contentGenerator, never()).generatePosts(any(), anyInt(), any());
        verify(keywordSelector, times(1)).markUsed(7L);
        assertThat(result.postOutcomes().get(1).savedCount()).isEqualTo(1);
    }

    @Test
    void no_hand_off_when_model_skips_keyword() {
        properties.setPostsPerBot(2);
        Member bot1 = bot(1L, "한입만판사");
        Member bot2 = bot(2L, "연애배심원");
        List<KeywordCandidate> keywords = List.of(keyword(7L, "커플밸런스게임"));
        givenBotsAndKeywords(List.of(bot1, bot2), keywords);
        when(contentGenerator.generatePosts(any(), anyInt(), any(), any()))
                .thenReturn(postBatch(post("평범한 질문", null), post("다른 질문", "없는키워드")));
        when(contentGenerator.generatePosts(any(), anyInt(), any()))
                .thenReturn(postBatch(post("봇2 질문1", "커플밸런스게임"), post("봇2 질문2", null)));
        when(persistenceService.saveBotPost(any(), any())).thenReturn(100L, 101L, 102L, 103L);

        orchestrator.run();

        // 모델이 키워드를 쓰지 않았으면 묶음은 소비된다 - 봇2는 키워드 없이(3인자)만 호출된다.
        verify(contentGenerator, times(1)).generatePosts(any(), anyInt(), any(), any());
        verify(contentGenerator, never()).generatePosts(personaOf("연애배심원"), anyInt(), any(), any());
        verify(contentGenerator, times(1)).generatePosts(personaOf("연애배심원"), anyInt(), any());
        verify(keywordSelector, never()).markUsed(any());
    }

    @Test
    void hands_off_when_matching_post_fails_quality_gate() {
        properties.setPostsPerBot(1);
        Member bot1 = bot(1L, "한입만판사");
        Member bot2 = bot(2L, "연애배심원");
        List<KeywordCandidate> keywords = List.of(keyword(7L, "커플밸런스게임"));
        givenBotsAndKeywords(List.of(bot1, bot2), keywords);
        when(contentGenerator.generatePosts(any(), anyInt(), any(), any()))
                .thenReturn(postBatch(post("가".repeat(26), "커플밸런스게임")))
                .thenReturn(postBatch(post("커플 질문", "커플밸런스게임")));
        // 봇1은 1차에서 0건 저장 -> 부족분 재시도는 항상 3인자다.
        when(contentGenerator.generatePosts(any(), anyInt(), any()))
                .thenReturn(postBatch(post("봇1 재시도 질문", null)));
        when(persistenceService.saveBotPost(any(), any())).thenReturn(100L, 101L);

        orchestrator.run();

        verify(contentGenerator, times(2)).generatePosts(any(), anyInt(), any(), eq(keywords));
        verify(contentGenerator, times(1)).generatePosts(personaOf("연애배심원"), anyInt(), any(), eq(keywords));
        verify(contentGenerator, never()).generatePosts(personaOf("연애배심원"), anyInt(), any());
        verify(keywordSelector, times(1)).markUsed(7L);
    }

    @Test
    void no_hand_off_on_save_failure() {
        properties.setPostsPerBot(1);
        Member bot1 = bot(1L, "한입만판사");
        Member bot2 = bot(2L, "연애배심원");
        List<KeywordCandidate> keywords = List.of(keyword(7L, "커플밸런스게임"));
        givenBotsAndKeywords(List.of(bot1, bot2), keywords);
        GeneratedPost keywordPost = post("커플 질문", "커플밸런스게임");
        when(contentGenerator.generatePosts(any(), anyInt(), any(), any())).thenReturn(postBatch(keywordPost));
        when(contentGenerator.generatePosts(any(), anyInt(), any())).thenReturn(postBatch(post("다른 질문", null)));
        when(persistenceService.saveBotPost(any(), any())).thenReturn(200L);
        doThrow(new RuntimeException("DB 오류")).when(persistenceService).saveBotPost(eq(1L), eq(keywordPost));

        orchestrator.run();

        verify(contentGenerator, times(1)).generatePosts(any(), anyInt(), any(), any());
        verify(contentGenerator, never()).generatePosts(personaOf("연애배심원"), anyInt(), any(), any());
        verify(keywordSelector, never()).markUsed(any());
    }

    private static BotPersonaContext personaOf(String nickname) {
        return argThat(persona -> persona != null && nickname.equals(persona.nickname()));
    }

    @Test
    void marks_used_with_normalized_match() {
        properties.setPostsPerBot(1);
        Member bot = bot(1L, "한입만판사");
        givenBotsAndKeywords(List.of(bot), List.of(keyword(7L, "커플밸런스게임")));
        GeneratedPost keywordPost = post("커플 질문", "커플 밸런스게임");
        when(contentGenerator.generatePosts(any(), anyInt(), any(), any())).thenReturn(postBatch(keywordPost));
        when(persistenceService.saveBotPost(eq(1L), eq(keywordPost))).thenReturn(100L);

        orchestrator.run();

        InOrder order = inOrder(persistenceService, keywordSelector);
        order.verify(persistenceService).saveBotPost(eq(1L), eq(keywordPost));
        order.verify(keywordSelector, times(1)).markUsed(7L);
    }

    @Test
    void matches_sourceKeyword_against_sanitized_form_with_special_characters() {
        properties.setPostsPerBot(1);
        Member bot = bot(1L, "한입만판사");
        KeywordCandidate candidate = new KeywordCandidate(
                List.of(7L), SearchKeywordSource.NAVER_SEARCH_AD, "LOL[프로]", 1000, null);
        givenBotsAndKeywords(List.of(bot), List.of(candidate));
        // 모델은 프롬프트에 적힌 정제된 형태("LOL 프로")만 보고, 그걸 그대로 sourceKeyword에 echo한다.
        GeneratedPost keywordPost = post("LOL 프로 질문", "LOL 프로");
        when(contentGenerator.generatePosts(any(), anyInt(), any(), any())).thenReturn(postBatch(keywordPost));
        when(persistenceService.saveBotPost(eq(1L), eq(keywordPost))).thenReturn(100L);

        orchestrator.run();

        verify(keywordSelector).markUsed(7L);
    }

    @Test
    void marks_used_for_all_ids_when_keyword_merged_across_sources() {
        properties.setPostsPerBot(1);
        Member bot = bot(1L, "한입만판사");
        KeywordCandidate merged = new KeywordCandidate(
                List.of(7L, 8L), SearchKeywordSource.NAVER_SEARCH_AD, "커플밸런스게임", 1000, null);
        givenBotsAndKeywords(List.of(bot), List.of(merged));
        GeneratedPost keywordPost = post("커플 질문", "커플밸런스게임");
        when(contentGenerator.generatePosts(any(), anyInt(), any(), any())).thenReturn(postBatch(keywordPost));
        when(persistenceService.saveBotPost(eq(1L), eq(keywordPost))).thenReturn(100L);

        orchestrator.run();

        verify(keywordSelector).markUsed(7L);
        verify(keywordSelector).markUsed(8L);
    }

    @Test
    void caps_mark_used_when_model_fills_many() {
        properties.setPostsPerBot(3);
        Member bot = bot(1L, "한입만판사");
        givenBotsAndKeywords(List.of(bot), List.of(keyword(7L, "커플밸런스게임"), keyword(8L, "음식밸런스게임")));
        when(contentGenerator.generatePosts(any(), anyInt(), any(), any())).thenReturn(postBatch(
                post("커플 질문1", "커플밸런스게임"),
                post("커플 질문2", "음식밸런스게임"),
                post("커플 질문3", "커플밸런스게임")));
        when(persistenceService.saveBotPost(any(), any())).thenReturn(100L, 101L, 102L);

        ContentSeedRunResult result = orchestrator.run();

        assertThat(result.postOutcomes().get(0).savedCount()).isEqualTo(3);
        verify(keywordSelector, times(1)).markUsed(7L);
        verify(keywordSelector, times(1)).markUsed(any());
    }

    @Test
    void no_mark_when_save_fails() {
        properties.setPostsPerBot(1);
        Member bot = bot(1L, "한입만판사");
        givenBotsAndKeywords(List.of(bot), List.of(keyword(7L, "커플밸런스게임")));
        GeneratedPost keywordPost = post("커플 질문", "커플밸런스게임");
        when(contentGenerator.generatePosts(any(), anyInt(), any(), any())).thenReturn(postBatch(keywordPost));
        when(contentGenerator.generatePosts(any(), anyInt(), any())).thenReturn(postBatch());
        doThrow(new RuntimeException("DB 오류")).when(persistenceService).saveBotPost(eq(1L), eq(keywordPost));

        orchestrator.run();

        verify(keywordSelector, never()).markUsed(any());
    }

    @Test
    void mark_used_failure_does_not_affect_result() {
        properties.setPostsPerBot(1);
        Member bot = bot(1L, "한입만판사");
        givenBotsAndKeywords(List.of(bot), List.of(keyword(7L, "커플밸런스게임")));
        GeneratedPost keywordPost = post("커플 질문", "커플밸런스게임");
        when(contentGenerator.generatePosts(any(), anyInt(), any(), any())).thenReturn(postBatch(keywordPost));
        when(persistenceService.saveBotPost(eq(1L), eq(keywordPost))).thenReturn(100L);
        doThrow(new RuntimeException("기록 실패")).when(keywordSelector).markUsed(7L);

        ContentSeedRunResult result = orchestrator.run();

        ContentSeedBatchOutcome outcome = result.postOutcomes().get(0);
        assertThat(outcome.savedCount()).isEqualTo(1);
        assertThat(outcome.failures()).isEmpty();
        assertThat(result.savedPostIds()).containsExactly(100L);
    }

    @Test
    void splits_keywords_round_robin_across_bots_up_to_cap() {
        properties.setPostsPerBot(1);
        keywordProperties.getPrompt().setMaxPostsPerRun(2);
        Member bot1 = bot(1L, "한입만판사");
        Member bot2 = bot(2L, "연애배심원");
        Member bot3 = bot(3L, "음식심판");
        KeywordCandidate k1 = keyword(7L, "커플밸런스게임");
        KeywordCandidate k2 = keyword(8L, "음식밸런스게임");
        KeywordCandidate k3 = keyword(9L, "친구밸런스게임");
        givenBotsAndKeywords(List.of(bot1, bot2, bot3), List.of(k1, k2, k3));
        when(contentGenerator.generatePosts(any(), anyInt(), any(), eq(List.of(k1, k3))))
                .thenReturn(postBatch(post("질문1", "친구밸런스게임")));
        when(contentGenerator.generatePosts(any(), anyInt(), any(), eq(List.of(k2))))
                .thenReturn(postBatch(post("질문2", "음식밸런스게임")));
        when(contentGenerator.generatePosts(any(), anyInt(), any())).thenReturn(postBatch(post("질문3", null)));
        when(persistenceService.saveBotPost(any(), any())).thenReturn(100L, 101L, 102L);

        orchestrator.run();

        verify(contentGenerator, times(2)).generatePosts(any(), anyInt(), any(), any());
        verify(contentGenerator, times(1)).generatePosts(any(), anyInt(), any());
        verify(keywordSelector).markUsed(9L);
        verify(keywordSelector).markUsed(8L);
        verify(keywordSelector, times(2)).markUsed(any());
    }

    private void givenBotsAndKeywords(List<Member> bots, List<KeywordCandidate> keywords) {
        when(botAccountSelector.selectActiveBots()).thenReturn(bots);
        when(candidateQueryService.findInteractionCandidates(any(), any())).thenReturn(List.of());
        when(keywordSelector.selectForPrompt()).thenReturn(keywords);
    }

    private static KeywordCandidate keyword(long id, String text) {
        return new KeywordCandidate(List.of(id), SearchKeywordSource.NAVER_SEARCH_AD, text, 1000, null);
    }

    private static GeneratedPost post(String title, String sourceKeyword) {
        return new GeneratedPost(title, "본문", "A", "B", GeneratableVoteCategory.FOOD, sourceKeyword);
    }

    private static GenerationResult<GeneratedPostBatch> postBatch(GeneratedPost... posts) {
        return new GenerationResult<>(new GeneratedPostBatch(List.of(posts)), 1, 1);
    }

    private Member bot(long id, String nickname) {
        MemberProfile profile = MemberProfile.builder()
                .gender(Gender.FEMALE)
                .age(Age.TWENTY)
                .mbti("ENFP")
                .build();
        return Member.builder()
                .id(id)
                .nickname(nickname)
                .isBot(true)
                .role(Role.USER)
                .profile(profile)
                .build();
    }
}
