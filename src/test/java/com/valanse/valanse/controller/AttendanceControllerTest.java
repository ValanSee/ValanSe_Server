package com.valanse.valanse.controller;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.valanse.valanse.domain.Member;
import com.valanse.valanse.domain.enums.Role;
import com.valanse.valanse.domain.enums.SocialType;
import com.valanse.valanse.repository.MemberRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/**
 * 출석 API 를 H2 + MockMvc 로 검증합니다. 시계는 2026-11-26 10:00 KST 로 고정합니다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class AttendanceControllerTest {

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

    private Member saveMember() {
        String id = "att-" + System.nanoTime();
        return memberRepository.save(Member.builder().socialId(id).email(id + "@example.com").name(id)
                .nickname(id).role(Role.USER).socialType(SocialType.KAKAO).build());
    }

    @Test
    @DisplayName("비로그인은_401_또는_403")
    void 비로그인은_401_또는_403() throws Exception {
        mockMvc.perform(get("/attendance/me"))
                .andExpect(status().is4xxClientError());
        mockMvc.perform(post("/attendance"))
                .andExpect(status().is4xxClientError());
    }

    @Test
    @DisplayName("출석_후_상태가_반영된다")
    void 출석_후_상태가_반영된다() throws Exception {
        Member me = saveMember();

        mockMvc.perform(get("/attendance/me").with(user(me.getId().toString())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.attendedToday").value(false))
                .andExpect(jsonPath("$.currentStreak").value(0))
                .andExpect(jsonPath("$.nextBonus.day").value(7))
                .andExpect(jsonPath("$.nextBonus.point").value(5))
                .andExpect(jsonPath("$.days.length()").value(0));

        mockMvc.perform(post("/attendance").with(user(me.getId().toString())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.attendedToday").value(true))
                .andExpect(jsonPath("$.currentStreak").value(1))
                .andExpect(jsonPath("$.days[0]").value("2026-11-26"))
                .andExpect(jsonPath("$.reward.bonuses.length()").value(0));

        mockMvc.perform(post("/attendance").with(user(me.getId().toString())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.attendedToday").value(true))
                .andExpect(jsonPath("$.reward").doesNotExist());

        mockMvc.perform(get("/attendance/me").with(user(me.getId().toString())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.attendedToday").value(true))
                .andExpect(jsonPath("$.currentStreak").value(1))
                .andExpect(jsonPath("$.days[0]").value("2026-11-26"));
    }

    @Test
    @DisplayName("기간이_62일을_넘으면_400")
    void 기간이_62일을_넘으면_400() throws Exception {
        Member me = saveMember();

        mockMvc.perform(get("/attendance/me").param("from", "2026-09-25").param("to", "2026-11-26")
                        .with(user(me.getId().toString())))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/attendance/me").param("from", "2026-09-26").param("to", "2026-11-26")
                        .with(user(me.getId().toString())))
                .andExpect(status().isOk());
    }
}
