package com.valanse.valanse.service.StreakService;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;
import java.util.function.BiFunction;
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

    /** end부터 거꾸로 days일 연속인 날짜 목록(최신순)을 만든다. */
    private static List<LocalDate> consecutiveDaysDesc(LocalDate end, int days) {
        List<LocalDate> dates = new java.util.ArrayList<>();
        for (int i = 0; i < days; i++) {
            dates.add(end.minusDays(i));
        }
        return dates;
    }

    /** allDatesDesc(최신순, 끊긴 날짜 포함 가능)에서 before 이하인 날짜를 최대 pageSize개 돌려주는 가짜 페이지 조회기. */
    private static BiFunction<LocalDate, Integer, List<LocalDate>> fakePageFetcher(List<LocalDate> allDatesDesc) {
        return (before, pageSize) -> allDatesDesc.stream()
                .filter(date -> !date.isAfter(before))
                .limit(pageSize)
                .toList();
    }

    @Test
    @DisplayName("페이지_연속이_한_페이지_안에서_끝난다")
    void 페이지_연속이_한_페이지_안에서_끝난다() {
        LocalDate anchor = d(11, 29);
        List<LocalDate> dates = consecutiveDaysDesc(anchor, 5);

        assertThat(calculator.countStreakPaged(anchor, 10, fakePageFetcher(dates))).isEqualTo(5);
    }

    @Test
    @DisplayName("페이지_경계를_넘어서도_연속을_이어서_센다")
    void 페이지_경계를_넘어서도_연속을_이어서_센다() {
        LocalDate anchor = d(11, 29);
        List<LocalDate> dates = consecutiveDaysDesc(anchor, 7); // pageSize=3 이면 3페이지(3+3+1)에 걸쳐 읽힌다

        assertThat(calculator.countStreakPaged(anchor, 3, fakePageFetcher(dates))).isEqualTo(7);
    }

    @Test
    @DisplayName("페이지_중간에_끊기면_그_자리에서_멈춘다")
    void 페이지_중간에_끊기면_그_자리에서_멈춘다() {
        LocalDate anchor = d(11, 29);
        // 11/29,28,27 연속 후 11/25 로 하루 끊김 (pageSize=10 이라 한 페이지 안에서 끊김을 만난다)
        List<LocalDate> dates = List.of(d(11, 29), d(11, 28), d(11, 27), d(11, 25));

        assertThat(calculator.countStreakPaged(anchor, 10, fakePageFetcher(dates))).isEqualTo(3);
    }

    @Test
    @DisplayName("페이지_경계_바로_다음에_끊겨도_정확히_멈춘다")
    void 페이지_경계_바로_다음에_끊겨도_정확히_멈춘다() {
        LocalDate anchor = d(11, 29);
        // pageSize=3: 1페이지(11/29,28,27)는 꽉 채워 연속, 2페이지 시작인 11/25 에서 끊김
        List<LocalDate> dates = List.of(d(11, 29), d(11, 28), d(11, 27), d(11, 25), d(11, 24), d(11, 23));

        assertThat(calculator.countStreakPaged(anchor, 3, fakePageFetcher(dates))).isEqualTo(3);
    }

    @Test
    @DisplayName("anchor에_기록이_없으면_0")
    void 페이지_anchor에_기록이_없으면_0() {
        LocalDate anchor = d(11, 29);
        List<LocalDate> dates = consecutiveDaysDesc(d(11, 20), 5);

        assertThat(calculator.countStreakPaged(anchor, 10, fakePageFetcher(dates))).isZero();
    }
}
