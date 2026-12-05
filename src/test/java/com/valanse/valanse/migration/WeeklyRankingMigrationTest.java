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
class WeeklyRankingMigrationTest {

    @Container
    private final MySQLContainer<?> mysql = new MySQLContainer<>("mysql:8.0");

    @Test
    void 주간_랭킹_테이블이_생성된다() throws Exception {
        migrateToLatest();

        try (Connection conn = connect()) {
            assertThat(tableCount(conn, "weekly_ranking_result")).isEqualTo(1);
            assertThat(tableCount(conn, "weekly_ranking_settlement")).isEqualTo(1);
        }
    }

    @Test
    void 같은_주_같은_순위는_중복_거부() throws Exception {
        migrateToLatest();

        try (Connection conn = connect(); Statement st = conn.createStatement()) {
            long memberId = insertMember(st);
            st.execute("INSERT INTO weekly_ranking_result (week_start, ranking, member_id, nickname_snapshot, points, reward_point, created_at) "
                    + "VALUES ('2026-11-30', 1, " + memberId + ", '유저', 10, 100, NOW(6))");

            assertThatThrownBy(() -> st.execute(
                    "INSERT INTO weekly_ranking_result (week_start, ranking, member_id, nickname_snapshot, points, reward_point, created_at) "
                            + "VALUES ('2026-11-30', 1, NULL, '다른유저', 9, 100, NOW(6))"))
                    .isInstanceOf(SQLIntegrityConstraintViolationException.class);
        }
    }

    @Test
    void 회원_삭제시_결과의_member_id는_NULL이_된다() throws Exception {
        migrateToLatest();

        try (Connection conn = connect(); Statement st = conn.createStatement()) {
            long memberId = insertMember(st);
            st.execute("INSERT INTO weekly_ranking_result (week_start, ranking, member_id, nickname_snapshot, points, reward_point, created_at) "
                    + "VALUES ('2026-11-30', 2, " + memberId + ", '유저', 10, 50, NOW(6))");

            st.execute("DELETE FROM member WHERE id = " + memberId);

            try (ResultSet rs = st.executeQuery("SELECT member_id, nickname_snapshot FROM weekly_ranking_result WHERE ranking = 2")) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getObject("member_id")).isNull();
                assertThat(rs.getString("nickname_snapshot")).isEqualTo("유저");
            }
        }
    }

    @Test
    void 정산_테이블은_주_시작일이_기본키라_중복_거부() throws Exception {
        migrateToLatest();

        try (Connection conn = connect(); Statement st = conn.createStatement()) {
            String sql = "INSERT INTO weekly_ranking_settlement (week_start, settled_at) VALUES ('2026-11-30', NOW(6))";
            st.execute(sql);

            assertThatThrownBy(() -> st.execute(sql))
                    .isInstanceOf(SQLIntegrityConstraintViolationException.class);
        }
    }

    @Test
    void point_history_인덱스가_생성된다() throws Exception {
        migrateToLatest();

        try (Connection conn = connect(); Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM information_schema.statistics "
                     + "WHERE table_schema = DATABASE() AND table_name = 'point_history' "
                     + "AND index_name = 'idx_point_history_created_member'")) {
            rs.next();
            assertThat(rs.getInt(1)).isEqualTo(2);
        }
    }

    @Test
    void 주간_랭킹_칭호_3개가_시드된다() throws Exception {
        migrateToLatest();

        try (Connection conn = connect(); Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT code, name, price, tier, acquisition_type, requirement_text, active "
                     + "FROM title WHERE code LIKE 'WEEKLY_RANK_%' ORDER BY code")) {
            String[][] expected = {
                    {"WEEKLY_RANK_1", "주간 1위", "주간 포인트 랭킹 1위"},
                    {"WEEKLY_RANK_2", "주간 2위", "주간 포인트 랭킹 2위"},
                    {"WEEKLY_RANK_3", "주간 3위", "주간 포인트 랭킹 3위"},
            };
            for (String[] e : expected) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getString("code")).isEqualTo(e[0]);
                assertThat(rs.getString("name")).isEqualTo(e[1]);
                assertThat(rs.getString("requirement_text")).isEqualTo(e[2]);
                assertThat(rs.getString("acquisition_type")).isEqualTo("ACHIEVEMENT");
                assertThat(rs.getString("tier")).isEqualTo("BASIC");
                assertThat(rs.getLong("price")).isZero();
                assertThat(rs.getBoolean("active")).isTrue();
            }
            assertThat(rs.next()).isFalse();
        }
    }

    private long insertMember(Statement st) throws SQLException {
        st.execute("INSERT INTO member (created_at, updated_at, social_id, social_type, role, name, nickname, is_bot) "
                + "VALUES (NOW(6), NOW(6), 'weekly-ranking-member', 'KAKAO', 'USER', '유저', '유저', FALSE)");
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
