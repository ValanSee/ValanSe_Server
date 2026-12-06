package com.valanse.valanse.repository;

import com.valanse.valanse.domain.Member;
import com.valanse.valanse.domain.MemberProfile;
import com.valanse.valanse.domain.MemberProfileTitle;
import com.valanse.valanse.domain.Title;
import com.valanse.valanse.domain.enums.PointType;
import com.valanse.valanse.domain.enums.Role;
import com.valanse.valanse.domain.enums.SocialType;
import com.valanse.valanse.domain.enums.TitleAcquisitionType;
import com.valanse.valanse.domain.enums.TitleTier;
import com.valanse.valanse.service.RankingService.RankRow;
import com.valanse.valanse.service.RankingService.WeekRange;
import com.valanse.valanse.service.RankingService.WeeklyRankingCalculator;
import com.valanse.valanse.service.RankingService.WeeklyRankingQueryService;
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
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 주간 포인트 랭킹 집계 네이티브 쿼리와 조회 서비스를 H2 로 검증하는 통합 테스트입니다.
 * 기준 주는 2025-03-10(월) ~ 2025-03-16(일) KST 이며, UTC 로는 2025-03-09 15:00 ~ 2025-03-16 15:00 입니다.
 * 다른 테스트가 커밋한 데이터와 겹치지 않도록 과거 주를 사용하고, 서비스는 캐시가 테스트 사이에 공유되지 않게 매번 새로 만듭니다.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class WeeklyRankingQueryRepositoryTest {

    private static final LocalDate TODAY = LocalDate.of(2025, 3, 12);
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2025-03-12T03:00:00Z"), ZoneId.of("Asia/Seoul"));

    @Autowired private WeeklyRankingQueryRepository weeklyRankingQueryRepository;
    @Autowired private MemberProfileTitleRepository memberProfileTitleRepository;
    @Autowired private MemberRepository memberRepository;
    @Autowired private MemberProfileRepository memberProfileRepository;
    @Autowired private TitleRepository titleRepository;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private EntityManager em;

    private WeeklyRankingQueryService service;
    private WeekRange week;

    @BeforeEach
    void setUp() {
        service = new WeeklyRankingQueryService(weeklyRankingQueryRepository, memberProfileTitleRepository, CLOCK);
        week = new WeeklyRankingCalculator(CLOCK).range(TODAY);
    }

    @Test
    @DisplayName("랭킹 보상은 주간 합계에서 제외된다")
    void 랭킹_보상은_주간_합계에서_제외된다() {
        Member member = saveMemberWithProfile("보상", false);
        insertPoint(member, PointType.DAILY_VOTE, 10, "2025-03-10 01:00:00");
        insertPoint(member, PointType.WEEKLY_RANK_1, 100, "2025-03-10 02:00:00");
        insertPoint(member, PointType.WEEKLY_RANK_2, 50, "2025-03-10 02:00:00");
        insertPoint(member, PointType.WEEKLY_RANK_3, 30, "2025-03-10 02:00:00");

        assertThat(service.rankOf(week, member.getId())).map(RankRow::points).contains(10L);
    }

    @Test
    @DisplayName("가입 보너스는 제외되고, 칭호 구매(음수)와 0P 도 합계에 들어가지 않는다")
    void 가입_보너스는_제외된다() {
        Member member = saveMemberWithProfile("가입", false);
        insertPoint(member, PointType.SIGN_UP, 100, "2025-03-10 01:00:00");
        insertPoint(member, PointType.ATTENDANCE, 5, "2025-03-10 01:00:00");
        insertPoint(member, PointType.TITLE_PURCHASE, -300, "2025-03-10 01:00:00");
        insertPoint(member, PointType.POST_VOTED, 0, "2025-03-10 01:00:00");

        assertThat(service.rankOf(week, member.getId())).map(RankRow::points).contains(5L);
        Member onlySignUp = saveMemberWithProfile("가입만", false);
        insertPoint(onlySignUp, PointType.SIGN_UP, 100, "2025-03-10 01:00:00");
        assertThat(service.rankOf(week, onlySignUp.getId())).isEmpty();
    }

    @Test
    @DisplayName("봇과 탈퇴 회원, 프로필 없는 회원은 제외된다")
    void 봇과_탈퇴회원은_제외된다() {
        Member human = saveMemberWithProfile("사람", false);
        Member bot = saveMemberWithProfile("봇", true);
        Member withdrawn = saveMemberWithProfile("탈퇴", false);
        Member noProfile = saveMember("무프로필", false);
        insertPoint(human, PointType.COMMENT_CREATE, 1, "2025-03-11 00:00:00");
        insertPoint(bot, PointType.COMMENT_CREATE, 100, "2025-03-11 00:00:00");
        insertPoint(withdrawn, PointType.COMMENT_CREATE, 100, "2025-03-11 00:00:00");
        insertPoint(noProfile, PointType.COMMENT_CREATE, 100, "2025-03-11 00:00:00");
        jdbcTemplate.update("update member set deleted_at = ? where id = ?",
                Timestamp.valueOf("2025-03-11 01:00:00"), withdrawn.getId());
        em.clear();

        assertThat(service.top(week, 20)).extracting(RankRow::memberId).containsExactly(human.getId());
        assertThat(service.rankOf(week, bot.getId())).isEmpty();
        assertThat(service.rankOf(week, withdrawn.getId())).isEmpty();
        assertThat(service.rankOf(week, noProfile.getId())).isEmpty();
    }

    @Test
    @DisplayName("동점이면 그 주 마지막 적립이 먼저인 사람이 위, 그래도 같으면 member_id 오름차순")
    void 동점이면_먼저_도달한_사람이_위() {
        Member late = saveMemberWithProfile("늦게", false);
        Member early = saveMemberWithProfile("먼저", false);
        Member top = saveMemberWithProfile("일등", false);
        Member sameTimeA = saveMemberWithProfile("동시A", false);
        Member sameTimeB = saveMemberWithProfile("동시B", false);
        insertPoint(top, PointType.HOT_ISSUE, 50, "2025-03-15 00:00:00");
        insertPoint(late, PointType.DAILY_WIN, 10, "2025-03-10 00:00:00");
        insertPoint(late, PointType.DAILY_WIN, 10, "2025-03-13 00:00:00");
        insertPoint(early, PointType.POST_CREATE, 20, "2025-03-12 00:00:00");
        insertPoint(sameTimeB, PointType.ATTENDANCE, 5, "2025-03-11 00:00:00");
        insertPoint(sameTimeA, PointType.ATTENDANCE, 5, "2025-03-11 00:00:00");

        List<RankRow> rows = service.top(week, 20);

        assertThat(rows).extracting(RankRow::memberId)
                .containsExactly(top.getId(), early.getId(), late.getId(), sameTimeA.getId(), sameTimeB.getId());
        assertThat(rows).extracting(RankRow::rank).containsExactly(1, 2, 3, 4, 5);
        assertThat(rows).extracting(RankRow::points).containsExactly(50L, 20L, 20L, 5L, 5L);
        assertThat(rows.get(0).nickname()).isEqualTo("일등");
        assertThat(service.rankOf(week, late.getId())).map(RankRow::rank).contains(3);
        assertThat(service.top(week, 2)).extracting(RankRow::memberId).containsExactly(top.getId(), early.getId());
    }

    @Test
    @DisplayName("월요일 0시 경계는 KST 기준(UTC 일요일 15시)이다")
    void 월요일_0시_경계는_KST_기준() {
        Member member = saveMemberWithProfile("경계", false);
        insertPoint(member, PointType.ATTENDANCE, 1, "2025-03-09 14:59:59");     // 지난주 일요일 23:59:59 KST
        insertPoint(member, PointType.ATTENDANCE, 10, "2025-03-09 15:00:00");    // 이번주 월요일 00:00 KST
        insertPoint(member, PointType.ATTENDANCE, 100, "2025-03-16 14:59:59");   // 이번주 일요일 23:59:59 KST
        insertPoint(member, PointType.ATTENDANCE, 1000, "2025-03-16 15:00:00");  // 다음주 월요일 00:00 KST

        assertThat(service.rankOf(week, member.getId())).map(RankRow::points).contains(110L);
    }

    @Test
    @DisplayName("장착한 칭호 이름이 나오고, 미장착이면 null 이다")
    void 장착_칭호_이름이_나온다() {
        Member equipped = saveMemberWithProfile("장착", false);
        Member unequipped = saveMemberWithProfile("미장착", false);
        Title title = titleRepository.saveAndFlush(Title.builder()
                .code("RANKING_TEST_" + System.nanoTime()).name("테스트 칭호")
                .tier(TitleTier.BASIC).acquisitionType(TitleAcquisitionType.ACHIEVEMENT).build());
        Title owned = titleRepository.saveAndFlush(Title.builder()
                .code("RANKING_TEST_OWNED_" + System.nanoTime()).name("보유만")
                .tier(TitleTier.BASIC).acquisitionType(TitleAcquisitionType.ACHIEVEMENT).build());
        grantTitle(equipped, title, true);
        grantTitle(unequipped, owned, false);
        insertPoint(equipped, PointType.DAILY_TIE, 20, "2025-03-11 00:00:00");
        insertPoint(unequipped, PointType.DAILY_TIE, 10, "2025-03-11 00:00:00");

        List<RankRow> rows = service.top(week, 20);

        assertThat(rows).extracting(RankRow::titleName).containsExactly("테스트 칭호", null);
        assertThat(service.rankOf(week, equipped.getId())).map(RankRow::titleName).contains("테스트 칭호");
        assertThat(service.rankOf(week, unequipped.getId()).orElseThrow().titleName()).isNull();
    }

    @Test
    @DisplayName("이번 주 0P 회원은 rankOf 가 비어 있다")
    void 이번주_0P_회원은_rankOf가_비어있다() {
        Member idle = saveMemberWithProfile("휴면", false);
        Member active = saveMemberWithProfile("활동", false);
        insertPoint(idle, PointType.ATTENDANCE, 5, "2025-03-02 00:00:00"); // 지난주 적립
        insertPoint(active, PointType.ATTENDANCE, 5, "2025-03-10 00:00:00");

        assertThat(service.rankOf(week, idle.getId())).isEmpty();
        assertThat(service.rankOf(week, active.getId())).map(RankRow::rank).contains(1);
    }

    private Member saveMember(String nickname, boolean isBot) {
        String socialId = "ranking-" + System.nanoTime();
        return memberRepository.saveAndFlush(Member.builder()
                .socialId(socialId)
                .email(socialId + "@example.com")
                .name(socialId)
                .nickname(nickname)
                .role(Role.USER)
                .socialType(SocialType.KAKAO)
                .isBot(isBot)
                .build());
    }

    private Member saveMemberWithProfile(String nickname, boolean isBot) {
        Member member = saveMember(nickname, isBot);
        memberProfileRepository.saveAndFlush(MemberProfile.builder().member(member).nickname(nickname).build());
        return member;
    }

    private void grantTitle(Member member, Title title, boolean equipped) {
        MemberProfile profile = memberProfileRepository.findByMemberId(member.getId()).orElseThrow();
        memberProfileTitleRepository.saveAndFlush(MemberProfileTitle.builder()
                .memberProfile(profile).title(title).equipped(equipped).build());
    }

    /** created_at 은 @PrePersist 로 채워지므로 JDBC 로 UTC 값을 직접 넣습니다. */
    private void insertPoint(Member member, PointType type, long amount, String createdAtUtc) {
        jdbcTemplate.update("insert into point_history (member_id, amount, type, remaining_point, created_at) values (?, ?, ?, 0, ?)",
                member.getId(), amount, type.name(), Timestamp.valueOf(createdAtUtc));
    }
}
