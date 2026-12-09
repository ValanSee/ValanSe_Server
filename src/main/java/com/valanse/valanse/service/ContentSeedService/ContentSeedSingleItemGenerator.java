package com.valanse.valanse.service.ContentSeedService;

import com.valanse.valanse.domain.ContentSeedExecution;
import com.valanse.valanse.domain.Member;
import com.valanse.valanse.repository.MemberRepository;
import com.valanse.valanse.service.SearchKeywordService.KeywordCandidate;
import com.valanse.valanse.service.SearchKeywordService.KeywordNormalizer;
import com.valanse.valanse.service.SearchKeywordService.SearchKeywordSelector;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;

/**
 * 선점된 실행 행 1건의 콘텐츠를 생성해 저장하는 자동 단건 경로입니다(SPEC-CONTENT-361 M4 / D8·D10).
 *
 * <p>관리자 수동 배치 경로({@link ContentSeedOrchestrator})와 달리 실행 1건 = 저장 1건이므로,
 * 생성 수량은 항상 1이고 주제 지시는 실행 행의 {@code is_controversial_post} 플래그가 결정합니다.
 * 봇 선정·대상 적격성·품질 검증은 모두 기존 구성요소를 그대로 재사용합니다.
 *
 * <p><b>트랜잭션 경계</b>: AI 생성과 후보 조회(및 그 안의 잠금 없는 Vote 읽기)는 모두 저장 트랜잭션
 * <i>개시 전에</i> 끝냅니다(D4 [HARD], #351). 저장은 {@link ContentSeedPersistenceService} 의
 * {@code complete*} 진입점 한 번으로 "콘텐츠 저장 + 완료 전이"를 한 트랜잭션에 묶습니다.
 *
 * <p><b>실패 처리</b>: 품질 거절·후보 없음·모델 빈 응답은 모두 예외로 올려보내고, 재시도 예산과
 * {@code next_attempt_at} 회계는 {@link ContentSeedDispatcher} 가 전담합니다(D9). 여기서 그 자리
 * 재생성을 하지 않는 이유는, 거절이 예산 밖에서 반복되면 한 실행 건이 생성 비용을 무한히 쓸 수 있기 때문입니다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ContentSeedSingleItemGenerator implements ContentSeedSingleItemRunner {

    private final MemberRepository memberRepository;
    private final ClaudeContentGenerator contentGenerator;
    private final ContentQualityGate qualityGate;
    private final ContentSeedCandidateQueryService candidateQueryService;
    private final ContentSeedPersistenceService persistenceService;
    private final SearchKeywordSelector keywordSelector;
    private final SemanticDuplicateGuard semanticDuplicateGuard;

    @Override
    public void run(ContentSeedExecution execution, ContentSeedExecutionClaim claim) {
        Member bot = memberRepository.findByIdAndDeletedAtIsNull(claim.botMemberId())
                .orElseThrow(() -> new IllegalStateException(
                        "실행 행에 배정된 봇 회원이 없습니다. id=" + execution.getId()
                                + ", botMemberId=" + claim.botMemberId()));

        switch (execution.getExecutionType()) {
            case POST -> runPost(execution, claim, bot);
            case COMMENT -> runComment(execution, claim, bot);
        }
    }

    private void runPost(ContentSeedExecution execution, ContentSeedExecutionClaim claim, Member bot) {
        List<RecentPost> recentPosts = candidateQueryService.findRecentActivePosts();
        List<String> recentTitles = recentPosts.stream().map(RecentPost::title).toList();
        List<KeywordCandidate> keywords = selectTrendKeywords(execution);

        GeneratedPost post = onlyPost(execution, contentGenerator.generateSinglePost(
                BotPersonaContext.of(bot), recentPosts, keywords, execution.isControversialPost()));

        rejectIfDuplicate(execution, post, recentTitles, recentPosts);

        // 생성 시작 시점에 가져온 recentPosts 스냅샷은 그 사이 다른 실행 건이 막 저장한 글을 못 본다.
        // 저장 직전, "오늘 생성된 글 전체"(recentTitleLimit 상한 없음)를 다시 조회해 같은 검사를
        // 한 번 더 돌려 그 틈을 좁힌다(#386). findRecentActivePosts의 상위 30건 제한에 걸려 그 사이
        // 저장된 오늘자 글이 비교 대상에서 빠지는 일이 없도록, 재검사는 전용 조회를 쓴다.
        List<RecentPost> freshTodaysPosts = candidateQueryService.findPostsCreatedToday();
        List<String> freshTodaysTitles = freshTodaysPosts.stream().map(RecentPost::title).toList();
        rejectIfDuplicate(execution, post, freshTodaysTitles, freshTodaysPosts);

        persistenceService.completeBotPost(claim, post);
        markUsedKeywordsQuietly(keywords, post.sourceKeyword());
    }

    // 기계적 검사(제목 중복 + A/B 순서 무시 선택지 조합 중복)를 먼저 통과시킨다 - 어차피 버릴 글에
    // 의미상 중복 AI 호출 비용을 쓰지 않기 위해, 비용 없는 검사가 먼저다(D11).
    // 두 거절 모두 같은 예외로 올려보내 디스패처의 기존 재시도 예산을 공유한다 - 중복 전용
    // 재생성 루프를 따로 두면 한 실행 건이 예산 밖에서 생성 비용을 무한히 쓸 수 있다(D9).
    private void rejectIfDuplicate(
            ContentSeedExecution execution, GeneratedPost post, List<String> recentTitles, List<RecentPost> recentPosts) {
        QualityCheckResult check = qualityGate.validatePost(post, recentTitles, recentPosts);
        if (!check.passed()) {
            throw new ContentSeedQualityRejectedException(execution.getId(), check.reasons());
        }

        if (semanticDuplicateGuard.isSemanticDuplicate(post, recentPosts)) {
            throw new ContentSeedQualityRejectedException(
                    execution.getId(), List.of("최근 활성 게시글과 의미상 중복"));
        }
    }

    private void runComment(ContentSeedExecution execution, ContentSeedExecutionClaim claim, Member bot) {
        // 대상 선정은 기존 적격 로직을 그대로 쓴다 - 자기 글 제외, 이미 참여한 글 제외,
        // 게시글당 봇 댓글 상한, 선택지 정확히 2개가 모두 이 조회 안에 있다(AC-014).
        // 이번 실행에서 새로 저장되는 봇 글이 없으므로 "이번 실행 봇 글" 우선순위 대상은 빈 집합이다.
        List<CandidatePost> candidates =
                candidateQueryService.findInteractionCandidates(bot.getId(), Set.of());
        if (candidates.isEmpty()) {
            throw new IllegalStateException(
                    "적격한 상호작용 후보 게시글이 없습니다. 실행 행 id=" + execution.getId());
        }

        GeneratedInteraction interaction = onlyInteraction(execution,
                contentGenerator.generateInteractions(BotPersonaContext.of(bot), 1, candidates));

        if (candidates.stream().noneMatch(candidate -> candidate.id().equals(interaction.targetPostId()))) {
            throw new IllegalStateException("후보 목록에 없는 대상 게시글을 골랐습니다. 실행 행 id="
                    + execution.getId() + ", targetPostId=" + interaction.targetPostId());
        }

        QualityCheckResult check = qualityGate.validateInteraction(interaction);
        if (!check.passed()) {
            throw new ContentSeedQualityRejectedException(execution.getId(), check.reasons());
        }

        persistenceService.completeBotInteraction(claim, interaction);
    }

    /**
     * 트렌드 시도 행이면 <b>실행 시점의</b> 최신 수집 데이터에서 키워드를 고릅니다(D10) -
     * 계획 생성 시점에 뽑아 두면 주 후반 실행 건이 며칠 묵은 키워드를 쓰게 됩니다.
     * 적합한 키워드가 없으면 빈 목록을 돌려주어 일반 주제로 생성됩니다(실패로 끝내지 않음).
     */
    private List<KeywordCandidate> selectTrendKeywords(ContentSeedExecution execution) {
        if (!execution.isTrendAttempt()) {
            return List.of();
        }
        List<KeywordCandidate> keywords = keywordSelector.selectForPrompt();
        if (keywords.isEmpty()) {
            log.info("트렌드 시도 실행 행에 쓸 키워드가 없어 일반 주제로 생성합니다. id={}", execution.getId());
        }
        return keywords;
    }

    /**
     * 모델이 실제로 쓴 키워드에만 사용 기록을 남깁니다 - 기록하지 않으면 재사용 쿨다운이 전진하지 않아
     * 다음 주 트렌드 글이 같은 키워드를 다시 받습니다. 기록 실패는 저장 결과에 영향을 주지 않습니다.
     */
    private void markUsedKeywordsQuietly(List<KeywordCandidate> keywords, String sourceKeyword) {
        String normalized = KeywordNormalizer.normalize(sourceKeyword);
        if (keywords.isEmpty() || normalized.isEmpty()) {
            return;
        }
        keywords.stream()
                .filter(candidate -> KeywordNormalizer
                        .normalize(KeywordNormalizer.sanitize(candidate.keyword())).equals(normalized))
                .findFirst()
                .ifPresent(candidate -> candidate.ids().forEach(this::markUsedQuietly));
    }

    private void markUsedQuietly(Long keywordId) {
        try {
            keywordSelector.markUsed(keywordId);
        } catch (Exception e) {
            log.warn("검색 키워드 사용 기록 실패 keywordId={}", keywordId, e);
        }
    }

    private GeneratedPost onlyPost(ContentSeedExecution execution, GenerationResult<GeneratedPostBatch> result) {
        List<GeneratedPost> posts = result.content().posts();
        if (posts.isEmpty()) {
            throw new IllegalStateException("생성된 게시글이 없습니다. 실행 행 id=" + execution.getId());
        }
        return posts.get(0);
    }

    private GeneratedInteraction onlyInteraction(
            ContentSeedExecution execution, GenerationResult<GeneratedInteractionBatch> result) {
        List<GeneratedInteraction> interactions = result.content().interactions();
        if (interactions.isEmpty()) {
            throw new IllegalStateException("생성된 상호작용이 없습니다. 실행 행 id=" + execution.getId());
        }
        return interactions.get(0);
    }
}
