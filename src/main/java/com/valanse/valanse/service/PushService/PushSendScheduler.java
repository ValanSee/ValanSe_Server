package com.valanse.valanse.service.PushService;

import com.valanse.valanse.common.alert.PushDispatchEvent;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * 30초마다 시각이 된 푸시를 발송합니다. 연속 3회 실행이 예외로 끝나면 Discord 알림 이벤트를 한 번 발행합니다.
 * (push.enabled=false 면 PushDispatchService 가 아무것도 하지 않습니다.)
 */
@Slf4j
@Component
public class PushSendScheduler {

    public static final String LOCK_NAME = "pushSend";
    static final int ALERT_AFTER_CONSECUTIVE_FAILURES = 3;

    private final PushDispatchService dispatchService;
    private final ApplicationEventPublisher eventPublisher;
    private final AtomicInteger consecutiveFailures = new AtomicInteger();

    public PushSendScheduler(PushDispatchService dispatchService, ApplicationEventPublisher eventPublisher) {
        this.dispatchService = dispatchService;
        this.eventPublisher = eventPublisher;
    }

    @Scheduled(cron = "*/30 * * * * *", zone = "Asia/Seoul")
    @SchedulerLock(name = LOCK_NAME, lockAtMostFor = "PT5M")
    public void dispatch() {
        try {
            int sent = dispatchService.dispatchDue();
            consecutiveFailures.set(0);
            if (sent > 0) {
                log.info("푸시 발송 완료. sent={}", sent);
            }
        } catch (Exception exception) {
            int failures = consecutiveFailures.incrementAndGet();
            log.error("푸시 발송 실행 실패. consecutiveFailures={}", failures, exception);
            // 같은 장애로 30초마다 알림이 쏟아지지 않게 3회째에 한 번만 보낸다
            if (failures == ALERT_AFTER_CONSECUTIVE_FAILURES) {
                eventPublisher.publishEvent(new PushDispatchEvent(failures,
                        exception.getClass().getSimpleName() + ": " + exception.getMessage()));
            }
        }
    }
}
