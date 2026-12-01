package com.valanse.valanse.common.alert;

import java.time.LocalDate;

/**
 * 지난 주차 콘텐츠 시드 실행 결과 요약을 Discord 알림 계층에 전달하는 이벤트입니다.
 * 주간 계획 생성기가 새 주차 계획을 저장한 직후 한 번만 발행하며, 리스너는 재시도 없이 "쏘고 끝"으로 처리합니다.
 */
public record ContentSeedWeeklySummaryEvent(
        LocalDate weekStart,
        long completedCount,
        long failedCount,
        long cancelledCount,
        long totalCount
) {
}
