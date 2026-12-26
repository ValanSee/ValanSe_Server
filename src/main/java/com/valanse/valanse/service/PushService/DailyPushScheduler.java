package com.valanse.valanse.service.PushService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 매일 20시(KST)에 매일 알림을 대기열에 쌓습니다. 실제 발송 여부는 발송 스케줄러가 push.enabled 로 결정합니다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DailyPushScheduler {

    public static final String LOCK_NAME = "pushDaily";

    private final DailyPushService dailyPushService;

    @Scheduled(cron = "0 0 20 * * *", zone = "Asia/Seoul")
    @SchedulerLock(name = LOCK_NAME, lockAtMostFor = "PT10M")
    public void enqueue() {
        try {
            int queued = dailyPushService.enqueueToday();
            log.info("매일 푸시 대기열 적재 완료. queued={}", queued);
        } catch (Exception exception) {
            log.error("매일 푸시 대기열 적재 실패", exception);
        }
    }
}
