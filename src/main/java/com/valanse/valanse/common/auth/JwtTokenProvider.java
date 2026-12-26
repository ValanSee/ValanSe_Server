package com.valanse.valanse.common.auth;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.spec.SecretKeySpec;
import java.security.Key;
import java.util.Base64;
import java.util.Date;
import java.util.Map;

@Component
/**
 * JWT access token과 refresh token 생성 및 검증을 담당하는 인증 유틸 코드입니다.
 * check: JWT secret은 코드/설정 파일에 고정하지 말고 외부 secret으로 주입해야 합니다.
 */
public class JwtTokenProvider {
    // 액세스 토큰 만료 시간 (분 단위)
    private final int accessTokenExpiration;   // 분 단위
    // 리프레시 토큰 만료 시간 (분 단위)
    private final int refreshTokenExpiration;
    // JWT 서명용 키 (HMAC-SHA256 알고리즘 사용)
    private final Key secretKey;

    // 생성자에서 application.yml 설정값을 주입받고 서명 키 생성
    /**
     * JwtTokenProvider 의존성을 주입하거나 객체를 초기화하는 생성자입니다.
     */
    public JwtTokenProvider(@Value("${jwt.secret}") String secretKey,
                            @Value("${jwt.access-token-expiration}") int accessTokenExpiration,
                            @Value("${jwt.refresh-token-expiration}") int refreshTokenExpiration) {
        this.accessTokenExpiration = accessTokenExpiration;
        this.refreshTokenExpiration = refreshTokenExpiration;
        this.secretKey = new SecretKeySpec(Base64.getDecoder().decode(secretKey), SignatureAlgorithm.HS256.getJcaName());
    }

    // Access Token 생성
    /**
     * 사용자 식별자와 role claim을 담은 access token을 생성하는 메서드입니다.
     */
    public String createAccessToken(Long userId, String role) {
        return createAccessToken(userId, role, accessTokenExpiration);
    }

    // Access Token 생성 (만료 시간 직접 지정 — 관리자 등 별도 정책이 필요할 때 사용)
    /**
     * 사용자 식별자와 role claim을 담은 access token을 지정된 만료 시간(분)으로 생성하는 메서드입니다.
     */
    public String createAccessToken(Long userId, String role, int expirationMinutes) {
        Claims claims = Jwts.claims().setSubject(String.valueOf(userId)); // subject에 userId 저장
        claims.put("role", role); // role 클레임 추가 (권한 확인용)
        claims.put("tokenType", "access");
        Date now = new Date();
        return Jwts.builder()
                .setClaims(claims) // 사용자 정보 넣기
                .setIssuedAt(now) // 발급 시간
                .setExpiration(new Date(now.getTime() + expirationMinutes * 60 * 1000L))
                .signWith(secretKey) // 시그니처
                .compact();  // 최종 JWT 문자열로 직렬화
    }

    // Refresh Token 생성
    /**
     * 사용자 식별자를 담은 refresh token을 생성하는 메서드입니다.
     */
    public String createRefreshToken(Long userId) {
        return createRefreshToken(userId, refreshTokenExpiration);
    }

    // Refresh Token 생성 (만료 시간 직접 지정 — 관리자 등 별도 정책이 필요할 때 사용)
    /**
     * 사용자 식별자를 담은 refresh token을 지정된 만료 시간(분)으로 생성하는 메서드입니다.
     */
    public String createRefreshToken(Long userId, int expirationMinutes) {
        Date now = new Date();
        return Jwts.builder()
                .setSubject(String.valueOf(userId)) // 유저 식별
                .claim("tokenType", "refresh")
                .setIssuedAt(now)
                .setExpiration(new Date(now.getTime() + expirationMinutes * 60 * 1000L))
                .signWith(secretKey)
                .compact();
    }

    // 액세스 + 리프레시 토큰을 한 번에 발급
    /**
     * access token과 refresh token을 한 번에 생성하는 메서드입니다.
     */
    public Map<String, String> createTokenPair(Long userId, String role) {
        String accessToken = createAccessToken(userId, role);
        String refreshToken = createRefreshToken(userId);  // 👈 수정된 버전 사용
        return Map.of(
                "accessToken", accessToken,
                "refreshToken", refreshToken
        );
    }

    // 액세스 + 리프레시 토큰을 한 번에 발급 (만료 시간 직접 지정 — 관리자 등 별도 정책이 필요할 때 사용)
    /**
     * access token과 refresh token을 지정된 만료 시간(분)으로 한 번에 생성하는 메서드입니다.
     */
    public Map<String, String> createTokenPair(Long userId, String role, int accessExpirationMinutes, int refreshExpirationMinutes) {
        String accessToken = createAccessToken(userId, role, accessExpirationMinutes);
        String refreshToken = createRefreshToken(userId, refreshExpirationMinutes);
        return Map.of(
                "accessToken", accessToken,
                "refreshToken", refreshToken
        );
    }

    // JWT에서 subject(userId)를 꺼내는 메서드
    /**
     * JWT에서 subject로 저장된 사용자 식별자를 추출하는 메서드입니다.
     */
    public String getSubject(String token) {
        return parseClaims(token).getSubject();
    }

    // JWT가 유효한지 확인하는 메서드
    /**
     * JWT 서명과 만료 여부를 검증하는 메서드입니다.
     */
    public boolean validateToken(String token) {
        try {
            parseClaims(token);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * JWT 서명과 만료 여부를 검증하고 claims를 반환하는 메서드입니다.
     */
    public Claims parseClaims(String token) {
        return Jwts.parserBuilder()
                .setSigningKey(secretKey)
                .build()
                .parseClaimsJws(token)
                .getBody();
    }

}
