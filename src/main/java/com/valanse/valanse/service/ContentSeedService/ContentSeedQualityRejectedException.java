package com.valanse.valanse.service.ContentSeedService;

import java.util.List;

/**
 * 생성된 콘텐츠가 저장 전 품질 게이트에서 거절됐음을 알리는 예외입니다.
 *
 * <p>자동 단건 경로는 이 거절을 그 자리에서 재생성하지 않고 생성 실패로 올려보냅니다 -
 * 디스패처가 이미 재시도 예산(최초 1 + 재시도 2)과 {@code next_attempt_at} 회계를 들고 있으므로,
 * 거절도 다른 실패와 같은 예산을 공유해야 "거절 때문에 무한 재생성"이 생기지 않습니다(D9).
 */
public class ContentSeedQualityRejectedException extends RuntimeException {

    public ContentSeedQualityRejectedException(Long executionId, List<String> reasons) {
        super("생성된 콘텐츠가 품질 게이트에서 거절됐습니다. 실행 행 id=" + executionId + ", 사유=" + reasons);
    }
}
