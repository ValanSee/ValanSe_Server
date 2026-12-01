package com.valanse.valanse.service.ContentSeedService;

import com.valanse.valanse.common.config.ContentSeedProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 생성된 게시글이 최근 게시글과 의미상 중복인지 AI에게 확인하는 가드입니다(SPEC-CONTENT-361 M5 / D11).
 *
 * <p>{@link ContentQualityGate} 와 분리한 이유: 품질 게이트는 관리자 수동 배치 경로와 자동 단건 경로가
 * 함께 쓰는 <b>의존성 없는 기계적 검증기</b>입니다. 거기에 AI 클라이언트를 넣으면 배치 경로도 글마다
 * 추가 호출을 하게 되고, 결정적인 검사와 비결정적인 판정이 한 클래스에 섞입니다. 그래서 이 체크는
 * 별도 컴포넌트로 두고 자동 단건 경로에서만 호출합니다.
 *
 * <p><b>비용·안정성 완화책</b>: 설정 플래그로 전체를 끌 수 있고(기본 활성), 호출이 실패하거나
 * 타임아웃하면 <b>fail-open</b>(중복 아님으로 간주)으로 통과시킵니다 - 보조 검사의 장애가 생성 자체를
 * 막으면 안 되기 때문입니다. 반대로 중복 판정이 나오면 호출자가 기존 품질 거절 예외로 올려보내,
 * 디스패처의 기존 재시도 예산(최초 1 + 재시도 2)을 그대로 공유합니다(D9).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SemanticDuplicateGuard {

    private final ClaudeContentGenerator contentGenerator;
    private final ContentSeedProperties properties;

    public boolean isSemanticDuplicate(GeneratedPost post, List<RecentPost> recentPosts) {
        if (!properties.isSemanticDuplicateCheckEnabled() || recentPosts.isEmpty()) {
            return false;
        }

        try {
            SemanticDuplicateVerdict verdict = contentGenerator.checkSemanticDuplicate(post, recentPosts).content();
            if (verdict.duplicate()) {
                log.info("의미상 중복으로 판정됐습니다. 사유={}", verdict.reason());
            }
            return verdict.duplicate();
        } catch (Exception e) {
            // 실패·타임아웃은 "중복 아님"으로 처리한다 - 이 보조 검사 때문에 생성이 막히면
            // 실패 예산만 소진하고 그 주 게시글이 비게 된다.
            log.warn("의미상 중복 체크에 실패해 중복 아님으로 처리합니다.", e);
            return false;
        }
    }
}
