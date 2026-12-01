package com.valanse.valanse.service.StreakService;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.function.BiFunction;
import org.springframework.stereotype.Component;

/**
 * 날짜 집합에서 연속 일수와 한 달 개근 여부를 계산하는 상태 없는 계산기입니다.
 */
@Component
public class StreakCalculator {

    /** end부터 하루씩 거꾸로 dates에 있는 동안 센다. end가 없으면 0. */
    public int streakEndingAt(Collection<LocalDate> dates, LocalDate end) {
        Set<LocalDate> dateSet = Set.copyOf(dates);
        int count = 0;
        LocalDate cursor = end;
        while (dateSet.contains(cursor)) {
            count++;
            cursor = cursor.minusDays(1);
        }
        return count;
    }

    /** today에 기록이 있으면 today부터, 없으면 어제부터 거꾸로 센다. */
    public int currentStreak(Collection<LocalDate> dates, LocalDate today) {
        if (dates.contains(today)) {
            return streakEndingAt(dates, today);
        }
        return streakEndingAt(dates, today.minusDays(1));
    }

    /**
     * anchor부터 거꾸로 날짜를 페이지 단위로 읽어와(pageFetcher), 하루도 끊기지 않고 이어지는 연속 일수를 센다.
     * pageFetcher(before, pageSize)는 attend_date &lt;= before 인 날짜를 최신순으로 최대 pageSize개 돌려준다.
     * 끊긴 날을 만나거나 더 이상 읽을 페이지가 없으면 그 자리에서 멈춘다. DB 전용 날짜 함수나 고정 조회 기간이 없어
     * 연속이 아무리 길어도(페이지 조회 횟수만 늘어날 뿐) 정확하다.
     */
    public int countStreakPaged(LocalDate anchor, int pageSize,
                                 BiFunction<LocalDate, Integer, List<LocalDate>> pageFetcher) {
        int streak = 0;
        LocalDate expected = anchor;
        LocalDate before = anchor;
        while (true) {
            List<LocalDate> page = pageFetcher.apply(before, pageSize);
            if (page.isEmpty()) {
                return streak;
            }
            for (LocalDate date : page) {
                if (!date.equals(expected)) {
                    return streak;
                }
                streak++;
                expected = expected.minusDays(1);
            }
            if (page.size() < pageSize) {
                return streak;
            }
            before = page.get(page.size() - 1).minusDays(1);
        }
    }

    /** anyDayInMonth가 속한 달의 1일부터 upTo까지 하루도 빠짐없이 dates에 있는지 판정한다. */
    public boolean isMonthPerfect(Collection<LocalDate> dates, LocalDate anyDayInMonth, LocalDate upTo) {
        Set<LocalDate> dateSet = Set.copyOf(dates);
        for (LocalDate day = anyDayInMonth.withDayOfMonth(1); !day.isAfter(upTo); day = day.plusDays(1)) {
            if (!dateSet.contains(day)) {
                return false;
            }
        }
        return true;
    }
}
