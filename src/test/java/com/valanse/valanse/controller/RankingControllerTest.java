package com.valanse.valanse.controller;

import com.valanse.valanse.domain.Member;
import com.valanse.valanse.domain.MemberProfile;
import com.valanse.valanse.domain.WeeklyRankingResult;
import com.valanse.valanse.domain.enums.PointType;
import com.valanse.valanse.domain.enums.Role;
import com.valanse.valanse.domain.enums.SocialType;
import com.valanse.valanse.repository.MemberProfileRepository;
import com.valanse.valanse.repository.MemberRepository;
import com.valanse.valanse.repository.WeeklyRankingResultRepository;
import com.valanse.valanse.service.RankingService.WeeklyRankingQueryService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 주간 랭킹 공개 조회 API 를 H2 + MockMvc 로 검증합니다. 시계는 2026-11-26(목) 10:00 KST 로 고정하며,
 * 이번 주는 11-23(월) ~ 11-29(일), 지난주는 11-16(월) 입니다. 상위 목록 캐시는 테스트마다 비웁니다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class RankingControllerTest {

    @TestConfiguration
    static class FixedClockConfig {
        @Bean
        @Primary
        Clock fixedClock() {
            return Clock.fixed(Instant.parse("2026-11-26T01:00:00Z"), ZoneId.of("Asia/Seoul"));
        }
    }

    @Autowired private MockMvc mockMvc;
    @Autowired private MemberRepository memberRepository;
    @Autowired private MemberProfileRepository memberProfileRepository;
    @Autowired private WeeklyRankingResultRepository resultRepository;
    @Autowired private WeeklyRankingQueryService queryService;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private jakarta.persistence.EntityManager em;

    @BeforeEach
    void clearTopCache() {
        queryService.clearCacheForTest();
    }

    private Member saveMember(String nickname) {
        String id = "rkc-" + System.nanoTime();
        Member member = memberRepository.saveAndFlush(Member.builder().socialId(id).email(id + "@example.com")
                .name(id).nickname(nickname).role(Role.USER).socialType(SocialType.KAKAO).build());
        memberProfileRepository.saveAndFlush(MemberProfile.builder().member(member).nickname(nickname).build());
        return member;
    }

    /** created_at 은 UTC 로 직접 넣습니다. 2026-11-24 01:00Z 는 이번 주 화요일 10:00 KST 입니다. */
    private void insertPoint(Member member, long amount) {
        jdbcTemplate.update("insert into point_history (member_id, amount, type, remaining_point, created_at) values (?, ?, ?, 0, ?)",
                member.getId(), amount, PointType.DAILY_VOTE.name(), Timestamp.valueOf("2026-11-24 01:00:00"));
    }

    @Test
    @DisplayName("비로그인도_랭킹을_조회한다")
    void 비로그인도_랭킹을_조회한다() throws Exception {
        Member first = saveMember("일등");
        Member second = saveMember("이등");
        insertPoint(first, 30);
        insertPoint(second, 10);

        mockMvc.perform(get("/rankings/weekly"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.weekStart").value("2026-11-23"))
                .andExpect(jsonPath("$.weekEnd").value("2026-11-29"))
                .andExpect(jsonPath("$.endsAt").value("2026-11-30T00:00:00+09:00"))
                .andExpect(jsonPath("$.top[0].rank").value(1))
                .andExpect(jsonPath("$.top[0].nickname").value("일등"))
                .andExpect(jsonPath("$.top[0].titleName").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.top[0].points").value(30))
                .andExpect(jsonPath("$.top[0].memberId").doesNotExist())
                .andExpect(jsonPath("$.top[0].email").doesNotExist())
                .andExpect(jsonPath("$.top[1].rank").value(2))
                .andExpect(jsonPath("$.top[1].points").value(10))
                .andExpect(jsonPath("$.me").value(org.hamcrest.Matchers.nullValue()));
    }

    @Test
    @DisplayName("로그인하면_내_순위가_담긴다")
    void 로그인하면_내_순위가_담긴다() throws Exception {
        Member first = saveMember("일등");
        Member me = saveMember("나");
        insertPoint(first, 30);
        insertPoint(me, 10);

        mockMvc.perform(get("/rankings/weekly").with(user(me.getId().toString())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.me.rank").value(2))
                .andExpect(jsonPath("$.me.points").value(10));
    }

    @Test
    @DisplayName("로그인_0P면_rank_null")
    void 로그인_0P면_rank_null() throws Exception {
        Member me = saveMember("무포인트");

        mockMvc.perform(get("/rankings/weekly").with(user(me.getId().toString())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.me.rank").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.me.points").value(0));
    }

    @Test
    @DisplayName("지난주_결과")
    void 지난주_결과() throws Exception {
        LocalDate lastWeek = LocalDate.of(2026, 11, 16);
        Member firstMember = saveMember("일등");
        Member secondMember = saveMember("이등");
        resultRepository.save(WeeklyRankingResult.builder().weekStart(lastWeek).ranking(2).member(secondMember)
                .nicknameSnapshot("이등").points(50).rewardPoint(50).build());
        resultRepository.save(WeeklyRankingResult.builder().weekStart(lastWeek).ranking(1).member(firstMember)
                .nicknameSnapshot("일등").points(80).rewardPoint(100).build());
        resultRepository.saveAndFlush(WeeklyRankingResult.builder().weekStart(LocalDate.of(2026, 11, 9)).ranking(1)
                .nicknameSnapshot("지지난주").points(1).rewardPoint(100).build());

        mockMvc.perform(get("/rankings/weekly/last"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.weekStart").value("2026-11-16"))
                .andExpect(jsonPath("$.winners.length()").value(2))
                .andExpect(jsonPath("$.winners[0].rank").value(1))
                .andExpect(jsonPath("$.winners[0].nickname").value("일등"))
                .andExpect(jsonPath("$.winners[0].points").value(80))
                .andExpect(jsonPath("$.winners[0].rewardPoint").value(100))
                .andExpect(jsonPath("$.winners[1].rank").value(2))
                .andExpect(jsonPath("$.winners[1].rewardPoint").value(50))
                .andExpect(jsonPath("$.winners[0].memberId").doesNotExist());
    }

    @Test
    @DisplayName("지난주_정산_전이면_winners가_빈_배열")
    void 지난주_정산_전이면_winners가_빈_배열() throws Exception {
        mockMvc.perform(get("/rankings/weekly/last"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.weekStart").value("2026-11-16"))
                .andExpect(jsonPath("$.winners.length()").value(0));
    }

    @Test
    @DisplayName("지난주_결과에서_탈퇴한_회원은_익명화된다")
    void 지난주_결과에서_탈퇴한_회원은_익명화된다() throws Exception {
        LocalDate lastWeek = LocalDate.of(2026, 11, 16);
        Member active = saveMember("활동중");
        Member withdrawn = saveMember("탈퇴자");
        resultRepository.save(WeeklyRankingResult.builder().weekStart(lastWeek).ranking(1).member(withdrawn)
                .nicknameSnapshot("탈퇴자").points(80).rewardPoint(100).build());
        resultRepository.saveAndFlush(WeeklyRankingResult.builder().weekStart(lastWeek).ranking(2).member(active)
                .nicknameSnapshot("활동중").points(50).rewardPoint(50).build());
        jdbcTemplate.update("update member set deleted_at = ? where id = ?",
                Timestamp.valueOf("2026-11-25 00:00:00"), withdrawn.getId());
        em.clear();

        mockMvc.perform(get("/rankings/weekly/last"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.winners[0].nickname").value(Member.WITHDRAWN_NICKNAME))
                .andExpect(jsonPath("$.winners[0].points").value(80))
                .andExpect(jsonPath("$.winners[0].rewardPoint").value(100))
                .andExpect(jsonPath("$.winners[1].nickname").value("활동중"));
    }

    @Test
    @DisplayName("지난주_결과에서_회원이_없어진_행은_익명화된다")
    void 지난주_결과에서_회원이_없어진_행은_익명화된다() throws Exception {
        resultRepository.saveAndFlush(WeeklyRankingResult.builder().weekStart(LocalDate.of(2026, 11, 16)).ranking(1)
                .nicknameSnapshot("삭제된회원").points(80).rewardPoint(100).build());
        em.clear();

        mockMvc.perform(get("/rankings/weekly/last"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.winners[0].nickname").value(Member.WITHDRAWN_NICKNAME))
                .andExpect(jsonPath("$.winners[0].rewardPoint").value(100));
    }

    @Test
    @DisplayName("POST_랭킹은_비로그인이면_막힌다")
    void POST_랭킹은_비로그인이면_막힌다() throws Exception {
        mockMvc.perform(post("/rankings/weekly"))
                .andExpect(status().is4xxClientError())
                .andExpect(status().is(org.hamcrest.Matchers.not(404)));
    }

    @Test
    @DisplayName("지난주_1위_본인은_me가_담긴다")
    void 지난주_1위_본인은_me가_담긴다() throws Exception {
        Member winner = saveMember("일등");
        resultRepository.saveAndFlush(WeeklyRankingResult.builder().weekStart(LocalDate.of(2026, 11, 16)).ranking(1)
                .member(winner).nicknameSnapshot("일등").points(80).rewardPoint(100).build());

        mockMvc.perform(get("/rankings/weekly/last").with(user(winner.getId().toString())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.me.rank").value(1))
                .andExpect(jsonPath("$.me.points").value(80))
                .andExpect(jsonPath("$.me.rewardPoint").value(100))
                .andExpect(jsonPath("$.me.memberId").doesNotExist());
    }

    @Test
    @DisplayName("지난주_입상하지_않은_회원은_me가_null")
    void 지난주_입상하지_않은_회원은_me가_null() throws Exception {
        Member winner = saveMember("일등");
        Member other = saveMember("다른사람");
        resultRepository.saveAndFlush(WeeklyRankingResult.builder().weekStart(LocalDate.of(2026, 11, 16)).ranking(1)
                .member(winner).nicknameSnapshot("일등").points(80).rewardPoint(100).build());

        mockMvc.perform(get("/rankings/weekly/last").with(user(other.getId().toString())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.winners.length()").value(1))
                .andExpect(jsonPath("$.me").value(org.hamcrest.Matchers.nullValue()));
    }

    @Test
    @DisplayName("비로그인은_지난주_me가_null")
    void 비로그인은_지난주_me가_null() throws Exception {
        Member winner = saveMember("일등");
        resultRepository.saveAndFlush(WeeklyRankingResult.builder().weekStart(LocalDate.of(2026, 11, 16)).ranking(1)
                .member(winner).nicknameSnapshot("일등").points(80).rewardPoint(100).build());

        mockMvc.perform(get("/rankings/weekly/last"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").value(org.hamcrest.Matchers.hasKey("me")))
                .andExpect(jsonPath("$.me").value(org.hamcrest.Matchers.nullValue()));
    }
}
