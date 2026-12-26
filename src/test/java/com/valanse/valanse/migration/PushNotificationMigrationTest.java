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
class PushNotificationMigrationTest {

    @Container
    private final MySQLContainer<?> mysql = new MySQLContainer<>("mysql:8.0");

    @Test
    void 푸시_테이블이_생성된다() throws Exception {
        migrateToLatest();

        try (Connection conn = connect()) {
            assertThat(tableCount(conn, "push_device")).isEqualTo(1);
            assertThat(tableCount(conn, "member_push_setting")).isEqualTo(1);
            assertThat(tableCount(conn, "push_outbox")).isEqualTo(1);
            assertThat(tableCount(conn, "push_outbox_comment")).isEqualTo(1);
        }
    }

    @Test
    void 묶음_댓글_기록은_한_행에_같은_댓글을_한_번만_저장한다() throws Exception {
        migrateToLatest();

        try (Connection conn = connect(); Statement st = conn.createStatement()) {
            long outboxId = insertOutbox(st, "k-comment");
            String sql = "INSERT INTO push_outbox_comment (outbox_id, comment_id, created_at) "
                    + "VALUES (" + outboxId + ", 100, NOW(6))";
            st.execute(sql);
            assertThatThrownBy(() -> st.execute(sql)).isInstanceOf(SQLIntegrityConstraintViolationException.class);
        }
    }

    @Test
    void 대기열_삭제시_묶음_댓글_기록도_같이_삭제된다() throws Exception {
        migrateToLatest();

        try (Connection conn = connect(); Statement st = conn.createStatement()) {
            long outboxId = insertOutbox(st, "k-cascade");
            st.execute("INSERT INTO push_outbox_comment (outbox_id, comment_id, created_at) "
                    + "VALUES (" + outboxId + ", 100, NOW(6)), (" + outboxId + ", 101, NOW(6))");

            st.execute("DELETE FROM push_outbox WHERE id = " + outboxId);

            try (ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM push_outbox_comment")) {
                rs.next();
                assertThat(rs.getInt(1)).isZero();
            }
        }
    }

    private long insertOutbox(Statement st, String dedupeKey) throws SQLException {
        st.execute("INSERT INTO push_outbox (type, group_key, title, body, link, send_after, status, dedupe_key, created_at) "
                + "VALUES ('COMMENT', 'g', '발란세', '본문', '/', NOW(6), 'PENDING', '" + dedupeKey + "', NOW(6))");
        try (ResultSet rs = st.executeQuery("SELECT LAST_INSERT_ID()")) {
            rs.next();
            return rs.getLong(1);
        }
    }

    @Test
    void 기기_토큰은_중복_거부() throws Exception {
        migrateToLatest();

        try (Connection conn = connect(); Statement st = conn.createStatement()) {
            String sql = "INSERT INTO push_device (token, platform, last_seen_at, created_at, updated_at) "
                    + "VALUES ('tok', 'ANDROID', NOW(6), NOW(6), NOW(6))";
            st.execute(sql);
            assertThatThrownBy(() -> st.execute(sql)).isInstanceOf(SQLIntegrityConstraintViolationException.class);
        }
    }

    @Test
    void 회원_삭제시_기기는_NULL_설정은_삭제된다() throws Exception {
        migrateToLatest();

        try (Connection conn = connect(); Statement st = conn.createStatement()) {
            long memberId = insertMember(st);
            st.execute("INSERT INTO push_device (token, platform, member_id, last_seen_at, created_at, updated_at) "
                    + "VALUES ('tok', 'IOS', " + memberId + ", NOW(6), NOW(6), NOW(6))");
            st.execute("INSERT INTO member_push_setting (member_id, updated_at) VALUES (" + memberId + ", NOW(6))");

            try (ResultSet rs = st.executeQuery("SELECT daily_enabled, comment_enabled, reply_enabled FROM member_push_setting")) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getBoolean(1)).isFalse();
                assertThat(rs.getBoolean(2)).isTrue();
                assertThat(rs.getBoolean(3)).isTrue();
            }

            st.execute("DELETE FROM member WHERE id = " + memberId);

            try (ResultSet rs = st.executeQuery("SELECT member_id FROM push_device WHERE token = 'tok'")) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getObject(1)).isNull();
            }
            try (ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM member_push_setting")) {
                rs.next();
                assertThat(rs.getInt(1)).isZero();
            }
        }
    }

    @Test
    void 대기열_dedupe_key는_중복_거부_기본값_적용() throws Exception {
        migrateToLatest();

        try (Connection conn = connect(); Statement st = conn.createStatement()) {
            String sql = "INSERT INTO push_outbox (type, group_key, title, body, link, send_after, status, dedupe_key, created_at) "
                    + "VALUES ('DAILY', 'g', '발란세', '본문', '/', NOW(6), 'PENDING', 'DAILY:2026-12-13:M1', NOW(6))";
            st.execute(sql);
            assertThatThrownBy(() -> st.execute(sql)).isInstanceOf(SQLIntegrityConstraintViolationException.class);

            try (ResultSet rs = st.executeQuery("SELECT attempts, bundle_count FROM push_outbox")) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getInt("attempts")).isZero();
                assertThat(rs.getInt("bundle_count")).isEqualTo(1);
            }
        }
    }

    @Test
    void 회원_기기_삭제시_대기열도_삭제된다() throws Exception {
        migrateToLatest();

        try (Connection conn = connect(); Statement st = conn.createStatement()) {
            long memberId = insertMember(st);
            st.execute("INSERT INTO push_device (token, platform, last_seen_at, created_at, updated_at) "
                    + "VALUES ('tok', 'ANDROID', NOW(6), NOW(6), NOW(6))");
            long deviceId;
            try (ResultSet rs = st.executeQuery("SELECT id FROM push_device")) {
                rs.next();
                deviceId = rs.getLong(1);
            }
            st.execute("INSERT INTO push_outbox (type, member_id, group_key, title, body, link, send_after, status, dedupe_key, created_at) "
                    + "VALUES ('COMMENT', " + memberId + ", 'g1', 't', 'b', '/', NOW(6), 'PENDING', 'k1', NOW(6))");
            st.execute("INSERT INTO push_outbox (type, device_id, group_key, title, body, link, send_after, status, dedupe_key, created_at) "
                    + "VALUES ('DAILY', " + deviceId + ", 'g2', 't', 'b', '/', NOW(6), 'PENDING', 'k2', NOW(6))");

            st.execute("DELETE FROM member WHERE id = " + memberId);
            st.execute("DELETE FROM push_device WHERE id = " + deviceId);

            try (ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM push_outbox")) {
                rs.next();
                assertThat(rs.getInt(1)).isZero();
            }
        }
    }

    @Test
    void 인덱스가_생성된다() throws Exception {
        migrateToLatest();

        try (Connection conn = connect()) {
            assertThat(indexExists(conn, "push_device", "idx_push_device_member")).isTrue();
            assertThat(indexExists(conn, "push_outbox", "idx_push_outbox_status_send_after")).isTrue();
            assertThat(indexExists(conn, "push_outbox", "idx_push_outbox_group_status")).isTrue();
        }
    }

    private boolean indexExists(Connection conn, String table, String index) throws SQLException {
        try (var ps = conn.prepareStatement("SELECT COUNT(*) FROM information_schema.statistics "
                + "WHERE table_schema = DATABASE() AND table_name = ? AND index_name = ?")) {
            ps.setString(1, table);
            ps.setString(2, index);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1) > 0;
            }
        }
    }

    private long insertMember(Statement st) throws SQLException {
        st.execute("INSERT INTO member (created_at, updated_at, social_id, social_type, role, name, nickname, is_bot) "
                + "VALUES (NOW(6), NOW(6), 'push-member', 'KAKAO', 'USER', '유저', '유저', FALSE)");
        try (ResultSet rs = st.executeQuery("SELECT LAST_INSERT_ID()")) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private void migrateToLatest() {
        Flyway.configure()
                .dataSource(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword())
                .locations("classpath:db/migration")
                .load()
                .migrate();
    }

    private Connection connect() throws SQLException {
        return DriverManager.getConnection(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword());
    }

    private int tableCount(Connection conn, String table) throws SQLException {
        try (var ps = conn.prepareStatement(
                "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = ?")) {
            ps.setString(1, table);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1);
            }
        }
    }
}
