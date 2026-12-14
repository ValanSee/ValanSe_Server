package com.valanse.valanse.controller;

import com.valanse.valanse.common.api.ApiException;
import com.valanse.valanse.common.auth.JwtTokenProvider;
import com.valanse.valanse.domain.Member;
import com.valanse.valanse.domain.enums.Role;
import com.valanse.valanse.domain.enums.SocialType;
import com.valanse.valanse.repository.MemberRepository;
import com.valanse.valanse.service.RefreshTokenService.RefreshTokenServiceImpl;
import io.swagger.v3.oas.annotations.Hidden;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.Map;

/**
 * 테스트 서버 전용 로그인 — 카카오 로그인 없이 고정 테스트 회원으로 토큰을 발급한다.
 *
 * <p>auth.test-login.enabled=true 일 때만 빈이 생겨 엔드포인트가 존재한다 (기본값 false → 운영에는 없음, 404).
 * 요청 헤더 X-Test-Login-Key 가 auth.test-login.key 와 같아야 하며, 키가 비어 있으면 항상 거부한다.
 */
@Hidden
@RestController
@RequestMapping("/auth/test")
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "auth.test-login", name = "enabled", havingValue = "true")
public class TestLoginController {

    static final String TEST_SOCIAL_ID = "dev-test-login";
    private static final String TEST_NICKNAME = "테스트계정";

    private final MemberRepository memberRepository;
    private final JwtTokenProvider jwtTokenProvider;
    private final RefreshTokenServiceImpl refreshTokenService;

    @Value("${auth.test-login.key:}")
    private String loginKey;

    @Value("${jwt.refresh-token-expiration}")
    private int refreshTokenExpirationMinutes;

    @PostMapping("/login")
    @Transactional
    public ResponseEntity<Map<String, Object>> login(
            @RequestHeader(value = "X-Test-Login-Key", required = false) String key
    ) {
        if (!matchesKey(key)) {
            throw new ApiException("테스트 로그인 키가 올바르지 않습니다.", HttpStatus.UNAUTHORIZED);
        }

        Member member = memberRepository
                .findBySocialTypeAndSocialIdAndDeletedAtIsNull(SocialType.KAKAO, TEST_SOCIAL_ID)
                .orElseGet(() -> memberRepository.save(Member.builder()
                        .socialId(TEST_SOCIAL_ID)
                        .socialType(SocialType.KAKAO)
                        .role(Role.USER)
                        .name(TEST_NICKNAME)
                        .nickname(TEST_NICKNAME)
                        .build()));

        // 카카오 · Apple 로그인과 같은 응답 형식
        Map<String, String> jwtToken = jwtTokenProvider.createTokenPair(
                member.getId(),
                member.getRole().toString()
        );
        refreshTokenService.saveRefreshToken(
                member.getId().toString(),
                jwtToken.get("refreshToken"),
                refreshTokenExpirationMinutes * 60L * 1000L
        );

        Map<String, Object> loginInfo = new HashMap<>();
        loginInfo.put("id", member.getId());
        loginInfo.put("accessToken", jwtToken.get("accessToken"));
        loginInfo.put("refreshToken", jwtToken.get("refreshToken"));
        return ResponseEntity.ok(loginInfo);
    }

    /** 빈 키는 항상 거부, 비교는 시간 차이로 키가 새지 않게 상수 시간으로 */
    private boolean matchesKey(String key) {
        if (loginKey == null || loginKey.isBlank() || key == null) {
            return false;
        }
        return MessageDigest.isEqual(
                loginKey.getBytes(StandardCharsets.UTF_8),
                key.getBytes(StandardCharsets.UTF_8)
        );
    }
}
