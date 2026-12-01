package com.valanse.valanse.service.ContentSeedService;

import com.valanse.valanse.common.config.ContentSeedProperties;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDateTime;

// 매주 그 주의 콘텐츠 시드 실행 계획을 깔아 두는 스케줄러.
//
// M3(plan.md D6): 이 cron 자리는 더 이상 배치 전체를 그 자리에서 생성하지 않고, 주간 실행 계획
// 20행(게시글 5 + 댓글 15)만 저장한다. 실제 콘텐츠는 각 행의 예약 시각이 지나면
// ContentSeedDispatcher가 한 틱에 1건씩 집어 생성한다. 관리자 수동 전체 실행은 여전히
// ContentSeedRunner.runAndNotify를 직접 호출하므로 즉시 실행 동작이 그대로 유지된다.
//
// LOCK_NAME은 관리자 수동 실행(PR4-2)이 같은 이름으로 LockProvider 락을 직접 획득할 때도
// 사용해, 계획 생성과 수동 실행이 동시에 겹치지 않도록 한다 - 계획 생성은 주 1회 무거운
// 작업이므로 수동 실행과 상호 배제되는 게 맞다. 1분 간격 디스패처만 전용 락을 쓴다(D5).
@Component
@RequiredArgsConstructor
public class ContentSeedScheduler {

    public static final String LOCK_NAME = "contentSeedRun";

    private final ContentSeedWeeklyPlanner weeklyPlanner;
    private final ContentSeedProperties properties;
    private final Clock clock;

    @Scheduled(cron = "${content-seed.cron:0 0 4 * * MON}", zone = "${content-seed.zone:Asia/Seoul}")
    @SchedulerLock(
            name = LOCK_NAME,
            lockAtMostFor = "${content-seed.lock-at-most-for:PT2H}",
            lockAtLeastFor = "${content-seed.lock-at-least-for:PT0S}"
    )
    public void run() {
        if (!properties.isEnabled()) return;
        // 계획 생성 시각을 계획 생성기에 그대로 넘긴다 - 모든 예약 시각이 이 시각보다 미래여야 하므로
        // 계획 생성기가 시각을 스스로 다시 읽으면 기준이 어긋날 수 있다.
        weeklyPlanner.plan(LocalDateTime.now(clock));
    }
}
