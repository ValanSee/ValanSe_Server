package com.valanse.valanse.dto.Attendance;

import lombok.AllArgsConstructor;
import lombok.Getter;

import java.util.List;

/**
 * 출석 현황(오늘 출석 여부, 연속 일수, 다음 보너스, 출석한 날짜 목록)을 담는 응답 DTO 코드입니다.
 * reward 는 POST /attendance 응답에서만 채워지고 GET 에서는 null 입니다.
 */
@Getter
@AllArgsConstructor
public class AttendanceStatusResponse {
    private boolean attendedToday;
    private int currentStreak;
    private NextBonus nextBonus;
    private boolean monthPerfectPossible;
    private List<String> days;
    private AttendanceRewardResponse reward;

    @Getter
    @AllArgsConstructor
    public static class NextBonus {
        private int day;
        private int point;
    }
}
