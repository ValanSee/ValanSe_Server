package com.valanse.valanse.service.StreakService;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class StreakCalculatorTest {

    private final StreakCalculator calculator = new StreakCalculator();

    private static LocalDate d(int month, int day) {
        return LocalDate.of(2026, month, day);
    }

    @Test
    @DisplayName("기준일부터 연속 3일을 센다")
    void 연속_3일() {
        List<LocalDate> dates = List.of(d(11, 27), d(11, 28), d(11, 29));

        assertThat(calculator.streakEndingAt(dates, d(11, 29))).isEqualTo(3);
    }

    @Test
    @DisplayName("중간에 하루 빠지면 연속이 끊긴다")
    void 중간에_빠지면_끊긴다() {
        List<LocalDate> dates = List.of(d(11, 25), d(11, 27), d(11, 28), d(11, 29));

        assertThat(calculator.streakEndingAt(dates, d(11, 29))).isEqualTo(3);
    }

    @Test
    @DisplayName("오늘 기록이 없으면 어제부터 센다")
    void 오늘_기록이_없으면_어제부터_센다() {
        List<LocalDate> dates = List.of(d(11, 27), d(11, 28));

        assertThat(calculator.currentStreak(dates, d(11, 29))).isEqualTo(2);
    }

    @Test
    @DisplayName("오늘도 어제도 없으면 0")
    void 어제도_없으면_0() {
        List<LocalDate> dates = List.of(d(11, 20), d(11, 21));

        assertThat(calculator.currentStreak(dates, d(11, 29))).isZero();
        assertThat(calculator.streakEndingAt(dates, d(11, 29))).isZero();
    }

    @Test
    @DisplayName("달을 넘어서도 연속이 이어진다")
    void 달을_넘어_이어진다() {
        List<LocalDate> dates = List.of(d(11, 30), d(12, 1));

        assertThat(calculator.currentStreak(dates, d(12, 1))).isEqualTo(2);
    }

    @Test
    @DisplayName("한 달 개근 판정")
    void 한달_개근_판정() {
        List<LocalDate> all = new java.util.ArrayList<>();
        for (int day = 1; day <= 30; day++) {
            all.add(d(11, day));
        }
        assertThat(calculator.isMonthPerfect(all, d(11, 30), d(11, 30))).isTrue();

        List<LocalDate> missing = new java.util.ArrayList<>(all);
        missing.remove(d(11, 15));
        assertThat(calculator.isMonthPerfect(missing, d(11, 30), d(11, 30))).isFalse();

        List<LocalDate> startedMidMonth = new java.util.ArrayList<>(all);
        startedMidMonth.remove(d(11, 1));
        assertThat(calculator.isMonthPerfect(startedMidMonth, d(11, 30), d(11, 30))).isFalse();
    }
}
