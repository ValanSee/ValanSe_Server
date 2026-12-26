package com.valanse.valanse.service.PushService;

import org.junit.jupiter.api.Test;

import java.time.ZoneId;
import java.time.ZonedDateTime;

import static org.assertj.core.api.Assertions.assertThat;

class QuietHoursTest {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");

    private static ZonedDateTime kst(int day, int hour, int minute) {
        return ZonedDateTime.of(2026, 12, day, hour, minute, 0, 0, KST);
    }

    @Test
    void 아침_7시59분은_8시로_8시는_그대로() {
        assertThat(QuietHours.adjust(kst(13, 7, 59))).isEqualTo(kst(13, 8, 0));
        assertThat(QuietHours.adjust(kst(13, 8, 0))).isEqualTo(kst(13, 8, 0));
    }

    @Test
    void 낮_시간은_그대로_21시_이후는_다음날_8시() {
        assertThat(QuietHours.adjust(kst(13, 20, 59))).isEqualTo(kst(13, 20, 59));
        assertThat(QuietHours.adjust(kst(13, 21, 0))).isEqualTo(kst(14, 8, 0));
        assertThat(QuietHours.adjust(kst(13, 23, 30))).isEqualTo(kst(14, 8, 0));
        assertThat(QuietHours.adjust(kst(13, 0, 0))).isEqualTo(kst(13, 8, 0));
    }

    @Test
    void 발송은_20시59분부터_8시전까지_막는다() {
        assertThat(QuietHours.blocksDispatch(kst(13, 20, 58))).isFalse();
        assertThat(QuietHours.blocksDispatch(kst(13, 20, 59))).isTrue();
        assertThat(QuietHours.blocksDispatch(kst(13, 23, 0))).isTrue();
        assertThat(QuietHours.blocksDispatch(kst(13, 7, 59))).isTrue();
        assertThat(QuietHours.blocksDispatch(kst(13, 8, 0))).isFalse();
    }

    @Test
    void 다음_발송_가능시각은_다음_8시() {
        assertThat(QuietHours.nextOpen(kst(13, 20, 59))).isEqualTo(kst(14, 8, 0));
        assertThat(QuietHours.nextOpen(kst(13, 2, 0))).isEqualTo(kst(13, 8, 0));
    }
}
