package com.valanse.valanse.migration;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLIntegrityConstraintViolationException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * V19 마이그레이션 검증 (SPEC-CONTENT-361 M1 / AC-005).
 *
 * <p>V18 의 `uq_vote_pin_type` 선례와 같은 방식이다 — nullable 컬럼 + UNIQUE 인덱스를 두고,
 * MySQL 의 "UNIQUE 는 NULL 을 여러 개 허용한다" 동작에 기대어 기존 행(전부 NULL)을 제약 밖에 둔다.
 */
@Testcontainers
class ContentSeedExecutionMigrationTest {

    @Container
    private final MySQLContainer<?> mysql = new MySQLContainer<>("mysql:8.0");

    @Test
    void 마이그레이션_후_기존_vote_comment_행의_값은_보존되고_실행_id는_NULL이다() throws Exception {
        migrateTo("18");

        try (Connection conn = connect(); Statement st = conn.createStatement()) {
            long voteId = insertVote(st, "기존 투표", 7);
            long commentId = insertComment(st, "기존 댓글");

            migrateToLatest();

            assertThat(stringColumn(st, "vote", "title", voteId)).isEqualTo("기존 투표");
            assertThat(longColumn(st, "vote", "total_vote_count", voteId)).isEqualTo(7L);
            assertThat(longColumn(st, "vote", "content_seed_execution_id", voteId)).isNull();

            assertThat(stringColumn(st, "comment", "content", commentId)).isEqualTo("기존 댓글");
            assertThat(longColumn(st, "comment", "content_seed_execution_id", commentId)).isNull();
        }
    }

    @Test
    void vote에_같은_실행_id를_두_번_쓰면_제약_위반이고_NULL은_여러_개_공존한다() throws Exception {
        migrateToLatest();

        try (Connection conn = connect(); Statement st = conn.createStatement()) {
            long first = insertVote(st, "A", 0);
            long second = insertVote(st, "B", 0);
            long third = insertVote(st, "C", 0);

            // NULL 행은 개수 제약 없이 공존한다.
            assertThat(longColumn(st, "vote", "content_seed_execution_id", first)).isNull();
            assertThat(longColumn(st, "vote", "content_seed_execution_id", second)).isNull();
            assertThat(longColumn(st, "vote", "content_seed_execution_id", third)).isNull();

            st.execute("UPDATE `vote` SET `content_seed_execution_id` = 100 WHERE `id` = " + first);

            assertThatThrownBy(() -> st.execute(
                    "UPDATE `vote` SET `content_seed_execution_id` = 100 WHERE `id` = " + second))
                    .isInstanceOf(SQLIntegrityConstraintViolationException.class);
        }
    }

    @Test
    void comment에_같은_실행_id를_두_번_쓰면_제약_위반이고_NULL은_여러_개_공존한다() throws Exception {
        migrateToLatest();

        try (Connection conn = connect(); Statement st = conn.createStatement()) {
            long first = insertComment(st, "A");
            long second = insertComment(st, "B");
            long third = insertComment(st, "C");

            assertThat(longColumn(st, "comment", "content_seed_execution_id", first)).isNull();
            assertThat(longColumn(st, "comment", "content_seed_execution_id", second)).isNull();
            assertThat(longColumn(st, "comment", "content_seed_execution_id", third)).isNull();

            st.execute("UPDATE `comment` SET `content_seed_execution_id` = 200 WHERE `id` = " + first);

            assertThatThrownBy(() -> st.execute(
                    "UPDATE `comment` SET `content_seed_execution_id` = 200 WHERE `id` = " + second))
                    .isInstanceOf(SQLIntegrityConstraintViolationException.class);
        }
    }

    @Test
    void content_seed_execution_테이블은_디스패처_인덱스와_주차_인덱스를_가진다() throws Exception {
        migrateToLatest();

        try (Connection conn = connect(); Statement st = conn.createStatement()) {
            assertThat(indexColumns(st, "content_seed_execution", "idx_content_seed_execution_dispatch"))
                    .containsExactly("status", "scheduled_at");
            assertThat(indexColumns(st, "content_seed_execution", "idx_content_seed_execution_week"))
                    .containsExactly("week_start", "execution_type");
        }
    }

    private long insertVote(Statement st, String title, int totalVoteCount) throws SQLException {
        st.execute("INSERT INTO `vote` (`title`, `total_vote_count`, `pin_type`, `hot_issue_voted`) "
                        + "VALUES ('" + title + "', " + totalVoteCount + ", NULL, 0)",
                Statement.RETURN_GENERATED_KEYS);
        return generatedKey(st);
    }

    private long insertComment(Statement st, String content) throws SQLException {
        st.execute("INSERT INTO `comment` (`content`, `like_count`) VALUES ('" + content + "', 0)",
                Statement.RETURN_GENERATED_KEYS);
        return generatedKey(st);
    }

    private long generatedKey(Statement st) throws SQLException {
        try (ResultSet rs = st.getGeneratedKeys()) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private String stringColumn(Statement st, String table, String column, long id) throws SQLException {
        try (ResultSet rs = st.executeQuery(
                "SELECT `" + column + "` FROM `" + table + "` WHERE `id` = " + id)) {
            rs.next();
            return rs.getString(1);
        }
    }

    private Long longColumn(Statement st, String table, String column, long id) throws SQLException {
        try (ResultSet rs = st.executeQuery(
                "SELECT `" + column + "` FROM `" + table + "` WHERE `id` = " + id)) {
            rs.next();
            long value = rs.getLong(1);
            return rs.wasNull() ? null : value;
        }
    }

    private List<String> indexColumns(Statement st, String table, String indexName) throws SQLException {
        List<String> columns = new ArrayList<>();
        try (ResultSet rs = st.executeQuery(
                "SELECT COLUMN_NAME FROM information_schema.STATISTICS "
                        + "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = '" + table + "' "
                        + "AND INDEX_NAME = '" + indexName + "' ORDER BY SEQ_IN_INDEX")) {
            while (rs.next()) {
                columns.add(rs.getString(1));
            }
        }
        return columns;
    }

    private void migrateToLatest() {
        flyway().migrate();
    }

    private void migrateTo(String target) {
        Flyway.configure()
                .dataSource(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword())
                .locations("classpath:db/migration")
                .target(target)
                .load()
                .migrate();
    }

    private Flyway flyway() {
        return Flyway.configure()
                .dataSource(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword())
                .locations("classpath:db/migration")
                .load();
    }

    private Connection connect() throws SQLException {
        return DriverManager.getConnection(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword());
    }
}
