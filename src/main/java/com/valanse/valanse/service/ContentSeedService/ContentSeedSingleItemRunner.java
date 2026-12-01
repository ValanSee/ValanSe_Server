package com.valanse.valanse.service.ContentSeedService;

import com.valanse.valanse.domain.ContentSeedExecution;

/**
 * 선점된 실행 행 1건의 콘텐츠를 생성하고 완료 전이까지 수행하는 이음부입니다.
 * 디스패처는 선점과 재시도 회계만 담당하고, 실제 생성 로직은 이 구현체가 맡습니다.
 *
 * <p>구현체는 AI 생성을 저장 트랜잭션 밖에서 끝낸 뒤
 * {@link ContentSeedPersistenceService#completeBotPost} 또는
 * {@link ContentSeedPersistenceService#completeBotInteraction} 으로 저장해야 합니다 —
 * 트랜잭션을 생성 시간 동안 열어두지 않기 위함입니다.
 * 실패 시 예외를 던지면 디스패처가 재시도 정책(최초 1 + 재시도 2)을 적용합니다.
 */
public interface ContentSeedSingleItemRunner {

    void run(ContentSeedExecution execution, ContentSeedExecutionClaim claim);
}
