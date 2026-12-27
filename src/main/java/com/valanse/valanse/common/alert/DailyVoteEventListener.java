package com.valanse.valanse.common.alert;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

import java.time.Duration;

@Component
@ConditionalOnProperty(prefix = "alert.discord", name = "enabled", havingValue = "true")
public class DailyVoteEventListener {

    private static final Logger log = LoggerFactory.getLogger(DailyVoteEventListener.class);
    // 날짜별 글감이 생길 때까지 매시간 안전망이 같은 날짜를 계속 재시도하므로, NO_CANDIDATE는
    // 하루 한 번만 보내도록 날짜 단위로 억제한다. 다음 날짜가 오면 키가 달라져 다시 보낸다.
    private static final Duration NO_CANDIDATE_DEDUPE_WINDOW = Duration.ofHours(25);

    private final DiscordWebhookClient webhookClient;
    private final DiscordAlertDeduplicator deduplicator;

    public DailyVoteEventListener(DiscordWebhookClient webhookClient, DiscordAlertDeduplicator deduplicator) {
        this.webhookClient = webhookClient;
        this.deduplicator = deduplicator;
    }

    @Async(DiscordAlertConfiguration.ALERT_EXECUTOR)
    @EventListener
    public void onDailyVote(DailyVoteEvent event) {
        if (event.type() == DailyVoteEvent.Type.NO_CANDIDATE
                && !deduplicator.shouldSend("daily-vote:no-candidate:" + event.date(), NO_CANDIDATE_DEDUPE_WINDOW)) {
            return;
        }
        try {
            webhookClient.send(event);
        } catch (Exception exception) {
            // RestClient 예외에는 토큰이 포함된 웹훅 URL이 들어갈 수 있으므로 예외 본문은 기록하지 않습니다.
            log.error(
                    "Failed to send Discord daily vote alert. type={}, date={}, failureType={}",
                    event.type(),
                    event.date(),
                    exception.getClass().getSimpleName()
            );
        }
    }
}
