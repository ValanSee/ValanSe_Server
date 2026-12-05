package com.valanse.valanse.service.RankingService;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.temporal.TemporalAdjusters;

/**
 * Clock 시간대(Asia/Seoul) 기준 주 경계를 계산하고, point_history.created_at(UTC) 조회용 범위로 변환합니다.
 */
@Component
@RequiredArgsConstructor
public class WeeklyRankingCalculator {

    private final Clock clock;

    /**
     * today 가 속한 주(월요일 00:00 ~ 다음 월요일 00:00)의 경계를 반환합니다.
     */
    public WeekRange range(LocalDate today) {
        LocalDate weekStart = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        LocalDate nextWeekStart = weekStart.plusWeeks(1);
        ZonedDateTime start = weekStart.atStartOfDay(clock.getZone());
        ZonedDateTime end = nextWeekStart.atStartOfDay(clock.getZone());
        return new WeekRange(
                weekStart,
                nextWeekStart.minusDays(1),
                start.withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime(),
                end.withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime(),
                end.toOffsetDateTime());
    }
}
