package com.valanse.valanse.service.PushService;

import com.valanse.valanse.common.alert.PushDispatchEvent;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * 30초마다 시각이 된 푸시를 발송합니다. 실행이 예외로 끝나거나 시도한 발송이 모두 실패한 실행이 연속 3회 이어지면
 * Discord 알림 이벤트를 한 번 발행합니다. 하나라도 성공하면 횟수를 초기화하고, 보낼 행이 없던 실행은 횟수를 바꾸지 않습니다.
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
        PushDispatchService.DispatchResult result;
        try {
            result = dispatchService.dispatchDue();
        } catch (Exception exception) {
            log.error("푸시 발송 실행 실패", exception);
            recordFailure(exception.getClass().getSimpleName() + ": " + exception.getMessage());
            return;
        }
        if (result.succeeded() > 0) {
            consecutiveFailures.set(0);
            log.info("푸시 발송 완료. attempted={}, sent={}", result.attempted(), result.succeeded());
        } else if (result.attempted() > 0) {
            // FCM 이 모두 실패를 돌려준 실행(키 만료·FCM 장애 등)도 실패로 센다
            recordFailure("FCM 발송 전부 실패. attempted=" + result.attempted());
        }
        // 보낼 행이 없던 실행(attempted == 0)은 연속 실패 횟수를 그대로 둔다
    }

    private void recordFailure(String detail) {
        int failures = consecutiveFailures.incrementAndGet();
        log.warn("푸시 발송 실패 누적. consecutiveFailures={}, detail={}", failures, detail);
        // 같은 장애로 30초마다 알림이 쏟아지지 않게 3회째에 한 번만 보낸다
        if (failures == ALERT_AFTER_CONSECUTIVE_FAILURES) {
            eventPublisher.publishEvent(new PushDispatchEvent(failures, detail));
        }
    }
}
