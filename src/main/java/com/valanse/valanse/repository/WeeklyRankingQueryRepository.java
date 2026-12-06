package com.valanse.valanse.repository;

import com.valanse.valanse.domain.enums.PointType;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * 주간 포인트 랭킹을 point_history 에서 집계하는 네이티브 쿼리 레포지토리입니다.
 * type 을 문자열로 거르므로 알 수 없는 과거 type 값이 있어도 enum 매핑으로 깨지지 않습니다. H2·MySQL 공통 SQL 만 씁니다.
 */
@Repository
@RequiredArgsConstructor
public class WeeklyRankingQueryRepository {

    /**
     * 주간 랭킹에 합산하는 활동 포인트 유형입니다. 새 PointType 은 여기에 명시적으로 추가해야 랭킹에 반영됩니다.
     * 가입 보너스(SIGN_UP), 랭킹 보상(WEEKLY_RANK_1/2/3), 칭호 구매(TITLE_PURCHASE)는 제외합니다.
     */
    public static final Set<PointType> RANKED_POINT_TYPES = EnumSet.of(
            PointType.ATTENDANCE,
            PointType.ATTENDANCE_WEEK,
            PointType.ATTENDANCE_MONTH,
            PointType.DAILY_VOTE,
            PointType.DAILY_WIN,
            PointType.DAILY_TIE,
            PointType.DAILY_STREAK_3,
            PointType.DAILY_STREAK_7,
            PointType.DAILY_STREAK_30,
            PointType.POST_CREATE,
            PointType.COMMENT_CREATE,
            PointType.POST_VOTED,
            PointType.HOT_ISSUE
    );

    private static final List<String> RANKED_TYPE_NAMES = RANKED_POINT_TYPES.stream().map(Enum::name).toList();

    // 합계 DESC, 그 주 마지막 적립 시각 ASC(먼저 도달한 사람), member_id ASC 순. 봇·탈퇴·프로필 없는 회원은 제외합니다.
    private static final String RANKED_TOTALS_SQL = """
            select ph.member_id as member_id,
                   mp.nickname as nickname,
                   sum(ph.amount) as points,
                   max(ph.created_at) as last_earned_at
            from point_history ph
            join member m on m.id = ph.member_id
            join member_profile mp on mp.member_id = m.id
            where ph.created_at >= :startUtc
              and ph.created_at < :endUtc
              and ph.amount > 0
              and ph.type in (:types)
              and m.is_bot = false
              and m.deleted_at is null
            group by ph.member_id, mp.nickname
            order by points desc, last_earned_at asc, ph.member_id asc
            """;

    private static final RowMapper<WeeklyPointTotal> ROW_MAPPER = (rs, rowNum) -> new WeeklyPointTotal(
            rs.getLong("member_id"),
            rs.getString("nickname"),
            rs.getLong("points"),
            rs.getTimestamp("last_earned_at").toLocalDateTime());

    private final NamedParameterJdbcTemplate jdbcTemplate;

    /**
     * [startUtc, endUtc) 구간의 상위 limit 명을 순위 순서대로 반환합니다.
     */
    public List<WeeklyPointTotal> findTop(LocalDateTime startUtc, LocalDateTime endUtc, int limit) {
        return jdbcTemplate.query(RANKED_TOTALS_SQL + " limit :limit",
                params(startUtc, endUtc).addValue("limit", limit), ROW_MAPPER);
    }

    /**
     * [startUtc, endUtc) 구간에 포인트를 번 모든 회원을 순위 순서대로 반환합니다(주간 활동자는 많지 않습니다).
     */
    public List<WeeklyPointTotal> findAll(LocalDateTime startUtc, LocalDateTime endUtc) {
        return jdbcTemplate.query(RANKED_TOTALS_SQL, params(startUtc, endUtc), ROW_MAPPER);
    }

    private MapSqlParameterSource params(LocalDateTime startUtc, LocalDateTime endUtc) {
        return new MapSqlParameterSource()
                .addValue("startUtc", Timestamp.valueOf(startUtc))
                .addValue("endUtc", Timestamp.valueOf(endUtc))
                .addValue("types", RANKED_TYPE_NAMES);
    }
}
