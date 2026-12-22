package com.valanse.valanse.controller;

import com.valanse.valanse.service.ContentSeedService.ContentSeedOrchestrator;
import com.valanse.valanse.service.ContentSeedService.ContentSeedScheduler;
import com.valanse.valanse.service.ContentSeedService.ContentSeedWeeklyPlanner;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

// PR4-2의 핵심 규칙("자동 스케줄과 같은 이름의 LockProvider 락을 직접 획득") 이
// 실제로 자동 스케줄(@SchedulerLock 애노테이션 방식)과 관리자 수동 실행(직접 LockProvider
// 호출 방식)이 같은 DB 락 행을 두고 경쟁하는지 검증한다. 두 경로가 서로 다른 락 획득
// 메커니즘을 쓰기 때문에, 이름만 같다고 실제로 상호 배제가 되는지는 별도로 확인해야 한다.
// 두 @Test 메서드가 각각 스케줄러를 비동기로 띄워 같은 ShedLock 행을 두고 경쟁시키므로,
// 하나의 ApplicationContext(스케줄러 빈, 락 상태 포함)를 공유하면 앞선 테스트의 실행
// 흔적이 뒤 테스트로 새어나가 두 번째 테스트가 항상 타임아웃한다(재현 확인됨). 테스트마다
// 컨텍스트를 새로 띄워 완전히 격리한다.
@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(properties = {"content-seed.enabled=true", "anthropic.api-key=test-key"})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class ContentSeedAdminSchedulerLockIntegrationTest {
    @Autowired private ContentSeedScheduler scheduler;
    @Autowired private ContentSeedAdminController adminController;
    @Autowired private JdbcTemplate jdbcTemplate;
    // 관리자 수동 실행 경로가 락을 못 잡아 409로 끝나는지만 보므로 오케스트레이터는 호출되지 않지만,
    // 락 획득에 성공해 실제 AI 호출로 번지는 일이 없도록 목으로 대체해 둔다.
    @MockitoBean private ContentSeedOrchestrator orchestrator;
    @MockitoBean private ContentSeedWeeklyPlanner weeklyPlanner;

    @BeforeEach
    void createLockTable() {
        jdbcTemplate.execute("""
                create table if not exists shedlock (
                    name varchar(64) not null primary key,
                    lock_until timestamp(3) not null,
                    locked_at timestamp(3) not null,
                    locked_by varchar(255) not null
                )
                """);
        jdbcTemplate.update("delete from shedlock");
    }

    @Test
    void 자동_스케줄이_실행_중이면_관리자_수동_실행은_409를_반환한다() throws Exception {
        CountDownLatch schedulerStarted = new CountDownLatch(1);
        CountDownLatch releaseScheduler = new CountDownLatch(1);
        blockWeeklyPlanner(schedulerStarted, releaseScheduler);

        CompletableFuture<Void> schedulerRun = CompletableFuture.runAsync(scheduler::run);
        assertThat(schedulerStarted.await(15, TimeUnit.SECONDS)).isTrue();

        ResponseEntity<Map<String, Object>> response = adminController.run();
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        releaseScheduler.countDown();
        schedulerRun.get(15, TimeUnit.SECONDS);
    }

    // 이슈 #322 "중복 실행 방지" 요구사항: 주간 자동 콘텐츠 생성이 실행 중일 때
    // 관리자 댓글 전용 수동 실행(/admin/content-seed/comments/run)도 같은 락을 두고
    // 경쟁해 409를 반환해야 한다.
    @Test
    void 자동_스케줄이_실행_중이면_관리자_댓글_전용_수동_실행은_409를_반환한다() throws Exception {
        CountDownLatch schedulerStarted = new CountDownLatch(1);
        CountDownLatch releaseScheduler = new CountDownLatch(1);
        blockWeeklyPlanner(schedulerStarted, releaseScheduler);

        CompletableFuture<Void> schedulerRun = CompletableFuture.runAsync(scheduler::run);
        assertThat(schedulerStarted.await(15, TimeUnit.SECONDS)).isTrue();

        ResponseEntity<Map<String, Object>> response = adminController.runComments();
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        releaseScheduler.countDown();
        schedulerRun.get(15, TimeUnit.SECONDS);
    }

    // M3(plan.md D6)에서 자동 스케줄 cron 자리의 작업이 "배치 전체 생성"에서 "주간 실행 계획
    // 생성"으로 바뀌었으므로, 락을 점유한 채 붙잡아 둘 대상도 오케스트레이터가 아니라 계획 생성기다.
    // 검증 대상(두 락 획득 메커니즘이 같은 DB 락 행을 두고 상호 배제되는지)은 그대로다.
    private void blockWeeklyPlanner(CountDownLatch started, CountDownLatch release) {
        doAnswer(invocation -> {
            started.countDown();
            assertThat(release.await(15, TimeUnit.SECONDS)).isTrue();
            return null;
        }).when(weeklyPlanner).plan(any(LocalDateTime.class));
    }
}
