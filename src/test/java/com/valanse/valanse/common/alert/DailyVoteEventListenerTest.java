package com.valanse.valanse.common.alert;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Duration;
import java.time.LocalDate;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DailyVoteEventListenerTest {

    private static final LocalDate DATE = LocalDate.of(2026, 12, 27);

    @Mock private DiscordWebhookClient webhookClient;
    @Mock private DiscordAlertDeduplicator deduplicator;

    private DailyVoteEventListener listener;

    @BeforeEach
    void setUp() {
        listener = new DailyVoteEventListener(webhookClient, deduplicator);
    }

    @Test
    @DisplayName("같은 날짜의 NO_CANDIDATE가 이미 발송됐으면 다시 보내지 않는다")
    void NO_CANDIDATE가_중복이면_발송하지_않는다() {
        when(deduplicator.shouldSend(eq("daily-vote:no-candidate:" + DATE), any(Duration.class))).thenReturn(false);

        listener.onDailyVote(DailyVoteEvent.noCandidate(DATE));

        verify(webhookClient, never()).send(any(DailyVoteEvent.class));
    }

    @Test
    @DisplayName("같은 날짜의 NO_CANDIDATE가 처음이면 발송한다")
    void NO_CANDIDATE가_처음이면_발송한다() {
        when(deduplicator.shouldSend(anyString(), any(Duration.class))).thenReturn(true);

        DailyVoteEvent event = DailyVoteEvent.noCandidate(DATE);
        listener.onDailyVote(event);

        verify(webhookClient).send(event);
    }

    @Test
    @DisplayName("NO_CANDIDATE가 아닌 이벤트는 중복 억제 없이 항상 발송한다")
    void NO_CANDIDATE가_아니면_중복억제_없이_발송한다() {
        DailyVoteEvent event = DailyVoteEvent.selected(DATE, 10L, "질문", "AUTO");

        listener.onDailyVote(event);

        verify(webhookClient).send(event);
        verify(deduplicator, never()).shouldSend(anyString(), any(Duration.class));
    }
}
