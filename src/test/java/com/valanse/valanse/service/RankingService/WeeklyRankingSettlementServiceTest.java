package com.valanse.valanse.service.RankingService;

import com.valanse.valanse.domain.Member;
import com.valanse.valanse.domain.MemberProfile;
import com.valanse.valanse.domain.Title;
import com.valanse.valanse.domain.WeeklyRankingResult;
import com.valanse.valanse.domain.WeeklyRankingSettlement;
import com.valanse.valanse.domain.enums.PointType;
import com.valanse.valanse.domain.enums.Role;
import com.valanse.valanse.domain.enums.SocialType;
import com.valanse.valanse.domain.enums.TitleAcquisitionType;
import com.valanse.valanse.domain.enums.TitleTier;
import com.valanse.valanse.repository.MemberProfileRepository;
import com.valanse.valanse.repository.MemberProfileTitleRepository;
import com.valanse.valanse.repository.MemberRepository;
import com.valanse.valanse.repository.TitleRepository;
import com.valanse.valanse.repository.WeeklyRankingResultRepository;
import com.valanse.valanse.repository.WeeklyRankingSettlementRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 주간 랭킹 정산(포인트·칭호 지급, 결과·완료 기록)을 H2 로 검증하는 통합 테스트입니다.
 * 정산 대상 주는 2025-03-10(월) ~ 2025-03-16(일) KST 이며, UTC 로는 2025-03-09 15:00 ~ 2025-03-16 15:00 입니다.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class WeeklyRankingSettlementServiceTest {

    private static final LocalDate WEEK_START = LocalDate.of(2025, 3, 10);

    @Autowired private WeeklyRankingSettlementService settlementService;
    @Autowired private WeeklyRankingResultRepository resultRepository;
    @Autowired private WeeklyRankingSettlementRepository settlementRepository;
    @Autowired private MemberRepository memberRepository;
    @Autowired private MemberProfileRepository memberProfileRepository;
    @Autowired private MemberProfileTitleRepository memberProfileTitleRepository;
    @Autowired private TitleRepository titleRepository;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private EntityManager em;

    private Map<Integer, Title> rankTitles;

    @BeforeEach
    void setUp() {
        // 테스트 프로필은 Flyway 가 꺼져 있어 V21 칭호 시드가 없으므로 직접 만든다
        rankTitles = Map.of(
                1, rankTitle("WEEKLY_RANK_1", "주간 1위"),
                2, rankTitle("WEEKLY_RANK_2", "주간 2위"),
                3, rankTitle("WEEKLY_RANK_3", "주간 3위"));
    }

    @Test
    @DisplayName("지난주_1~3등에게_100_50_30P와_칭호")
    void 지난주_1_3등에게_100_50_30P와_칭호() {
        Member first = saveMemberWithProfile("일등");
        Member second = saveMemberWithProfile("이등");
        Member third = saveMemberWithProfile("삼등");
        Member fourth = saveMemberWithProfile("사등");
        insertPoint(first, PointType.HOT_ISSUE, 40, "2025-03-11 00:00:00");
        insertPoint(second, PointType.POST_CREATE, 30, "2025-03-11 00:00:00");
        insertPoint(third, PointType.DAILY_WIN, 20, "2025-03-11 00:00:00");
        insertPoint(fourth, PointType.ATTENDANCE, 10, "2025-03-11 00:00:00");

        Optional<List<WeeklyRankingResult>> settled = settlementService.settle(WEEK_START);
        em.flush();
        em.clear();

        assertThat(settled).isPresent();
        assertThat(settled.get()).extracting(WeeklyRankingResult::getRanking).containsExactly(1, 2, 3);
        List<WeeklyRankingResult> stored = resultRepository.findByWeekStartOrderByRankingAsc(WEEK_START);
        assertThat(stored).extracting(WeeklyRankingResult::getRanking).containsExactly(1, 2, 3);
        assertThat(stored).extracting(WeeklyRankingResult::getNicknameSnapshot).containsExactly("일등", "이등", "삼등");
        assertThat(stored).extracting(WeeklyRankingResult::getPoints).containsExactly(40L, 30L, 20L);
        assertThat(stored).extracting(WeeklyRankingResult::getRewardPoint).containsExactly(100, 50, 30);
        assertThat(stored).extracting(WeeklyRankingResult::getTitleId).containsExactly(
                rankTitles.get(1).getId(), rankTitles.get(2).getId(), rankTitles.get(3).getId());
        assertThat(stored).extracting(result -> result.getMember().getId())
                .containsExactly(first.getId(), second.getId(), third.getId());

        assertThat(rewardHistory(first)).containsExactly(Map.entry("WEEKLY_RANK_1", 100L));
        assertThat(rewardHistory(second)).containsExactly(Map.entry("WEEKLY_RANK_2", 50L));
        assertThat(rewardHistory(third)).containsExactly(Map.entry("WEEKLY_RANK_3", 30L));
        assertThat(rewardHistory(fourth)).isEmpty();
        assertThat(profilePoint(first)).isEqualTo(100L);
        assertThat(profilePoint(fourth)).isZero();

        assertThat(ownsTitle(first, rankTitles.get(1))).isTrue();
        assertThat(ownsTitle(second, rankTitles.get(2))).isTrue();
        assertThat(ownsTitle(third, rankTitles.get(3))).isTrue();
        assertThat(ownsTitle(fourth, rankTitles.get(3))).isFalse();

        assertThat(settlementRepository.findById(WEEK_START)).isPresent();
    }

    @Test
    @DisplayName("이미_정산된_주는_건너뛴다")
    void 이미_정산된_주는_건너뛴다() {
        Member member = saveMemberWithProfile("일등");
        insertPoint(member, PointType.HOT_ISSUE, 40, "2025-03-11 00:00:00");
        settlementRepository.saveAndFlush(WeeklyRankingSettlement.builder()
                .weekStart(WEEK_START).settledAt(LocalDateTime.of(2025, 3, 16, 15, 5)).build());

        assertThat(settlementService.settle(WEEK_START)).isEmpty();
        em.flush();
        em.clear();

        assertThat(resultRepository.findByWeekStartOrderByRankingAsc(WEEK_START)).isEmpty();
        assertThat(rewardHistory(member)).isEmpty();
        assertThat(ownsTitle(member, rankTitles.get(1))).isFalse();
    }

    @Test
    @DisplayName("활동자가_2명이면_2명만_보상하고_완료")
    void 활동자가_2명이면_2명만_보상하고_완료() {
        Member first = saveMemberWithProfile("일등");
        Member second = saveMemberWithProfile("이등");
        insertPoint(first, PointType.HOT_ISSUE, 40, "2025-03-11 00:00:00");
        insertPoint(second, PointType.POST_CREATE, 30, "2025-03-11 00:00:00");

        Optional<List<WeeklyRankingResult>> settled = settlementService.settle(WEEK_START);
        em.flush();
        em.clear();

        assertThat(settled).hasValueSatisfying(results -> assertThat(results).hasSize(2));
        assertThat(resultRepository.findByWeekStartOrderByRankingAsc(WEEK_START))
                .extracting(WeeklyRankingResult::getRewardPoint).containsExactly(100, 50);
        assertThat(rewardHistory(first)).containsExactly(Map.entry("WEEKLY_RANK_1", 100L));
        assertThat(rewardHistory(second)).containsExactly(Map.entry("WEEKLY_RANK_2", 50L));
        assertThat(settlementRepository.findById(WEEK_START)).isPresent();
        assertThat(settlementService.settle(WEEK_START)).isEmpty();
    }

    @Test
    @DisplayName("활동자가_없으면_완료_표시만")
    void 활동자가_없으면_완료_표시만() {
        Optional<List<WeeklyRankingResult>> settled = settlementService.settle(WEEK_START);
        em.flush();
        em.clear();

        assertThat(settled).hasValueSatisfying(results -> assertThat(results).isEmpty());
        assertThat(resultRepository.findByWeekStartOrderByRankingAsc(WEEK_START)).isEmpty();
        assertThat(settlementRepository.findById(WEEK_START)).isPresent();
    }

    @Test
    @DisplayName("정산시점에_탈퇴한_회원은_빠지고_다음순위가_올라온다")
    void 정산시점에_탈퇴한_회원은_빠지고_다음순위가_올라온다() {
        Member withdrawn = saveMemberWithProfile("탈퇴");
        Member second = saveMemberWithProfile("이등");
        Member third = saveMemberWithProfile("삼등");
        Member fourth = saveMemberWithProfile("사등");
        insertPoint(withdrawn, PointType.HOT_ISSUE, 50, "2025-03-11 00:00:00");
        insertPoint(second, PointType.POST_CREATE, 30, "2025-03-11 00:00:00");
        insertPoint(third, PointType.DAILY_WIN, 20, "2025-03-11 00:00:00");
        insertPoint(fourth, PointType.ATTENDANCE, 10, "2025-03-11 00:00:00");
        jdbcTemplate.update("update member set deleted_at = ? where id = ?",
                Timestamp.valueOf("2025-03-17 00:00:00"), withdrawn.getId());
        em.clear();

        settlementService.settle(WEEK_START);
        em.flush();
        em.clear();

        List<WeeklyRankingResult> stored = resultRepository.findByWeekStartOrderByRankingAsc(WEEK_START);
        assertThat(stored).extracting(result -> result.getMember().getId())
                .containsExactly(second.getId(), third.getId(), fourth.getId());
        assertThat(stored).extracting(WeeklyRankingResult::getRewardPoint).containsExactly(100, 50, 30);
        assertThat(rewardHistory(withdrawn)).isEmpty();
        assertThat(rewardHistory(second)).containsExactly(Map.entry("WEEKLY_RANK_1", 100L));
        assertThat(rewardHistory(fourth)).containsExactly(Map.entry("WEEKLY_RANK_3", 30L));
    }

    @Test
    @DisplayName("이미 같은 칭호를 가진 회원은 포인트만 받고 title_id 는 비어 있다")
    void 이미_칭호가_있으면_포인트만_받는다() {
        Member first = saveMemberWithProfile("일등");
        insertPoint(first, PointType.HOT_ISSUE, 40, "2025-03-11 00:00:00");
        MemberProfile profile = memberProfileRepository.findByMemberId(first.getId()).orElseThrow();
        memberProfileTitleRepository.saveAndFlush(com.valanse.valanse.domain.MemberProfileTitle.builder()
                .memberProfile(profile).title(rankTitles.get(1)).equipped(false).build());

        settlementService.settle(WEEK_START);
        em.flush();
        em.clear();

        WeeklyRankingResult stored = resultRepository.findByWeekStartOrderByRankingAsc(WEEK_START).get(0);
        assertThat(stored.getRewardPoint()).isEqualTo(100);
        assertThat(stored.getTitleId()).isNull();
        assertThat(rewardHistory(first)).containsExactly(Map.entry("WEEKLY_RANK_1", 100L));
    }

    private Title rankTitle(String code, String name) {
        return titleRepository.findByCode(code).orElseGet(() -> titleRepository.saveAndFlush(Title.builder()
                .code(code).name(name).tier(TitleTier.BASIC)
                .acquisitionType(TitleAcquisitionType.ACHIEVEMENT).build()));
    }

    private Member saveMemberWithProfile(String nickname) {
        String socialId = "settle-" + System.nanoTime();
        Member member = memberRepository.saveAndFlush(Member.builder()
                .socialId(socialId)
                .email(socialId + "@example.com")
                .name(socialId)
                .nickname(nickname)
                .role(Role.USER)
                .socialType(SocialType.KAKAO)
                .isBot(false)
                .build());
        memberProfileRepository.saveAndFlush(MemberProfile.builder().member(member).nickname(nickname).build());
        return member;
    }

    /** created_at 은 @PrePersist 로 채워지므로 JDBC 로 UTC 값을 직접 넣습니다. */
    private void insertPoint(Member member, PointType type, long amount, String createdAtUtc) {
        jdbcTemplate.update("insert into point_history (member_id, amount, type, remaining_point, created_at) values (?, ?, ?, 0, ?)",
                member.getId(), amount, type.name(), Timestamp.valueOf(createdAtUtc));
    }

    private List<Map.Entry<String, Long>> rewardHistory(Member member) {
        return jdbcTemplate.query(
                "select type, amount from point_history where member_id = ? and type like 'WEEKLY_RANK_%' order by id",
                (rs, rowNum) -> Map.entry(rs.getString("type"), rs.getLong("amount")),
                member.getId());
    }

    private long profilePoint(Member member) {
        return jdbcTemplate.queryForObject("select point from member_profile where member_id = ?", Long.class, member.getId());
    }

    private boolean ownsTitle(Member member, Title title) {
        MemberProfile profile = memberProfileRepository.findByMemberId(member.getId()).orElseThrow();
        return memberProfileTitleRepository.findByMemberProfileIdAndTitleId(profile.getId(), title.getId()).isPresent();
    }
}
