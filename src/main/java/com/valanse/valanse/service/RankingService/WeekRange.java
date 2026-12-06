package com.valanse.valanse.service.RankingService;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;

/**
 * 랭킹 집계 한 주(KST 월요일 00:00 ~ 다음 월요일 00:00)의 경계입니다.
 *
 * @param weekStart 주 시작 월요일(KST)
 * @param weekEnd   주 마지막 일요일(KST)
 * @param startUtc  집계 시작 시각(UTC, 포함)
 * @param endUtc    집계 끝 시각(UTC, 미포함)
 * @param endsAt    다음 월요일 00:00(KST 오프셋)
 */
public record WeekRange(
        LocalDate weekStart,
        LocalDate weekEnd,
        LocalDateTime startUtc,
        LocalDateTime endUtc,
        OffsetDateTime endsAt
) {
}
