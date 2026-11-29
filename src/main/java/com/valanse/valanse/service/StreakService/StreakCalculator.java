package com.valanse.valanse.service.StreakService;

import java.time.LocalDate;
import java.util.Collection;
import java.util.Set;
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
