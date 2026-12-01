package com.valanse.valanse.service.ContentSeedService;

import com.valanse.valanse.common.config.ContentSeedProperties;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * M3(plan.md D6)에서 기존 cron 자리가 "그 자리에서 배치 전체 생성"에서 "그 주 실행 계획만 깔기"로 바뀌었습니다.
 * 따라서 이 테스트의 검증 대상도 {@code runner.runAndNotify("SCHEDULED")} 가 아니라 계획 생성기 호출입니다 -
 * 전자는 관리자 수동 전체 실행 경로가 계속 직접 호출하므로 그대로 살아 있습니다(AC-015).
 */
class ContentSeedSchedulerTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final LocalDateTime MONDAY_0400 = LocalDateTime.of(2026, 12, 7, 4, 0);

    private Clock fixedAtMonday0400() {
        return Clock.fixed(MONDAY_0400.atZone(SEOUL).toInstant(), SEOUL);
    }

    @Test
    void enabled이면_그_주의_실행_계획을_생성한다() {
        ContentSeedWeeklyPlanner planner = mock(ContentSeedWeeklyPlanner.class);
        ContentSeedProperties properties = new ContentSeedProperties();
        properties.setEnabled(true);
        ContentSeedScheduler scheduler = new ContentSeedScheduler(planner, properties, fixedAtMonday0400());

        scheduler.run();

        verify(planner).plan(MONDAY_0400);
    }

    @Test
    void disabled이면_아무것도_실행하지_않는다() {
        ContentSeedWeeklyPlanner planner = mock(ContentSeedWeeklyPlanner.class);
        ContentSeedProperties properties = new ContentSeedProperties();
        properties.setEnabled(false);
        ContentSeedScheduler scheduler = new ContentSeedScheduler(
                planner, properties, Clock.fixed(Instant.EPOCH, SEOUL));

        scheduler.run();

        verifyNoInteractions(planner);
    }

    // 계획 생성 시각은 주입된 Clock에서 읽는다 - 월요일 04:00 이외의 시각에 기동해도
    // 그 시각이 그대로 계획 생성기에 전달되어야 "모든 예약 시각이 생성 시각보다 미래"가 성립한다.
    @Test
    void 계획_생성_시각은_스케줄러의_Clock에서_읽는다() {
        ContentSeedWeeklyPlanner planner = mock(ContentSeedWeeklyPlanner.class);
        ContentSeedProperties properties = new ContentSeedProperties();
        properties.setEnabled(true);
        LocalDateTime wednesdayNoon = LocalDateTime.of(2026, 12, 9, 12, 0);
        ContentSeedScheduler scheduler = new ContentSeedScheduler(
                planner, properties, Clock.fixed(wednesdayNoon.atZone(SEOUL).toInstant(), SEOUL));

        scheduler.run();

        verify(planner).plan(wednesdayNoon);
    }
}
