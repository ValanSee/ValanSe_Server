package com.valanse.valanse.controller;

import com.valanse.valanse.domain.Member;
import com.valanse.valanse.domain.enums.SocialType;
import com.valanse.valanse.repository.MemberRepository;
import com.valanse.valanse.service.RefreshTokenService.RefreshTokenServiceImpl;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.blankOrNullString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 테스트 서버 전용 로그인. auth.test-login.enabled=true 일 때만 엔드포인트가 존재한다.
 */
class TestLoginControllerTest {

    private static final String KEY = "test-login-secret-key";

    @Nested
    @SpringBootTest(properties = {
            "auth.test-login.enabled=true",
            "auth.test-login.key=" + KEY
    })
    @AutoConfigureMockMvc
    @ActiveProfiles("test")
    @Transactional
    @DisplayName("켜져 있을 때")
    class Enabled {

        @Autowired
        private MockMvc mockMvc;

        @Autowired
        private MemberRepository memberRepository;

        @MockitoBean
        private RefreshTokenServiceImpl refreshTokenService;

        @Test
        @DisplayName("키가 맞으면 테스트 회원으로 로그인하고 카카오 로그인과 같은 형식의 토큰을 준다")
        void validKey_ReturnsTokens() throws Exception {
            mockMvc.perform(post("/auth/test/login").header("X-Test-Login-Key", KEY))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.id").isNumber())
                    .andExpect(jsonPath("$.accessToken", not(blankOrNullString())))
                    .andExpect(jsonPath("$.refreshToken", not(blankOrNullString())));

            Member member = memberRepository.findBySocialTypeAndSocialIdAndDeletedAtIsNull(SocialType.KAKAO, "dev-test-login")
                    .orElseThrow();
            assertThat(member.getDeletedAt()).isNull();
            verify(refreshTokenService).saveRefreshToken(eq(member.getId().toString()), any(), anyLong());
        }

        @Test
        @DisplayName("여러 번 로그인해도 같은 테스트 회원을 쓴다")
        void repeatedLogin_ReusesSameMember() throws Exception {
            mockMvc.perform(post("/auth/test/login").header("X-Test-Login-Key", KEY))
                    .andExpect(status().isOk());
            mockMvc.perform(post("/auth/test/login").header("X-Test-Login-Key", KEY))
                    .andExpect(status().isOk());

            long count = memberRepository.findAll().stream()
                    .filter(m -> "dev-test-login".equals(m.getSocialId()))
                    .count();
            assertThat(count).isEqualTo(1);
        }

        @Test
        @DisplayName("키가 틀리면 401")
        void wrongKey_Returns401() throws Exception {
            mockMvc.perform(post("/auth/test/login").header("X-Test-Login-Key", "wrong"))
                    .andExpect(status().isUnauthorized());
        }

        @Test
        @DisplayName("키 헤더가 없으면 401")
        void missingKey_Returns401() throws Exception {
            mockMvc.perform(post("/auth/test/login"))
                    .andExpect(status().isUnauthorized());
        }
    }

    @Nested
    @SpringBootTest(properties = "auth.test-login.key=" + KEY)
    @AutoConfigureMockMvc
    @ActiveProfiles("test")
    @DisplayName("꺼져 있을 때 (기본값 — 운영)")
    class Disabled {

        @Autowired
        private MockMvc mockMvc;

        @Test
        @DisplayName("키가 맞아도 엔드포인트가 없어 404")
        void endpointDoesNotExist() throws Exception {
            mockMvc.perform(post("/auth/test/login").header("X-Test-Login-Key", KEY))
                    .andExpect(status().isNotFound());
        }
    }

    @Nested
    @SpringBootTest(properties = {
            "auth.test-login.enabled=true",
            "auth.test-login.key="
    })
    @AutoConfigureMockMvc
    @ActiveProfiles("test")
    @DisplayName("켜져 있지만 키가 비어 있을 때")
    class EnabledWithoutKey {

        @Autowired
        private MockMvc mockMvc;

        @Test
        @DisplayName("빈 키로는 로그인할 수 없다 (설정 실수로 열리지 않게)")
        void blankKey_Returns401() throws Exception {
            mockMvc.perform(post("/auth/test/login").header("X-Test-Login-Key", ""))
                    .andExpect(status().isUnauthorized());
        }
    }
}
