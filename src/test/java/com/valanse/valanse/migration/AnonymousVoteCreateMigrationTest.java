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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
class AnonymousVoteCreateMigrationTest {

    @Container
    private final MySQLContainer<?> mysql = new MySQLContainer<>("mysql:8.0");

    @Test
    void vote_에_비회원_컬럼이_생기고_기존_행은_NULL() throws Exception {
        migrate("22");
        try (Connection conn = connect(); Statement st = conn.createStatement()) {
            st.execute("INSERT INTO vote (created_at, updated_at, title, pin_type) VALUES (NOW(6), NOW(6), '기존 글', NULL)");
        }

        migrate(null);

        try (Connection conn = connect(); Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT anonymous_id, anonymous_ip_hash, hidden_at FROM vote WHERE title = '기존 글'")) {
            assertThat(rs.next()).isTrue();
            assertThat(rs.getObject("anonymous_id")).isNull();
            assertThat(rs.getObject("anonymous_ip_hash")).isNull();
            assertThat(rs.getObject("hidden_at")).isNull();
        }
    }

    @Test
    void 기존_신고는_자동숨김_집계에서_빠지고_새_신고는_들어간다() throws Exception {
        migrate("22");
        try (Connection conn = connect(); Statement st = conn.createStatement()) {
            st.execute("INSERT INTO report (created_at, updated_at, report_type, target_id, reason) "
                    + "VALUES (NOW(6), NOW(6), 'VOTE', 1, 'SPAM')");
        }

        migrate(null);

        try (Connection conn = connect(); Statement st = conn.createStatement()) {
            st.execute("INSERT INTO report (created_at, updated_at, report_type, target_id, reason) "
                    + "VALUES (NOW(6), NOW(6), 'VOTE', 2, 'SPAM')");
            try (ResultSet rs = st.executeQuery("SELECT target_id, counts_toward_auto_hide FROM report ORDER BY target_id")) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getBoolean("counts_toward_auto_hide")).isFalse();
                assertThat(rs.next()).isTrue();
                assertThat(rs.getBoolean("counts_toward_auto_hide")).isTrue();
            }
        }
    }

    @Test
    void 같은_회원이_같은_비회원ID를_두번_차단하면_거부() throws Exception {
        migrate(null);

        try (Connection conn = connect(); Statement st = conn.createStatement()) {
            long memberId = insertMember(st);
            String sql = "INSERT INTO member_anonymous_block (blocker_id, blocked_anonymous_id, created_at, updated_at) "
                    + "VALUES (" + memberId + ", 'anon-1', NOW(6), NOW(6))";
            st.execute(sql);

            assertThatThrownBy(() -> st.execute(sql))
                    .isInstanceOf(SQLIntegrityConstraintViolationException.class);
        }
    }

    @Test
    void 회원_삭제시_비회원차단_행도_지워진다() throws Exception {
        migrate(null);

        try (Connection conn = connect(); Statement st = conn.createStatement()) {
            long memberId = insertMember(st);
            st.execute("INSERT INTO member_anonymous_block (blocker_id, blocked_anonymous_id, created_at, updated_at) "
                    + "VALUES (" + memberId + ", 'anon-1', NOW(6), NOW(6))");

            st.execute("DELETE FROM member WHERE id = " + memberId);

            try (ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM member_anonymous_block")) {
                rs.next();
                assertThat(rs.getInt(1)).isZero();
            }
        }
    }

    private long insertMember(Statement st) throws SQLException {
        st.execute("INSERT INTO member (created_at, updated_at, social_id, social_type, role, name, nickname, is_bot) "
                + "VALUES (NOW(6), NOW(6), 'anon-create-member', 'KAKAO', 'USER', '유저', '유저', FALSE)");
        try (ResultSet rs = st.executeQuery("SELECT LAST_INSERT_ID()")) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private void migrate(String target) {
        var config = Flyway.configure()
                .dataSource(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword())
                .locations("classpath:db/migration");
        if (target != null) {
            config.target(target);
        }
        config.load().migrate();
    }

    private Connection connect() throws SQLException {
        return DriverManager.getConnection(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword());
    }
}
