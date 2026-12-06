package com.valanse.valanse.service.RankingService;

import com.valanse.valanse.common.alert.WeeklyRankingEvent;
import com.valanse.valanse.common.config.WeeklyRankingProperties;
import com.valanse.valanse.domain.WeeklyRankingResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 월요일 00:05(KST)에 지난주 주간 랭킹을 정산하고, 매시 안전망으로 지난주가 미정산이면 다시 정산하는 스케줄러 코드입니다.
 * 정산·안전망 모두 지난주 한 주만 보며, 과거 주는 소급하지 않습니다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class WeeklyRankingScheduler {

    public static final String SETTLE_LOCK_NAME = "weeklyRankingSettle";

    private final WeeklyRankingSettlementService settlementService;
    private final WeeklyRankingCalculator calculator;
    private final WeeklyRankingProperties properties;
    private final ApplicationEventPublisher eventPublisher;
    private final Clock clock;

    @Scheduled(cron = "${weekly-ranking.settle-cron:0 5 0 * * MON}", zone = "${weekly-ranking.zone:Asia/Seoul}")
    @SchedulerLock(name = SETTLE_LOCK_NAME, lockAtMostFor = "PT30M")
    public void settleLastWeek() {
        if (!properties.isEnabled()) return;
        settleLastWeekAndNotify();
    }

    // 월요일 잡이 실패하거나 누락돼도 매시 복구한다.
    // 월요일 정산과 같은 락을 써서, 월요일 잡이 길어져도 같은 주를 동시에 정산(보상 이중 지급)하지 않게 한다.
    @Scheduled(cron = "${weekly-ranking.safety-cron:0 10 * * * *}", zone = "${weekly-ranking.zone:Asia/Seoul}")
    @SchedulerLock(name = SETTLE_LOCK_NAME, lockAtMostFor = "PT30M")
    public void hourlySafetyNet() {
        if (!properties.isEnabled()) return;
        settleLastWeekAndNotify();
    }

    // 이미 정산된 주면 settle 이 빈 값을 돌려주므로 알림 없이 끝난다
    private void settleLastWeekAndNotify() {
        LocalDate lastWeekStart = calculator.range(LocalDate.now(clock).minusWeeks(1)).weekStart();
        try {
            settlementService.settle(lastWeekStart)
                    .ifPresent(results -> eventPublisher.publishEvent(
                            WeeklyRankingEvent.settled(lastWeekStart, settledDetail(results))));
        } catch (Exception exception) {
            log.error("주간 랭킹 정산 실패. weekStart={}", lastWeekStart, exception);
            eventPublisher.publishEvent(WeeklyRankingEvent.failed(
                    lastWeekStart, exception.getClass().getSimpleName() + ": " + exception.getMessage()));
        }
    }

    private String settledDetail(List<WeeklyRankingResult> results) {
        if (results.isEmpty()) {
            return "활동자 없음";
        }
        return results.stream()
                .map(result -> result.getRanking() + "위 " + result.getNicknameSnapshot()
                        + " · " + result.getPoints() + "P · 보상 " + result.getRewardPoint() + "P")
                .collect(Collectors.joining("\n"));
    }
}
