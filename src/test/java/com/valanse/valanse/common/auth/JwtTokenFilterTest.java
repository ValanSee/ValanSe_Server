package com.valanse.valanse.common.auth;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.MalformedJwtException;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;

import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Date;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class JwtTokenFilterTest {

    private static final byte[] TEST_KEY =
            "a-test-secret-long-enough-for-hmac-sha256".getBytes(StandardCharsets.UTF_8);

    @Test
    @DisplayName("refresh token을 Bearer로 보내면 인증을 거부한다")
    void doFilter_RefreshToken_ReturnsUnauthorized() throws Exception {
        JwtTokenProvider tokenProvider = tokenProvider();
        JwtTokenFilter filter = new JwtTokenFilter(tokenProvider);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/member/profile");
        request.addHeader("Authorization", "Bearer " + tokenProvider.createRefreshToken(1L));
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(401);
        verify(chain, never()).doFilter(request, response);
    }

    @Test
    @DisplayName("새 access token은 인증 필터를 통과한다")
    void doFilter_AccessToken_Passes() throws Exception {
        JwtTokenProvider tokenProvider = tokenProvider();
        JwtTokenFilter filter = new JwtTokenFilter(tokenProvider);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/member/profile");
        request.addHeader("Authorization", "Bearer " + tokenProvider.createAccessToken(1L, "USER"));
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        try {
            filter.doFilter(request, response, chain);

            assertThat(response.getStatus()).isEqualTo(200);
            verify(chain).doFilter(request, response);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    @DisplayName("배포 전 발급한 access token도 만료 전까지 통과한다")
    void doFilter_LegacyAccessToken_Passes() throws Exception {
        JwtTokenFilter filter = new JwtTokenFilter(tokenProvider());
        String legacyAccessToken = Jwts.builder()
                .setSubject("1")
                .claim("role", "USER")
                .setExpiration(new Date(System.currentTimeMillis() + 60_000))
                .signWith(new SecretKeySpec(TEST_KEY, "HmacSHA256"))
                .compact();
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/member/profile");
        request.addHeader("Authorization", "Bearer " + legacyAccessToken);
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        try {
            filter.doFilter(request, response, chain);

            assertThat(response.getStatus()).isEqualTo(200);
            verify(chain).doFilter(request, response);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    @DisplayName("배포 전 발급한 refresh token도 Bearer 인증을 거부한다")
    void doFilter_LegacyRefreshToken_ReturnsUnauthorized() throws Exception {
        JwtTokenFilter filter = new JwtTokenFilter(tokenProvider());
        String legacyRefreshToken = Jwts.builder()
                .setSubject("1")
                .setExpiration(new Date(System.currentTimeMillis() + 60_000))
                .signWith(new SecretKeySpec(TEST_KEY, "HmacSHA256"))
                .compact();
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/member/profile");
        request.addHeader("Authorization", "Bearer " + legacyRefreshToken);
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(401);
        verify(chain, never()).doFilter(request, response);
    }

    @Test
    @DisplayName("잘못된 JWT 형식은 기존과 같이 401 응답을 반환한다")
    void doFilter_MalformedJwt_ReturnsUnauthorized() throws Exception {
        JwtTokenProvider tokenProvider = mock(JwtTokenProvider.class);
        JwtTokenFilter filter = new JwtTokenFilter(tokenProvider);
        MockHttpServletRequest request = requestWithBearerToken();
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);
        when(tokenProvider.parseClaims("token"))
                .thenThrow(new MalformedJwtException("malformed"));

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(401);
        verify(chain, never()).doFilter(request, response);
    }

    @Test
    @DisplayName("JWT 처리 중 예상하지 못한 내부 예외는 상위 Filter로 전파한다")
    void doFilter_UnexpectedException_Propagates() {
        JwtTokenProvider tokenProvider = mock(JwtTokenProvider.class);
        JwtTokenFilter filter = new JwtTokenFilter(tokenProvider);
        MockHttpServletRequest request = requestWithBearerToken();
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);
        IllegalStateException exception = new IllegalStateException("internal failure");
        when(tokenProvider.parseClaims("token")).thenThrow(exception);

        assertThatThrownBy(() -> filter.doFilter(request, response, chain))
                .isSameAs(exception);
    }

    private MockHttpServletRequest requestWithBearerToken() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/member/profile");
        request.addHeader("Authorization", "Bearer token");
        return request;
    }

    private JwtTokenProvider tokenProvider() {
        return new JwtTokenProvider(Base64.getEncoder().encodeToString(TEST_KEY), 15, 10080);
    }
}
