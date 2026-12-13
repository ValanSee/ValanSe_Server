package com.valanse.valanse.service.PushService;

import com.valanse.valanse.common.alert.PushDispatchEvent;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PushSendSchedulerTest {

    private final PushDispatchService dispatchService = mock(PushDispatchService.class);
    private final ApplicationEventPublisher publisher = mock(ApplicationEventPublisher.class);
    private final PushSendScheduler scheduler = new PushSendScheduler(dispatchService, publisher);

    @Test
    void 연속_3회_실패하면_알림_이벤트를_한_번_발행한다() {
        when(dispatchService.dispatchDue()).thenThrow(new IllegalStateException("db down"));

        scheduler.dispatch();
        scheduler.dispatch();
        verify(publisher, never()).publishEvent(any(PushDispatchEvent.class));
        scheduler.dispatch();
        verify(publisher, times(1)).publishEvent(any(PushDispatchEvent.class));
        scheduler.dispatch();
        verify(publisher, times(1)).publishEvent(any(PushDispatchEvent.class));
    }

    @Test
    void 성공하면_연속_실패_횟수가_초기화된다() {
        when(dispatchService.dispatchDue())
                .thenThrow(new IllegalStateException("x"))
                .thenThrow(new IllegalStateException("x"))
                .thenReturn(new PushDispatchService.DispatchResult(1, 1))
                .thenThrow(new IllegalStateException("x"))
                .thenThrow(new IllegalStateException("x"));

        for (int i = 0; i < 5; i++) {
            scheduler.dispatch();
        }

        verify(publisher, never()).publishEvent(any(PushDispatchEvent.class));
    }

    @Test
    void FCM_발송이_연속_3회_모두_실패하면_알림_이벤트를_발행한다() {
        when(dispatchService.dispatchDue()).thenReturn(new PushDispatchService.DispatchResult(2, 0));

        scheduler.dispatch();
        scheduler.dispatch();
        verify(publisher, never()).publishEvent(any(PushDispatchEvent.class));
        scheduler.dispatch();
        verify(publisher, times(1)).publishEvent(any(PushDispatchEvent.class));
        scheduler.dispatch();
        verify(publisher, times(1)).publishEvent(any(PushDispatchEvent.class));
    }

    @Test
    void 보낼_행이_없는_실행은_연속_실패_횟수를_바꾸지_않는다() {
        when(dispatchService.dispatchDue())
                .thenReturn(new PushDispatchService.DispatchResult(1, 0))
                .thenReturn(new PushDispatchService.DispatchResult(1, 0))
                .thenReturn(new PushDispatchService.DispatchResult(0, 0))
                .thenReturn(new PushDispatchService.DispatchResult(1, 0));

        for (int i = 0; i < 4; i++) {
            scheduler.dispatch();
        }

        verify(publisher, times(1)).publishEvent(any(PushDispatchEvent.class));
    }

    @Test
    void 일부라도_성공하면_연속_실패_횟수가_초기화된다() {
        when(dispatchService.dispatchDue())
                .thenReturn(new PushDispatchService.DispatchResult(1, 0))
                .thenReturn(new PushDispatchService.DispatchResult(1, 0))
                .thenReturn(new PushDispatchService.DispatchResult(3, 1))
                .thenReturn(new PushDispatchService.DispatchResult(1, 0))
                .thenReturn(new PushDispatchService.DispatchResult(1, 0));

        for (int i = 0; i < 5; i++) {
            scheduler.dispatch();
        }

        verify(publisher, never()).publishEvent(any(PushDispatchEvent.class));
    }
}
