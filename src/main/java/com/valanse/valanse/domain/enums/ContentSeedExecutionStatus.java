package com.valanse.valanse.domain.enums;

/**
 * 주간 콘텐츠 시드 실행 행의 생명주기 상태입니다.
 * PENDING(예약) → RUNNING(선점) → COMPLETED(저장 완료) 가 정상 경로이고,
 * 재시도 예산 소진은 FAILED, 주차 전환으로 만료된 행은 CANCELLED 로 끝납니다.
 */
public enum ContentSeedExecutionStatus {
    PENDING,
    RUNNING,
    COMPLETED,
    FAILED,
    CANCELLED
}
