package com.valanse.valanse.service.PushService;

import java.time.LocalTime;
import java.time.ZonedDateTime;

/**
 * 방해 금지 시간(KST 21:00 이상 또는 08:00 미만)에는 다음 08:00 으로 발송 시각을 미룹니다.
 */
public final class QuietHours {

    private static final LocalTime OPEN = LocalTime.of(8, 0);
    private static final LocalTime CLOSE = LocalTime.of(21, 0);
    // 발송 스케줄러는 30초 간격이라, 20:59 대 틱에서 보내면 기기 도착이 21:00 을 넘길 수 있어 1분 일찍 멈춘다
    private static final LocalTime DISPATCH_CLOSE = LocalTime.of(20, 59);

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

    /** 발송 시점 기준 방해 금지 여부. 20:59 이상 또는 08:00 미만이면 보내지 않습니다. */
    public static boolean blocksDispatch(ZonedDateTime nowKst) {
        LocalTime time = nowKst.toLocalTime();
        return !time.isBefore(DISPATCH_CLOSE) || time.isBefore(OPEN);
    }

    /** 다음 08:00(08:00 전이면 같은 날, 아니면 다음 날)을 반환합니다. */
    public static ZonedDateTime nextOpen(ZonedDateTime nowKst) {
        ZonedDateTime day = nowKst.toLocalTime().isBefore(OPEN) ? nowKst : nowKst.plusDays(1);
        return day.with(OPEN);
    }
}
