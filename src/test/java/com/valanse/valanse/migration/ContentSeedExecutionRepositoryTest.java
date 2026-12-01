package com.valanse.valanse.migration;

import com.valanse.valanse.domain.ContentSeedExecution;
import com.valanse.valanse.domain.enums.ContentSeedExecutionStatus;
import com.valanse.valanse.domain.enums.ContentSeedExecutionType;
import com.valanse.valanse.repository.ContentSeedExecutionRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * ContentSeedExecution 리포지토리를 V19 가 적용된 실제 MySQL 스키마 위에서 검증한다
 * (SPEC-CONTENT-361 M1). 선점은 조건부 UPDATE 의 영향 행 수로만 판정한다.
 */
@SpringBootTest
@ActiveProfiles("test")
@Testcontainers
@Transactional
class ContentSeedExecutionRepositoryTest {

    private static final LocalDate WEEK_START = LocalDate.of(2026, 11, 30);

    @Container
    static final MySQLContainer<?> mysql = new MySQLContainer<>("mysql:8.0");

    @DynamicPropertySource
    static void mysqlProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", mysql::getJdbcUrl);
        registry.add("spring.datasource.username", mysql::getUsername);
        registry.add("spring.datasource.password", mysql::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "com.mysql.cj.jdbc.Driver");
        registry.add("spring.jpa.database-platform", () -> "org.hibernate.dialect.MySQLDialect");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        registry.add("spring.flyway.enabled", () -> "true");
    }

    @Autowired
    private ContentSeedExecutionRepository repository;

    @Test
    void 주차와_유형으로_실행_행을_예약_시각_순으로_조회한다() {
        ContentSeedExecution later = repository.save(pending(WEEK_START, ContentSeedExecutionType.POST,
                LocalDateTime.of(2026, 12, 3, 19, 0)));
        ContentSeedExecution earlier = repository.save(pending(WEEK_START, ContentSeedExecutionType.POST,
                LocalDateTime.of(2026, 12, 1, 9, 0)));
        repository.save(pending(WEEK_START, ContentSeedExecutionType.COMMENT,
                LocalDateTime.of(2026, 12, 2, 12, 0)));

        List<ContentSeedExecution> posts = repository
                .findByWeekStartAndExecutionTypeOrderByScheduledAtAsc(WEEK_START, ContentSeedExecutionType.POST);

        assertThat(posts).extracting(ContentSeedExecution::getId)
                .containsExactly(earlier.getId(), later.getId());
        assertThat(repository.findByWeekStartOrderByScheduledAtAsc(WEEK_START)).hasSize(3);
    }

    @Test
    void 이번_주_행이_있으면_멱등_판정이_참이고_없으면_거짓이다() {
        repository.save(pending(WEEK_START, ContentSeedExecutionType.POST,
                LocalDateTime.of(2026, 12, 1, 9, 0)));

        assertThat(repository.existsByWeekStart(WEEK_START)).isTrue();
        assertThat(repository.existsByWeekStart(WEEK_START.plusWeeks(1))).isFalse();
    }

    @Test
    void 신규_선점은_한_번만_성공하고_두_번째_시도는_영향_행이_0이다() {
        ContentSeedExecution execution = repository.save(pending(WEEK_START, ContentSeedExecutionType.POST,
                LocalDateTime.of(2026, 12, 1, 9, 0)));
        LocalDateTime now = LocalDateTime.of(2026, 12, 1, 9, 0, 30);

        assertThat(repository.claimPending(execution.getId(), "token-1", now)).isEqualTo(1);
        assertThat(repository.claimPending(execution.getId(), "token-2", now)).isZero();

        ContentSeedExecution claimed = repository.findById(execution.getId()).orElseThrow();
        assertThat(claimed.getStatus()).isEqualTo(ContentSeedExecutionStatus.RUNNING);
        assertThat(claimed.getClaimToken()).isEqualTo("token-1");
        assertThat(claimed.getClaimedAt()).isEqualTo(now);
        assertThat(claimed.getAttemptCount()).isEqualTo(1);
    }

    @Test
    void 타임아웃된_RUNNING_행만_새_토큰으로_재선점된다() {
        LocalDateTime now = LocalDateTime.of(2026, 12, 1, 9, 10);
        LocalDateTime timeoutThreshold = now.minusMinutes(5);

        ContentSeedExecution stale = repository.save(running("old-token", now.minusMinutes(30)));
        ContentSeedExecution fresh = repository.save(running("fresh-token", now.minusMinutes(1)));

        assertThat(repository.reclaimTimedOut(stale.getId(), "new-token", now, timeoutThreshold, 3)).isEqualTo(1);
        assertThat(repository.reclaimTimedOut(fresh.getId(), "new-token", now, timeoutThreshold, 3)).isZero();

        ContentSeedExecution reclaimed = repository.findById(stale.getId()).orElseThrow();
        assertThat(reclaimed.getStatus()).isEqualTo(ContentSeedExecutionStatus.RUNNING);
        assertThat(reclaimed.getClaimToken()).isEqualTo("new-token");
        assertThat(reclaimed.getAttemptCount()).isEqualTo(1);

        assertThat(repository.findById(fresh.getId()).orElseThrow().getClaimToken()).isEqualTo("fresh-token");
    }

    private ContentSeedExecution pending(
            LocalDate weekStart,
            ContentSeedExecutionType executionType,
            LocalDateTime scheduledAt
    ) {
        return ContentSeedExecution.builder()
                .weekStart(weekStart)
                .executionType(executionType)
                .scheduledAt(scheduledAt)
                .botMemberId(1L)
                .status(ContentSeedExecutionStatus.PENDING)
                .build();
    }

    private ContentSeedExecution running(String claimToken, LocalDateTime claimedAt) {
        return ContentSeedExecution.builder()
                .weekStart(WEEK_START)
                .executionType(ContentSeedExecutionType.POST)
                .scheduledAt(LocalDateTime.of(2026, 12, 1, 9, 0))
                .botMemberId(1L)
                .status(ContentSeedExecutionStatus.RUNNING)
                .claimToken(claimToken)
                .claimedAt(claimedAt)
                .build();
    }
}
