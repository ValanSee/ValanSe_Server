package com.valanse.valanse.migration;

import com.valanse.valanse.repository.WeeklyPointTotal;
import com.valanse.valanse.repository.WeeklyRankingQueryRepository;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 주간 랭킹 집계 네이티브 쿼리가 운영과 같은 MySQL 8 스키마(Flyway)에서도 동작하는지 검증합니다.
 */
@Testcontainers
class WeeklyRankingQueryMySqlTest {

    @Container
    private final MySQLContainer<?> mysql = new MySQLContainer<>("mysql:8.0");

    @Test
    @DisplayName("MySQL 에서도 제외 규칙과 정렬, limit 이 그대로 적용된다")
    void MySQL에서도_집계_쿼리가_동작한다() {
        Flyway.configure()
                .dataSource(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword())
                .locations("classpath:db/migration")
                .load()
                .migrate();
        DriverManagerDataSource dataSource = new DriverManagerDataSource(
                mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword());
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        WeeklyRankingQueryRepository repository = new WeeklyRankingQueryRepository(new NamedParameterJdbcTemplate(dataSource));

        long late = insertMemberWithProfile(jdbc, "late", false, null);
        long early = insertMemberWithProfile(jdbc, "early", false, null);
        long bot = insertMemberWithProfile(jdbc, "bot", true, null);
        long withdrawn = insertMemberWithProfile(jdbc, "withdrawn", false, "2025-03-11 00:00:00");
        insertPoint(jdbc, late, "DAILY_VOTE", 10, "2025-03-09 15:00:00");
        insertPoint(jdbc, late, "DAILY_WIN", 10, "2025-03-13 00:00:00");
        insertPoint(jdbc, late, "WEEKLY_RANK_1", 100, "2025-03-13 00:00:00");
        insertPoint(jdbc, early, "POST_CREATE", 20, "2025-03-12 00:00:00");
        insertPoint(jdbc, early, "SIGN_UP", 100, "2025-03-12 00:00:00");
        insertPoint(jdbc, early, "TITLE_PURCHASE", -50, "2025-03-12 00:00:00");
        insertPoint(jdbc, early, "ATTENDANCE", 1000, "2025-03-16 15:00:00");
        insertPoint(jdbc, bot, "COMMENT_CREATE", 500, "2025-03-12 00:00:00");
        insertPoint(jdbc, withdrawn, "COMMENT_CREATE", 500, "2025-03-12 00:00:00");

        LocalDateTime start = LocalDateTime.of(2025, 3, 9, 15, 0);
        LocalDateTime end = LocalDateTime.of(2025, 3, 16, 15, 0);
        List<WeeklyPointTotal> all = repository.findAll(start, end);

        assertThat(all).extracting(WeeklyPointTotal::memberId).containsExactly(early, late);
        assertThat(all).extracting(WeeklyPointTotal::points).containsExactly(20L, 20L);
        assertThat(all).extracting(WeeklyPointTotal::nickname).containsExactly("early", "late");
        assertThat(all.get(1).lastEarnedAtUtc()).isEqualTo(LocalDateTime.of(2025, 3, 13, 0, 0));
        assertThat(repository.findTop(start, end, 1)).extracting(WeeklyPointTotal::memberId).containsExactly(early);
    }

    private long insertMemberWithProfile(JdbcTemplate jdbc, String nickname, boolean isBot, String deletedAt) {
        jdbc.update("INSERT INTO member (created_at, updated_at, deleted_at, social_id, social_type, role, name, nickname, is_bot) "
                + "VALUES (NOW(6), NOW(6), ?, ?, 'KAKAO', 'USER', ?, ?, ?)", deletedAt, "ranking-" + nickname, nickname, nickname, isBot);
        long memberId = jdbc.queryForObject("SELECT id FROM member WHERE social_id = ?", Long.class, "ranking-" + nickname);
        jdbc.update("INSERT INTO member_profile (member_id, created_at, updated_at, nickname, point) VALUES (?, NOW(6), NOW(6), ?, 0)",
                memberId, nickname);
        return memberId;
    }

    private void insertPoint(JdbcTemplate jdbc, long memberId, String type, long amount, String createdAtUtc) {
        jdbc.update("INSERT INTO point_history (member_id, amount, type, remaining_point, created_at) VALUES (?, ?, ?, 0, ?)",
                memberId, amount, type, createdAtUtc);
    }
}
