package com.valanse.valanse.service.RankingService;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 주 경계(KST 월요일 00:00)와 UTC 변환을 검증하는 단위 테스트입니다.
 */
class WeeklyRankingCalculatorTest {

    private final WeeklyRankingCalculator calculator = new WeeklyRankingCalculator(
            Clock.fixed(Instant.parse("2025-03-12T03:00:00Z"), ZoneId.of("Asia/Seoul")));

    @Test
    @DisplayName("수요일이면 그 주 월요일 ~ 일요일, UTC 로는 일요일 15시부터 다음 일요일 15시 전까지다")
    void 수요일이면_그_주_월요일부터_일요일까지() {
        WeekRange range = calculator.range(LocalDate.of(2025, 3, 12));

        assertThat(range.weekStart()).isEqualTo(LocalDate.of(2025, 3, 10));
        assertThat(range.weekEnd()).isEqualTo(LocalDate.of(2025, 3, 16));
        assertThat(range.startUtc()).isEqualTo(LocalDateTime.of(2025, 3, 9, 15, 0));
        assertThat(range.endUtc()).isEqualTo(LocalDateTime.of(2025, 3, 16, 15, 0));
        assertThat(range.endsAt()).isEqualTo(OffsetDateTime.parse("2025-03-17T00:00:00+09:00"));
    }

    @Test
    @DisplayName("월요일과 일요일은 같은 주로 묶인다")
    void 월요일과_일요일은_같은_주() {
        assertThat(calculator.range(LocalDate.of(2025, 3, 10)).weekStart()).isEqualTo(LocalDate.of(2025, 3, 10));
        assertThat(calculator.range(LocalDate.of(2025, 3, 16)).weekStart()).isEqualTo(LocalDate.of(2025, 3, 10));
        assertThat(calculator.range(LocalDate.of(2025, 3, 17)).weekStart()).isEqualTo(LocalDate.of(2025, 3, 17));
    }
}
