package com.valanse.valanse.service.ContentSeedService;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;

// 생성된 게시글이 최근 게시글과 "표현만 다른 사실상 동일한 밸런스 질문"인지에 대한 모델 판정(D11).
public record SemanticDuplicateVerdict(
        @JsonPropertyDescription("최근 게시글 중 하나와 의미상 동일한 질문이면 true, 아니면 false")
        boolean duplicate,

        @JsonPropertyDescription("판정 근거를 한 문장으로. 중복이 아니면 빈 문자열")
        String reason
) {
}
