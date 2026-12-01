package com.valanse.valanse.common.alert;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class ContentSeedWeeklySummaryEventListenerTest {

    @Test
    @DisplayName("주간 요약 이벤트를 Discord 클라이언트에 전달한다")
    void onContentSeedWeeklySummary_SendsWebhook() {
        DiscordWebhookClient client = mock(DiscordWebhookClient.class);
        ContentSeedWeeklySummaryEventListener listener = new ContentSeedWeeklySummaryEventListener(client);
        ContentSeedWeeklySummaryEvent event = summaryEvent();

        listener.onContentSeedWeeklySummary(event);

        verify(client).send(event);
    }

    // D6 step 3: 발송은 재시도 없는 "쏘고 끝"이므로 실패가 계획 생성 쪽으로 전파되면 안 된다.
    @Test
    @DisplayName("Discord 전송 실패가 이벤트 처리 밖으로 전파되지 않는다")
    void onContentSeedWeeklySummary_WhenWebhookFails_DoesNotPropagate() {
        DiscordWebhookClient client = mock(DiscordWebhookClient.class);
        ContentSeedWeeklySummaryEventListener listener = new ContentSeedWeeklySummaryEventListener(client);
        ContentSeedWeeklySummaryEvent event = summaryEvent();
        doThrow(new RuntimeException("discord unavailable")).when(client).send(event);

        assertThatCode(() -> listener.onContentSeedWeeklySummary(event)).doesNotThrowAnyException();
    }

    private ContentSeedWeeklySummaryEvent summaryEvent() {
        return new ContentSeedWeeklySummaryEvent(LocalDate.of(2026, 11, 30), 18L, 1L, 1L, 20L);
    }
}
