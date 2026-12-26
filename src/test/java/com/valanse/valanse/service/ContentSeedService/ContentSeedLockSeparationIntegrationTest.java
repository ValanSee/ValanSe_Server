package com.valanse.valanse.service.ContentSeedService;

import com.valanse.valanse.domain.ContentSeedExecution;
import com.valanse.valanse.domain.enums.ContentSeedExecutionStatus;
import com.valanse.valanse.domain.enums.ContentSeedExecutionType;
import com.valanse.valanse.repository.ContentSeedExecutionRepository;
import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.core.SimpleLock;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;

/**
 * 디스패처 전용 락이 관리자 수동 실행 락과 실제로 서로를 차단하지 않는지 검증합니다
 * (SPEC-CONTENT-361 M6 — AC-009 락 분리).
 *
 * <p>M2 의 {@code ContentSeedDispatcherTest} 는 애노테이션의 락 이름과 타임아웃을 리플렉션으로 확인한다.
 * 이름이 다른 것만으로는 부족하다 — 두 경로가 서로 다른 락 획득 메커니즘(@SchedulerLock 애노테이션 vs
 * LockProvider 직접 호출)을 쓰므로, 같은 DB 락 테이블 위에서 정말 독립적인지는 따로 봐야 한다.
 * 그래서 수동 실행 락을 실제로 점유한 채 디스패처 틱(@SchedulerLock 프록시를 지나는 진짜 진입점)을 돌린다.
 *
 * <p>cron 은 이 테스트가 도는 동안 자동 발화하지 않도록 먼 미래로 바꿔 둔다 — 스케줄러가 끼어들면
 * 어느 틱이 그 행을 집었는지 단정할 수 없다.
 */
@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(properties = {
        "content-seed.enabled=true",
        "content-seed.cron=0 0 4 1 1 *",
        "content-seed.dispatch-cron=0 0 4 1 1 *",
        "anthropic.api-key=test-key"
})
class ContentSeedLockSeparationIntegrationTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    @Autowired private ContentSeedDispatcher dispatcher;
    @Autowired private ContentSeedExecutionRepository executionRepository;
    @Autowired private LockProvider lockProvider;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private PlatformTransactionManager transactionManager;

    // 디스패처가 틱을 돌렸는지만 보면 되므로 생성 단계는 목으로 대체한다 — 실제 Claude 호출을 막는 역할도 한다.
    @MockitoBean private ContentSeedSingleItemGenerator singleItemGenerator;

    @BeforeEach
    void prepareLockTableAndRows() {
        jdbcTemplate.execute("""
                create table if not exists shedlock (
                    name varchar(64) not null primary key,
                    lock_until timestamp(3) not null,
                    locked_at timestamp(3) not null,
                    locked_by varchar(255) not null
                )
                """);
        jdbcTemplate.update("delete from shedlock");
        inTransaction(() -> {
            executionRepository.deleteAllInBatch();
            return null;
        });
    }

    @AfterEach
    void cleanUp() {
        jdbcTemplate.update("delete from shedlock");
        inTransaction(() -> {
            executionRepository.deleteAllInBatch();
            return null;
        });
    }

    @Test
    @DisplayName("수동 실행 락을 점유한 동안에도 디스패처 틱이 돌아 밀린 건을 처리한다 (AC-009 락 분리)")
    void dispatcherTick_RunsWhileManualRunLockIsHeld() {
        ContentSeedExecution due = saveDueRow();
        SimpleLock manualRunLock = acquire(ContentSeedScheduler.LOCK_NAME, Duration.ofHours(2))
                .orElseThrow(() -> new AssertionError("수동 실행 락을 잡지 못했습니다."));
        try {
            assertThat(acquire(ContentSeedScheduler.LOCK_NAME, Duration.ofHours(2)))
                    .as("같은 이름 재획득이 성공하면 이 테스트의 전제(상호 배제가 실제로 성립)가 깨진다")
                    .isEmpty();

            dispatcher.dispatch();

            verify(singleItemGenerator).run(any(), any());
            assertThat(executionRepository.findById(due.getId()).orElseThrow().getStatus())
                    .as("수동 실행 락이 디스패처를 굶기면 예약 건이 PENDING 으로 남는다")
                    .isEqualTo(ContentSeedExecutionStatus.RUNNING);
            assertThat(lockNames())
                    .as("디스패처가 수동 실행과 같은 락 행을 쓰면 두 이름이 함께 보이지 않는다")
                    .contains(ContentSeedScheduler.LOCK_NAME, ContentSeedDispatcher.LOCK_NAME);
        } finally {
            manualRunLock.unlock();
        }
    }

    private Optional<SimpleLock> acquire(String name, Duration lockAtMostFor) {
        return lockProvider.lock(new LockConfiguration(Instant.now(), name, lockAtMostFor, Duration.ZERO));
    }

    private List<String> lockNames() {
        return jdbcTemplate.queryForList("select name from shedlock", String.class);
    }

    /** 현재 주차에 속하고 예약 시각이 이미 지난 PENDING 행. 실제 시계로 도는 테스트이므로 주차도 현재 기준으로 잡는다. */
    private ContentSeedExecution saveDueRow() {
        LocalDate weekStart = LocalDate.now(SEOUL).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        return inTransaction(() -> executionRepository.saveAndFlush(ContentSeedExecution.builder()
                .weekStart(weekStart)
                .executionType(ContentSeedExecutionType.POST)
                .scheduledAt(LocalDateTime.now(SEOUL).minusHours(1))
                .botMemberId(1L)
                .status(ContentSeedExecutionStatus.PENDING)
                .attemptCount(0)
                .build()));
    }

    private <T> T inTransaction(Supplier<T> supplier) {
        return new TransactionTemplate(transactionManager).execute(status -> supplier.get());
    }
}
