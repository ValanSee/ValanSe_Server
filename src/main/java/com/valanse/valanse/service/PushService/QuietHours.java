package com.valanse.valanse.service.PushService;

import java.time.LocalTime;
import java.time.ZonedDateTime;

/**
 * 방해 금지 시간(KST 21:00 이상 또는 08:00 미만)에는 다음 08:00 으로 발송 시각을 미룹니다.
 */
public final class QuietHours {

    private static final LocalTime OPEN = LocalTime.of(8, 0);
    private static final LocalTime CLOSE = LocalTime.of(21, 0);

    private QuietHours() {
    }

    /** 08:00 이상 21:00 미만이면 그대로, 아니면 다음 08:00(08:00 전이면 같은 날)을 반환합니다. */
    public static ZonedDateTime adjust(ZonedDateTime candidateKst) {
        LocalTime time = candidateKst.toLocalTime();
        if (!time.isBefore(OPEN) && time.isBefore(CLOSE)) {
            return candidateKst;
        }
        ZonedDateTime day = time.isBefore(OPEN) ? candidateKst : candidateKst.plusDays(1);
        return day.with(OPEN);
    }
}
