package com.valanse.valanse.dto.Attendance;

import lombok.AllArgsConstructor;
import lombok.Getter;

import java.util.List;

/**
 * 출석 체크로 받은 총 포인트와 보너스(주간/월간) 내역을 담는 응답 DTO 코드입니다.
 */
@Getter
@AllArgsConstructor
public class AttendanceRewardResponse {
    private int point;
    private List<Bonus> bonuses;

    @Getter
    @AllArgsConstructor
    public static class Bonus {
        private String kind;
        private int point;
    }
}
