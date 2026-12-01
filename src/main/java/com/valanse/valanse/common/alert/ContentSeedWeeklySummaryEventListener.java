package com.valanse.valanse.common.alert;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

/**
 * 주간 계획 생성기가 발행한 지난 주차 요약을 Discord로 보냅니다(SPEC-CONTENT-361 D6 step 3).
 * 발송 실패는 로그만 남기고 넘어갑니다 - 재시도하지 않는 "쏘고 끝"이며, 알림 실패가 계획 생성을 막아선 안 됩니다.
 */
@Component
@ConditionalOnProperty(prefix = "alert.discord", name = "enabled", havingValue = "true")
public class ContentSeedWeeklySummaryEventListener {

    private static final Logger log = LoggerFactory.getLogger(ContentSeedWeeklySummaryEventListener.class);

    private final DiscordWebhookClient webhookClient;

    public ContentSeedWeeklySummaryEventListener(DiscordWebhookClient webhookClient) {
        this.webhookClient = webhookClient;
    }

    @Async(DiscordAlertConfiguration.ALERT_EXECUTOR)
    @EventListener
    public void onContentSeedWeeklySummary(ContentSeedWeeklySummaryEvent event) {
        try {
            webhookClient.send(event);
        } catch (Exception exception) {
            // RestClient 예외에는 토큰이 포함된 웹훅 URL이 들어갈 수 있으므로 예외 본문은 기록하지 않습니다.
            log.error(
                    "Failed to send Discord content seed weekly summary. weekStart={}, failureType={}",
                    event.weekStart(),
                    exception.getClass().getSimpleName()
            );
        }
    }
}
