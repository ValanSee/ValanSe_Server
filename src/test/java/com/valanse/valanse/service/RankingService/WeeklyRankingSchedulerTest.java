package com.valanse.valanse.service.RankingService;

import com.valanse.valanse.common.alert.WeeklyRankingEvent;
import com.valanse.valanse.common.config.WeeklyRankingProperties;
import com.valanse.valanse.domain.WeeklyRankingResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class WeeklyRankingSchedulerTest {

    // KST 2026-12-09(수) 10:00 → 이번 주 2026-12-07, 지난주 2026-11-30
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-09T01:00:00Z"), ZoneId.of("Asia/Seoul"));
    private static final LocalDate LAST_WEEK_START = LocalDate.of(2026, 11, 30);

    @Mock private WeeklyRankingSettlementService settlementService;
    @Mock private ApplicationEventPublisher eventPublisher;

    private WeeklyRankingProperties properties;
    private WeeklyRankingScheduler scheduler;

    @BeforeEach
    void setUp() {
        properties = new WeeklyRankingProperties();
        scheduler = new WeeklyRankingScheduler(
                settlementService, new WeeklyRankingCalculator(CLOCK), properties, eventPublisher, CLOCK);
    }

    @Test
    @DisplayName("enabled가 false면 아무것도 하지 않는다")
    void enabled가_false면_아무것도_안한다() {
        properties.setEnabled(false);

        scheduler.settleLastWeek();
        scheduler.hourlySafetyNet();

        verifyNoInteractions(settlementService, eventPublisher);
    }

    @Test
    @DisplayName("안전망은_지난주만_본다")
    void 안전망은_지난주만_본다() {
        when(settlementService.settle(LAST_WEEK_START)).thenReturn(Optional.empty());

        scheduler.hourlySafetyNet();

        verify(settlementService).settle(LAST_WEEK_START);
        verifyNoMoreInteractions(settlementService);
        verify(eventPublisher, never()).publishEvent(any(Object.class));
    }

    @Test
    @DisplayName("월요일 정산이 끝나면 SETTLED 를 발행한다")
    void 정산이_끝나면_SETTLED를_발행한다() {
        when(settlementService.settle(LAST_WEEK_START)).thenReturn(Optional.of(List.of(
                result(1, "일등", 120L, 100),
                result(2, "이등", 80L, 50))));

        scheduler.settleLastWeek();

        WeeklyRankingEvent event = captureSingleEvent();
        assertThat(event.type()).isEqualTo(WeeklyRankingEvent.Type.SETTLED);
        assertThat(event.weekStart()).isEqualTo(LAST_WEEK_START);
        assertThat(event.detail()).contains("1위 일등").contains("120P").contains("보상 100P")
                .contains("2위 이등").contains("보상 50P");
    }

    @Test
    @DisplayName("활동자가 없으면 SETTLED 에 활동자 없음을 적는다")
    void 활동자가_없으면_활동자_없음() {
        when(settlementService.settle(LAST_WEEK_START)).thenReturn(Optional.of(List.of()));

        scheduler.hourlySafetyNet();

        WeeklyRankingEvent event = captureSingleEvent();
        assertThat(event.type()).isEqualTo(WeeklyRankingEvent.Type.SETTLED);
        assertThat(event.detail()).isEqualTo("활동자 없음");
    }

    @Test
    @DisplayName("정산이 실패하면 예외를 삼키고 FAILED 를 발행한다")
    void 정산이_실패하면_FAILED를_발행한다() {
        when(settlementService.settle(LAST_WEEK_START)).thenThrow(new IllegalStateException("boom"));

        scheduler.settleLastWeek();

        WeeklyRankingEvent event = captureSingleEvent();
        assertThat(event.type()).isEqualTo(WeeklyRankingEvent.Type.FAILED);
        assertThat(event.weekStart()).isEqualTo(LAST_WEEK_START);
        assertThat(event.detail()).contains("IllegalStateException").contains("boom");
    }

    private WeeklyRankingEvent captureSingleEvent() {
        ArgumentCaptor<Object> captor = ArgumentCaptor.forClass(Object.class);
        verify(eventPublisher, times(1)).publishEvent(captor.capture());
        return (WeeklyRankingEvent) captor.getValue();
    }

    private WeeklyRankingResult result(int ranking, String nickname, long points, int rewardPoint) {
        return WeeklyRankingResult.builder()
                .weekStart(LAST_WEEK_START).ranking(ranking).nicknameSnapshot(nickname)
                .points(points).rewardPoint(rewardPoint).build();
    }
}
