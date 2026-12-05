package com.valanse.valanse.common.alert;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

/**
 * 주간 랭킹 정산 이벤트를 받아 Discord 로 비동기 전송하는 리스너입니다.
 */
@Component
@ConditionalOnProperty(prefix = "alert.discord", name = "enabled", havingValue = "true")
public class WeeklyRankingEventListener {

    private static final Logger log = LoggerFactory.getLogger(WeeklyRankingEventListener.class);

    private final DiscordWebhookClient webhookClient;

    public WeeklyRankingEventListener(DiscordWebhookClient webhookClient) {
        this.webhookClient = webhookClient;
    }

    @Async(DiscordAlertConfiguration.ALERT_EXECUTOR)
    @EventListener
    public void onWeeklyRanking(WeeklyRankingEvent event) {
        try {
            webhookClient.send(event);
        } catch (Exception exception) {
            // RestClient 예외에는 토큰이 포함된 웹훅 URL이 들어갈 수 있으므로 예외 본문은 기록하지 않습니다.
            log.error(
                    "Failed to send Discord weekly ranking alert. type={}, weekStart={}, failureType={}",
                    event.type(),
                    event.weekStart(),
                    exception.getClass().getSimpleName()
            );
        }
    }
}
