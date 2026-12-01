package com.valanse.valanse.service.ContentSeedService;

import com.valanse.valanse.domain.ContentSeedExecution;
import org.springframework.stereotype.Component;

/**
 * 단건 생성 경로가 아직 연결되지 않았음을 알리는 자리 표시 구현체입니다(SPEC-CONTENT-361 M4 에서 교체).
 * 조용한 no-op 대신 예외를 던져, 생성 경로 없이 디스패처가 켜진 상태를 재시도 예산과 FAILED 전이로 드러냅니다.
 * 자동 시드는 기본적으로 {@code content-seed.enabled=false} 이므로 그때까지 디스패처 틱은 아무 행도 집지 않습니다.
 */
@Component
public class ContentSeedSingleItemRunnerPlaceholder implements ContentSeedSingleItemRunner {

    @Override
    public void run(ContentSeedExecution execution, ContentSeedExecutionClaim claim) {
        throw new UnsupportedOperationException(
                "단건 생성 경로는 아직 연결되지 않았습니다(SPEC-CONTENT-361 M4). 실행 행 id=" + execution.getId());
    }
}
