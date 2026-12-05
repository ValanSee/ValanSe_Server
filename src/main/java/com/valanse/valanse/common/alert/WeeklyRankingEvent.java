package com.valanse.valanse.common.alert;

import java.time.LocalDate;

/**
 * 주간 포인트 랭킹 정산 결과(완료·실패)를 Discord 알림 계층에 전달하는 이벤트입니다.
 */
public record WeeklyRankingEvent(
        Type type,
        LocalDate weekStart,
        String detail
) {
    public enum Type { SETTLED, FAILED }

    public static WeeklyRankingEvent settled(LocalDate weekStart, String detail) {
        return new WeeklyRankingEvent(Type.SETTLED, weekStart, detail);
    }

    public static WeeklyRankingEvent failed(LocalDate weekStart, String detail) {
        return new WeeklyRankingEvent(Type.FAILED, weekStart, detail);
    }
}
