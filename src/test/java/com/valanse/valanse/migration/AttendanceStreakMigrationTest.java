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
class AttendanceStreakMigrationTest {

    @Container
    private final MySQLContainer<?> mysql = new MySQLContainer<>("mysql:8.0");

    @Test
    void 출석_테이블이_생성된다() throws Exception {
        migrateToLatest();

        try (Connection conn = connect()) {
            assertThat(tableCount(conn, "attendance")).isEqualTo(1);
            assertThat(tableCount(conn, "streak_reward")).isEqualTo(1);
        }
    }

    @Test
    void 같은_날_출석은_중복_거부() throws Exception {
        migrateToLatest();

        try (Connection conn = connect(); Statement st = conn.createStatement()) {
            long memberId = insertMember(st);
            String sql = "INSERT INTO attendance (member_id, attend_date, point, created_at) VALUES ("
                    + memberId + ", '2026-11-29', 1, NOW(6))";
            st.execute(sql);

            assertThatThrownBy(() -> st.execute(sql))
                    .isInstanceOf(SQLIntegrityConstraintViolationException.class);
        }
    }

    @Test
    void 같은_날_같은_보상은_중복_거부() throws Exception {
        migrateToLatest();

        try (Connection conn = connect(); Statement st = conn.createStatement()) {
            long memberId = insertMember(st);
            String sql = "INSERT INTO streak_reward (member_id, kind, achieved_date, point, created_at) VALUES ("
                    + memberId + ", 'DAILY_VOTE_3', '2026-11-29', 5, NOW(6))";
            st.execute(sql);

            assertThatThrownBy(() -> st.execute(sql))
                    .isInstanceOf(SQLIntegrityConstraintViolationException.class);
        }
    }

    @Test
    void 연속_참여_칭호_2개가_시드된다() throws Exception {
        migrateToLatest();

        try (Connection conn = connect(); Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT code, name, price, tier, acquisition_type, requirement_text, active "
                     + "FROM title WHERE code LIKE 'STREAK_DAILY_VOTE_%' ORDER BY code")) {
            assertThat(rs.next()).isTrue();
            assertThat(rs.getString("code")).isEqualTo("STREAK_DAILY_VOTE_30");
            assertThat(rs.getString("name")).isEqualTo("밸런스 개근상");
            assertThat(rs.getString("requirement_text")).isEqualTo("오늘의 밸런스 30일 연속 참여");
            assertThat(rs.getString("acquisition_type")).isEqualTo("ACHIEVEMENT");
            assertThat(rs.getString("tier")).isEqualTo("BASIC");
            assertThat(rs.getLong("price")).isZero();
            assertThat(rs.getBoolean("active")).isTrue();
            assertThat(rs.next()).isTrue();
            assertThat(rs.getString("code")).isEqualTo("STREAK_DAILY_VOTE_7");
            assertThat(rs.getString("name")).isEqualTo("꾸준한 밸런서");
            assertThat(rs.getString("requirement_text")).isEqualTo("오늘의 밸런스 7일 연속 참여");
            assertThat(rs.next()).isFalse();
        }
    }

    private long insertMember(Statement st) throws SQLException {
        st.execute("INSERT INTO member (created_at, updated_at, social_id, social_type, role, name, nickname, is_bot) "
                + "VALUES (NOW(6), NOW(6), 'attendance-member', 'KAKAO', 'USER', '유저', '유저', FALSE)");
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
