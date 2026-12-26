package com.valanse.valanse.service.ContentSeedService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

import java.time.LocalDateTime;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;

// PR4-1의 핵심 규칙(자동 스케줄이 전용 @SchedulerLock으로 중복 실행을 막는다)이
// 실제 DB 락으로도 지켜지는지 검증한다. SoftDeletePurgeSchedulerLockIntegrationTest와
// 동일한 방식(shedlock 테이블을 직접 만들고 두 인스턴스를 경쟁시킴)을 따른다.
//
// M3(plan.md D6)에서 이 cron 자리의 작업 내용이 "배치 전체 생성"에서 "주간 실행 계획 생성"으로
// 바뀌었으므로 경쟁 대상 협력자도 계획 생성기로 바뀐다. 락 이름(contentSeedRun)은 그대로이며,
// 관리자 수동 실행과 상호 배제되는 성질도 그대로다.
@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(properties = "content-seed.enabled=true")
class ContentSeedSchedulerLockIntegrationTest {
    @Autowired private ContentSeedScheduler scheduler;
    @Autowired private JdbcTemplate jdbcTemplate;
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
    void 두_인스턴스가_같은_락을_두고_경쟁하면_한_번만_실행된다() throws Exception {
        CountDownLatch firstExecutionStarted = new CountDownLatch(1);
        CountDownLatch releaseFirstExecution = new CountDownLatch(1);
        doAnswer(invocation -> {
            firstExecutionStarted.countDown();
            assertThat(releaseFirstExecution.await(15, TimeUnit.SECONDS)).isTrue();
            return null;
        }).when(weeklyPlanner).plan(any(LocalDateTime.class));

        CompletableFuture<Void> first = CompletableFuture.runAsync(scheduler::run);
        assertThat(firstExecutionStarted.await(15, TimeUnit.SECONDS)).isTrue();

        CompletableFuture<Void> competing = CompletableFuture.runAsync(scheduler::run);
        competing.get(15, TimeUnit.SECONDS);
        releaseFirstExecution.countDown();
        first.get(15, TimeUnit.SECONDS);

        verify(weeklyPlanner).plan(any(LocalDateTime.class));
    }
}
