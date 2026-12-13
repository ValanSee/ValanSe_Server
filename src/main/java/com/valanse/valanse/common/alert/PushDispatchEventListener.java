package com.valanse.valanse.common.alert;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

/**
 * 푸시 발송 연속 실패 이벤트를 받아 Discord 로 비동기 전송하는 리스너입니다.
 */
@Component
@ConditionalOnProperty(prefix = "alert.discord", name = "enabled", havingValue = "true")
public class PushDispatchEventListener {

    private static final Logger log = LoggerFactory.getLogger(PushDispatchEventListener.class);

    private final DiscordWebhookClient webhookClient;

    public PushDispatchEventListener(DiscordWebhookClient webhookClient) {
        this.webhookClient = webhookClient;
    }

    @Async(DiscordAlertConfiguration.ALERT_EXECUTOR)
    @EventListener
    public void onPushDispatch(PushDispatchEvent event) {
        try {
            webhookClient.send(event);
        } catch (Exception exception) {
            log.error("Failed to send Discord push dispatch alert. failureType={}",
                    exception.getClass().getSimpleName());
        }
    }
}
