package com.valanse.valanse.service.ContentSeedService;

import com.valanse.valanse.common.config.ContentSeedProperties;
import com.valanse.valanse.domain.ContentSeedExecution;
import com.valanse.valanse.domain.Member;
import com.valanse.valanse.domain.MemberProfile;
import com.valanse.valanse.domain.enums.Age;
import com.valanse.valanse.domain.enums.ContentSeedExecutionStatus;
import com.valanse.valanse.domain.enums.ContentSeedExecutionType;
import com.valanse.valanse.domain.enums.Gender;
import com.valanse.valanse.domain.enums.Role;
import com.valanse.valanse.domain.enums.SearchKeywordSource;
import com.valanse.valanse.repository.MemberRepository;
import com.valanse.valanse.service.SearchKeywordService.KeywordCandidate;
import com.valanse.valanse.service.SearchKeywordService.SearchKeywordSelector;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 자동 단건 생성 경로 테스트입니다(SPEC-CONTENT-361 M4 / D8·D10).
 *
 * <p>AC-011(트렌드 키워드를 실행 시점에 고르고, 적합한 키워드가 없으면 일반 주제로 폴백) ·
 * AC-012(실행 행의 논쟁적 플래그가 프롬프트 분기로 그대로 전달) ·
 * AC-014(댓글 대상은 기존 적격 로직을 그대로 재사용하고, 1건이 투표 1 + 댓글 1 쌍을 저장)를 검증합니다.
 *
 * <p>품질 게이트는 목으로 대체하지 않고 실제 {@link ContentQualityGate} 를 조립합니다 - 거절 판정이
 * 그 쪽의 기계적 검사에 있으므로 목으로 바꾸면 목 자신을 검증하는 테스트가 됩니다.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ContentSeedSingleItemGeneratorTest {

    private static final Long BOT_ID = 7L;
    private static final Long EXECUTION_ID = 42L;
    private static final String CLAIM_TOKEN = "claim-token";
    private static final LocalDate WEEK_START = LocalDate.of(2026, 11, 30);

    private static final ContentSeedExecutionClaim CLAIM =
            new ContentSeedExecutionClaim(EXECUTION_ID, CLAIM_TOKEN, BOT_ID);

    @Mock private MemberRepository memberRepository;
    @Mock private ClaudeContentGenerator contentGenerator;
    @Mock private ContentSeedCandidateQueryService candidateQueryService;
    @Mock private ContentSeedPersistenceService persistenceService;
    @Mock private SearchKeywordSelector keywordSelector;

    private ContentSeedSingleItemGenerator generator;
    private ContentSeedProperties properties;

    @BeforeEach
    void setUp() {
        when(memberRepository.findByIdAndDeletedAtIsNull(BOT_ID)).thenReturn(Optional.of(bot()));
        when(candidateQueryService.findRecentActivePosts()).thenReturn(List.of());
        when(candidateQueryService.findPostsCreatedToday()).thenReturn(List.of());
        when(keywordSelector.selectForPrompt()).thenReturn(List.of());

        properties = new ContentSeedProperties();
        generator = new ContentSeedSingleItemGenerator(
                memberRepository,
                contentGenerator,
                new ContentQualityGate(),
                candidateQueryService,
                persistenceService,
                keywordSelector,
                // 의미상 중복 가드도 실제 구현을 조립한다 - 플래그·fail-open 분기가 그 쪽에 있으므로
                // 목으로 바꾸면 배선이 아니라 목 자신을 검증하는 테스트가 된다.
                new SemanticDuplicateGuard(contentGenerator, properties));
    }

    @Test
    @DisplayName("게시글 실행 1건은 단건 생성(count=1)을 호출해 게시글 1건만 저장한다 (AC-011)")
    void runPost_GeneratesExactlyOnePost() {
        when(contentGenerator.generateSinglePost(any(), any(), any(), anyBoolean()))
                .thenReturn(postBatch(validPost("짜장면 vs 짬뽕")));

        generator.run(postExecution(false, false), CLAIM);

        ArgumentCaptor<GeneratedPost> saved = ArgumentCaptor.forClass(GeneratedPost.class);
        verify(persistenceService).completeBotPost(eq(CLAIM), saved.capture());
        assertThat(saved.getValue().title()).isEqualTo("짜장면 vs 짬뽕");
        // 배치 경로(generatePosts)는 이 경로에서 호출되지 않는다 - count 기반 프롬프트는 단건에 맞지 않는다.
        verify(contentGenerator, never()).generatePosts(any(), anyInt(), any());
        verify(contentGenerator, never()).generatePosts(any(), anyInt(), any(), any());
    }

    @Test
    @DisplayName("실행 행의 논쟁적 플래그가 단건 생성 호출에 그대로 전달된다 (AC-012)")
    void runPost_PassesControversialFlagThrough() {
        when(contentGenerator.generateSinglePost(any(), any(), any(), anyBoolean()))
                .thenReturn(postBatch(validPost("축의금 10만 vs 5만")));

        generator.run(postExecution(true, false), CLAIM);

        verify(contentGenerator).generateSinglePost(any(), any(), any(), eq(true));
    }

    @Test
    @DisplayName("논쟁적 플래그가 false인 실행 행은 일반 주제로 생성을 요청한다 (AC-012)")
    void runPost_PassesNormalTopicFlagThrough() {
        when(contentGenerator.generateSinglePost(any(), any(), any(), anyBoolean()))
                .thenReturn(postBatch(validPost("물냉 vs 비냉")));

        generator.run(postExecution(false, false), CLAIM);

        verify(contentGenerator).generateSinglePost(any(), any(), any(), eq(false));
    }

    @Test
    @DisplayName("트렌드 시도 행은 실행 시점에 키워드를 골라 생성에 넘긴다 (AC-011)")
    void runPost_SelectsKeywordAtExecutionTime() {
        when(keywordSelector.selectForPrompt()).thenReturn(List.of(keyword("겨울 제주 여행")));
        when(contentGenerator.generateSinglePost(any(), any(), any(), anyBoolean()))
                .thenReturn(postBatch(validPost("제주 vs 강원")));

        generator.run(postExecution(false, true), CLAIM);

        verify(keywordSelector).selectForPrompt();
        ArgumentCaptor<List<KeywordCandidate>> keywords = ArgumentCaptor.forClass(List.class);
        verify(contentGenerator).generateSinglePost(any(), any(), keywords.capture(), anyBoolean());
        assertThat(keywords.getValue()).extracting(KeywordCandidate::keyword).containsExactly("겨울 제주 여행");
    }

    @Test
    @DisplayName("트렌드 시도 행이 아니면 키워드를 고르지 않는다 (AC-011)")
    void runPost_SkipsKeywordSelectionWhenNotTrendAttempt() {
        when(contentGenerator.generateSinglePost(any(), any(), any(), anyBoolean()))
                .thenReturn(postBatch(validPost("물냉 vs 비냉")));

        generator.run(postExecution(false, false), CLAIM);

        verifyNoInteractions(keywordSelector);
    }

    @Test
    @DisplayName("트렌드 시도 행인데 적합한 키워드가 없으면 일반 주제로 생성해 저장한다 - 실패로 끝내지 않는다 (AC-011)")
    void runPost_FallsBackToNormalTopicWhenNoKeyword() {
        when(keywordSelector.selectForPrompt()).thenReturn(List.of());
        when(contentGenerator.generateSinglePost(any(), any(), any(), anyBoolean()))
                .thenReturn(postBatch(validPost("물냉 vs 비냉")));

        generator.run(postExecution(false, true), CLAIM);

        ArgumentCaptor<List<KeywordCandidate>> keywords = ArgumentCaptor.forClass(List.class);
        verify(contentGenerator).generateSinglePost(any(), any(), keywords.capture(), anyBoolean());
        assertThat(keywords.getValue()).isEmpty();
        verify(persistenceService).completeBotPost(eq(CLAIM), any());
    }

    @Test
    @DisplayName("생성된 게시글이 품질 게이트에서 거절되면 저장하지 않고 실패를 던져 디스패처 재시도 회계로 흘린다 (AC-010)")
    void runPost_SurfacesQualityRejectionAsFailure() {
        when(candidateQueryService.findRecentActivePosts())
                .thenReturn(List.of(new RecentPost("짜장면 vs 짬뽕", GeneratableVoteCategory.FOOD)));
        when(contentGenerator.generateSinglePost(any(), any(), any(), anyBoolean()))
                .thenReturn(postBatch(validPost("짜장면 vs 짬뽕")));

        ContentSeedExecution execution = postExecution(false, false);
        assertThatThrownBy(() -> generator.run(execution, CLAIM))
                .isInstanceOf(ContentSeedQualityRejectedException.class);

        verify(persistenceService, never()).completeBotPost(any(), any());
    }

    @Test
    @DisplayName("A/B 순서만 뒤바뀐 동일 선택지 조합이면 저장 전에 거절해 재시도 회계로 흘린다 (AC-013)")
    void runPost_RejectsSwappedOptionPair() {
        when(candidateQueryService.findRecentActivePosts()).thenReturn(List.of(
                new RecentPost("짜장면 vs 짬뽕", GeneratableVoteCategory.FOOD, "짜장면", "짬뽕")));
        // 제목은 다르지만 선택지 조합이 순서만 뒤바뀐 동일 조합이다.
        when(contentGenerator.generateSinglePost(any(), any(), any(), anyBoolean()))
                .thenReturn(postBatch(new GeneratedPost("점심 고민", "오늘 뭐 먹지", "짬뽕", "짜장면",
                        GeneratableVoteCategory.FOOD, "")));

        ContentSeedExecution execution = postExecution(false, false);
        assertThatThrownBy(() -> generator.run(execution, CLAIM))
                .isInstanceOf(ContentSeedQualityRejectedException.class);

        verify(persistenceService, never()).completeBotPost(any(), any());
    }

    @Test
    @DisplayName("의미상 중복 AI 체크가 중복이라고 하면 저장 전에 거절해 기존 재시도 예산으로 흘린다 (AC-013)")
    void runPost_RejectsSemanticDuplicate() {
        when(candidateQueryService.findRecentActivePosts()).thenReturn(List.of(
                new RecentPost("저녁 고민", GeneratableVoteCategory.FOOD, "치킨", "피자")));
        when(contentGenerator.generateSinglePost(any(), any(), any(), anyBoolean()))
                .thenReturn(postBatch(validPost("점심 고민")));
        when(contentGenerator.checkSemanticDuplicate(any(), any()))
                .thenReturn(new GenerationResult<>(new SemanticDuplicateVerdict(true, "같은 질문"), 10, 5));

        ContentSeedExecution execution = postExecution(false, false);
        assertThatThrownBy(() -> generator.run(execution, CLAIM))
                .isInstanceOf(ContentSeedQualityRejectedException.class);

        verify(persistenceService, never()).completeBotPost(any(), any());
    }

    @Test
    @DisplayName("의미상 중복 AI 체크가 실패하면 fail-open으로 저장을 진행한다 (AC-013)")
    void runPost_FailsOpenWhenSemanticCheckThrows() {
        when(candidateQueryService.findRecentActivePosts()).thenReturn(List.of(
                new RecentPost("저녁 고민", GeneratableVoteCategory.FOOD, "치킨", "피자")));
        when(contentGenerator.generateSinglePost(any(), any(), any(), anyBoolean()))
                .thenReturn(postBatch(validPost("점심 고민")));
        when(contentGenerator.checkSemanticDuplicate(any(), any()))
                .thenThrow(new RuntimeException("모델 호출 실패"));

        generator.run(postExecution(false, false), CLAIM);

        verify(persistenceService).completeBotPost(eq(CLAIM), any());
    }

    @Test
    @DisplayName("설정 플래그가 off면 의미상 중복 AI 호출 없이 저장한다 (AC-013)")
    void runPost_SkipsSemanticCheckWhenFlagOff() {
        properties.setSemanticDuplicateCheckEnabled(false);
        when(candidateQueryService.findRecentActivePosts()).thenReturn(List.of(
                new RecentPost("저녁 고민", GeneratableVoteCategory.FOOD, "치킨", "피자")));
        when(contentGenerator.generateSinglePost(any(), any(), any(), anyBoolean()))
                .thenReturn(postBatch(validPost("점심 고민")));

        generator.run(postExecution(false, false), CLAIM);

        verify(contentGenerator, never()).checkSemanticDuplicate(any(), any());
        verify(persistenceService).completeBotPost(eq(CLAIM), any());
    }

    @Test
    @DisplayName("기계적 검사에서 이미 거절되면 의미상 중복 AI 호출을 하지 않는다 - 버릴 글에 비용을 쓰지 않는다")
    void runPost_SkipsSemanticCheckWhenMechanicalCheckRejects() {
        when(candidateQueryService.findRecentActivePosts())
                .thenReturn(List.of(new RecentPost("짜장면 vs 짬뽕", GeneratableVoteCategory.FOOD)));
        when(contentGenerator.generateSinglePost(any(), any(), any(), anyBoolean()))
                .thenReturn(postBatch(validPost("짜장면 vs 짬뽕")));

        ContentSeedExecution execution = postExecution(false, false);
        assertThatThrownBy(() -> generator.run(execution, CLAIM))
                .isInstanceOf(ContentSeedQualityRejectedException.class);

        verify(contentGenerator, never()).checkSemanticDuplicate(any(), any());
    }

    @Test
    @DisplayName("저장 직전 재검사에서 그 사이 다른 실행 건이 저장한 중복이 발견되면 저장하지 않는다 (#386)")
    void runPost_RejectsDuplicateFoundOnlyAtFinalRecheck() {
        // 생성 시작 시점의 스냅샷(findRecentActivePosts)에는 중복이 없지만, 저장 직전 "오늘 생성된
        // 글 전체"(findPostsCreatedToday)를 다시 조회하면 그 사이 다른 실행 건이 막 저장한 동일
        // 제목 글이 보인다 - 동시성 경쟁(TOCTOU) 상황을 흉내낸다.
        when(candidateQueryService.findRecentActivePosts())
                .thenReturn(List.of(new RecentPost("아무 글", GeneratableVoteCategory.ETC)));
        when(candidateQueryService.findPostsCreatedToday())
                .thenReturn(List.of(new RecentPost("점심 고민", GeneratableVoteCategory.FOOD, "짜장면", "짬뽕")));
        when(contentGenerator.generateSinglePost(any(), any(), any(), anyBoolean()))
                .thenReturn(postBatch(validPost("점심 고민")));

        ContentSeedExecution execution = postExecution(false, false);
        assertThatThrownBy(() -> generator.run(execution, CLAIM))
                .isInstanceOf(ContentSeedQualityRejectedException.class);

        verify(persistenceService, never()).completeBotPost(any(), any());
    }

    @Test
    @DisplayName("저장 직전 재검사는 표현만 다른 동일 주제(의미상 중복)도 AI 체크로 잡아낸다 (#386)")
    void runPost_RejectsSemanticDuplicateFoundOnlyAtFinalRecheck() {
        // 제보 사례(#386)를 흉내낸다: 생성 시작 시점에는 아무 충돌이 없었지만, 그 사이 다른 실행
        // 건이 표현만 다른 같은 주제("연애할 때 연락 빈도" vs "커플 연락 빈도")의 글을 막 저장했다.
        // 제목·선택지가 정확히 같지 않아 기계적 검사로는 못 잡고, 의미상 중복 AI 체크만 잡아낼 수 있다.
        RecentPost justSavedByAnotherExecution =
                new RecentPost("커플 연락 빈도 어느 정도가 적당할까", GeneratableVoteCategory.LOVE, "매일 연락", "필요할 때만 연락");
        when(candidateQueryService.findRecentActivePosts()).thenReturn(List.of());
        when(candidateQueryService.findPostsCreatedToday()).thenReturn(List.of(justSavedByAnotherExecution));
        when(contentGenerator.generateSinglePost(any(), any(), any(), anyBoolean()))
                .thenReturn(postBatch(new GeneratedPost(
                        "연애할 때 연락 빈도 어느 정도", "연락은 얼마나 자주 하세요?", "매일 연락하기", "필요할 때만 연락하기",
                        GeneratableVoteCategory.LOVE, "")));
        when(contentGenerator.checkSemanticDuplicate(any(), eq(List.of(justSavedByAnotherExecution))))
                .thenReturn(new GenerationResult<>(new SemanticDuplicateVerdict(true, "같은 질문"), 1, 1));

        ContentSeedExecution execution = postExecution(false, false);
        assertThatThrownBy(() -> generator.run(execution, CLAIM))
                .isInstanceOf(ContentSeedQualityRejectedException.class);

        verify(persistenceService, never()).completeBotPost(any(), any());
    }

    @Test
    @DisplayName("모델이 게시글을 하나도 돌려주지 않으면 실패로 흘린다")
    void runPost_FailsWhenModelReturnsNothing() {
        when(contentGenerator.generateSinglePost(any(), any(), any(), anyBoolean()))
                .thenReturn(new GenerationResult<>(new GeneratedPostBatch(List.of()), 1, 1));

        ContentSeedExecution execution = postExecution(false, false);
        assertThatThrownBy(() -> generator.run(execution, CLAIM)).isInstanceOf(RuntimeException.class);

        verify(persistenceService, never()).completeBotPost(any(), any());
    }

    @Test
    @DisplayName("댓글 실행 1건은 기존 적격 후보 조회를 그대로 쓰고 투표 1 + 댓글 1 쌍을 저장한다 (AC-014)")
    void runComment_ReusesExistingEligibilityAndSavesOnePair() {
        when(candidateQueryService.findInteractionCandidates(BOT_ID, Set.of()))
                .thenReturn(List.of(candidate(100L)));
        when(contentGenerator.generateInteractions(any(), anyInt(), any()))
                .thenReturn(interactionBatch(validInteraction(100L)));

        generator.run(commentExecution(), CLAIM);

        // 자기 글 제외·이미 참여한 글 제외·게시글당 봇 댓글 상한·선택지 2개는 모두 이 조회 안에 있다.
        verify(candidateQueryService).findInteractionCandidates(BOT_ID, Set.of());
        verify(contentGenerator).generateInteractions(any(), eq(1), any());
        ArgumentCaptor<GeneratedInteraction> saved = ArgumentCaptor.forClass(GeneratedInteraction.class);
        verify(persistenceService).completeBotInteraction(eq(CLAIM), saved.capture());
        assertThat(saved.getValue().targetPostId()).isEqualTo(100L);
        assertThat(saved.getValue().selectedOption()).isNotNull();
        assertThat(saved.getValue().comment()).isNotBlank();
    }

    @Test
    @DisplayName("적격 후보가 없으면 저장 없이 실패를 던져 재시도 회계로 흘린다 (AC-014)")
    void runComment_FailsWhenNoEligibleCandidate() {
        when(candidateQueryService.findInteractionCandidates(BOT_ID, Set.of())).thenReturn(List.of());

        ContentSeedExecution execution = commentExecution();
        assertThatThrownBy(() -> generator.run(execution, CLAIM)).isInstanceOf(RuntimeException.class);

        verifyNoInteractions(contentGenerator);
        verify(persistenceService, never()).completeBotInteraction(any(), any());
    }

    @Test
    @DisplayName("모델이 후보 목록 밖의 게시글을 고르면 저장하지 않고 실패로 흘린다 (AC-014)")
    void runComment_RejectsTargetOutsideCandidateList() {
        when(candidateQueryService.findInteractionCandidates(BOT_ID, Set.of()))
                .thenReturn(List.of(candidate(100L)));
        when(contentGenerator.generateInteractions(any(), anyInt(), any()))
                .thenReturn(interactionBatch(validInteraction(999L)));

        ContentSeedExecution execution = commentExecution();
        assertThatThrownBy(() -> generator.run(execution, CLAIM)).isInstanceOf(RuntimeException.class);

        verify(persistenceService, never()).completeBotInteraction(any(), any());
    }

    @Test
    @DisplayName("생성된 댓글이 품질 게이트에서 거절되면 저장하지 않고 실패로 흘린다 (AC-010)")
    void runComment_SurfacesQualityRejectionAsFailure() {
        when(candidateQueryService.findInteractionCandidates(BOT_ID, Set.of()))
                .thenReturn(List.of(candidate(100L)));
        when(contentGenerator.generateInteractions(any(), anyInt(), any()))
                .thenReturn(interactionBatch(new GeneratedInteraction(
                        100L, GeneratedInteraction.SelectedOption.A, "연락은 010-1234-5678 로 주세요")));

        ContentSeedExecution execution = commentExecution();
        assertThatThrownBy(() -> generator.run(execution, CLAIM))
                .isInstanceOf(ContentSeedQualityRejectedException.class);

        verify(persistenceService, never()).completeBotInteraction(any(), any());
    }

    @Test
    @DisplayName("존재하지 않는 봇 회원이면 저장 없이 실패로 흘린다")
    void run_FailsWhenBotMemberMissing() {
        when(memberRepository.findByIdAndDeletedAtIsNull(BOT_ID)).thenReturn(Optional.empty());

        ContentSeedExecution execution = postExecution(false, false);
        assertThatThrownBy(() -> generator.run(execution, CLAIM)).isInstanceOf(RuntimeException.class);

        verifyNoInteractions(contentGenerator);
        verify(persistenceService, never()).completeBotPost(any(), any());
    }

    private ContentSeedExecution postExecution(boolean controversial, boolean trendAttempt) {
        return execution(ContentSeedExecutionType.POST, controversial, trendAttempt);
    }

    private ContentSeedExecution commentExecution() {
        return execution(ContentSeedExecutionType.COMMENT, false, false);
    }

    private ContentSeedExecution execution(
            ContentSeedExecutionType type, boolean controversial, boolean trendAttempt) {
        return ContentSeedExecution.builder()
                .id(EXECUTION_ID)
                .weekStart(WEEK_START)
                .executionType(type)
                .scheduledAt(LocalDateTime.of(2026, 12, 2, 12, 0))
                .botMemberId(BOT_ID)
                .status(ContentSeedExecutionStatus.RUNNING)
                .claimToken(CLAIM_TOKEN)
                .attemptCount(1)
                .isTrendAttempt(trendAttempt)
                .isControversialPost(controversial)
                .build();
    }

    private Member bot() {
        return Member.builder()
                .id(BOT_ID)
                .socialId("content-seed-bot-001")
                .nickname("한입만판사")
                .isBot(true)
                .role(Role.USER)
                .profile(MemberProfile.builder().gender(Gender.FEMALE).age(Age.TWENTY).mbti("ENFP").build())
                .build();
    }

    private GenerationResult<GeneratedPostBatch> postBatch(GeneratedPost post) {
        return new GenerationResult<>(new GeneratedPostBatch(List.of(post)), 10, 20);
    }

    private GenerationResult<GeneratedInteractionBatch> interactionBatch(GeneratedInteraction interaction) {
        return new GenerationResult<>(new GeneratedInteractionBatch(List.of(interaction)), 10, 20);
    }

    private GeneratedPost validPost(String title) {
        return new GeneratedPost(title, "오늘 점심은 뭘로 할까요?", "짜장면", "짬뽕",
                GeneratableVoteCategory.FOOD, "");
    }

    private GeneratedInteraction validInteraction(Long targetPostId) {
        return new GeneratedInteraction(targetPostId, GeneratedInteraction.SelectedOption.A, "저는 이게 더 좋아요");
    }

    private CandidatePost candidate(Long id) {
        return new CandidatePost(id, "짜장면 vs 짬뽕", "오늘 점심", "짜장면", "짬뽕", List.of());
    }

    private KeywordCandidate keyword(String text) {
        return new KeywordCandidate(List.of(1L), SearchKeywordSource.NAVER_SEARCH_AD, text, 1000, null);
    }
}
