package com.valanse.valanse.service.ContentSeedService;

import com.valanse.valanse.common.config.ContentSeedProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 의미상 중복 AI 체크의 <b>경로 동작</b>만 검증합니다(SPEC-CONTENT-361 M5 / D11, AC-013).
 *
 * <p>판별 정확도(어떤 글을 중복으로 볼지)는 모델 응답에 달려 있어 비결정적이므로 단정적 기대값으로
 * 고정하지 않습니다. 여기서 고정하는 것은 설정 플래그·실패 처리라는 우리 쪽 분기뿐입니다 - 모델 응답은
 * 그 분기를 통과시키기 위한 입력으로만 씁니다.
 */
@ExtendWith(MockitoExtension.class)
class SemanticDuplicateGuardTest {

    @Mock private ClaudeContentGenerator contentGenerator;

    private ContentSeedProperties properties;

    @BeforeEach
    void setUp() {
        properties = new ContentSeedProperties();
    }

    private SemanticDuplicateGuard guard() {
        return new SemanticDuplicateGuard(contentGenerator, properties);
    }

    @Test
    @DisplayName("설정 플래그가 off면 AI 호출이 한 번도 발생하지 않고 통과시킨다 (AC-013)")
    void flagOff_MakesNoAiCall() {
        properties.setSemanticDuplicateCheckEnabled(false);

        boolean duplicate = guard().isSemanticDuplicate(post(), recentPosts());

        assertThat(duplicate).isFalse();
        verifyNoInteractions(contentGenerator);
    }

    @Test
    @DisplayName("AI 호출이 실패하면 fail-open으로 통과시킨다 - 생성 자체가 막히지 않는다 (AC-013)")
    void callFailure_FailsOpen() {
        when(contentGenerator.checkSemanticDuplicate(any(), any()))
                .thenThrow(new RuntimeException("모델 호출 실패"));

        assertThat(guard().isSemanticDuplicate(post(), recentPosts())).isFalse();
    }

    @Test
    @DisplayName("AI 호출이 타임아웃하면 fail-open으로 통과시킨다 (AC-013)")
    void callTimeout_FailsOpen() {
        when(contentGenerator.checkSemanticDuplicate(any(), any()))
                .thenThrow(new RuntimeException("응답 지연", new TimeoutException("read timeout")));

        assertThat(guard().isSemanticDuplicate(post(), recentPosts())).isFalse();
    }

    @Test
    @DisplayName("비교할 최근 게시글이 없으면 AI 호출을 하지 않는다 - 비교 대상이 없는 호출은 비용만 쓴다")
    void noRecentPosts_MakesNoAiCall() {
        boolean duplicate = guard().isSemanticDuplicate(post(), List.of());

        assertThat(duplicate).isFalse();
        verifyNoInteractions(contentGenerator);
    }

    @Test
    @DisplayName("플래그가 기본값(활성)이면 AI 판정 결과를 그대로 돌려준다 (AC-013)")
    void flagOnByDefault_ReturnsModelVerdict() {
        assertThat(properties.isSemanticDuplicateCheckEnabled()).isTrue();
        when(contentGenerator.checkSemanticDuplicate(any(), any()))
                .thenReturn(verdict(true));

        assertThat(guard().isSemanticDuplicate(post(), recentPosts())).isTrue();
    }

    private GenerationResult<SemanticDuplicateVerdict> verdict(boolean duplicate) {
        return new GenerationResult<>(new SemanticDuplicateVerdict(duplicate, "사유"), 10, 5);
    }

    private GeneratedPost post() {
        return new GeneratedPost("점심 고민", "오늘 뭐 먹지", "짜장면", "짬뽕",
                GeneratableVoteCategory.FOOD, null);
    }

    private List<RecentPost> recentPosts() {
        return List.of(new RecentPost("저녁 고민", GeneratableVoteCategory.FOOD, "치킨", "피자"));
    }
}
