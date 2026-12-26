package com.valanse.valanse.common.auth;

import com.valanse.valanse.common.message.AuthErrorMessage;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import jakarta.servlet.*;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * HTTP 요청이 컨트롤러에 도착하기 전에 JWT 유효성을 검사하는 필터
 *
 * 동작:
 * 1. Authorization 헤더에서 JWT 토큰 추출
 * 2. 토큰 유효성 검증
 * 3. 유효하면 SecurityContext에 인증 정보 설정
 * 4. 만료되거나 유효하지 않으면 401 반환 (프론트엔드 자동 갱신 트리거)
 */
@Component
@RequiredArgsConstructor
/**
 * HTTP 요청의 Bearer token을 검증하고 SecurityContext에 인증 정보를 주입하는 필터 코드입니다.
 */
public class JwtTokenFilter extends OncePerRequestFilter {

    private final JwtTokenProvider jwtTokenProvider;

    /**
     * 이 필터를 건너뛸 요청들
     *
     * 주의: SecurityConfig의 permitAll()과는 다름!
     * - shouldNotFilter: 토큰 검사 자체를 안 함
     * - SecurityConfig permitAll: 토큰 검사는 하되, 인증 없어도 통과
     */
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String uri = request.getRequestURI();

        // CORS Preflight
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            return true;
        }

        // 인증 관련 엔드포인트 (토큰 검사하면 순환 참조!)
        return uri.equals("/auth/kakao/login") ||
                uri.equals("/auth/admin/login") ||
                uri.equals("/auth/test/login") ||
                uri.equals("/auth/reissue") ||
                uri.equals("/error") ||
                uri.equals("/health") ||
                // Swagger
                uri.startsWith("/swagger-ui") ||
                uri.equals("/swagger-ui.html") ||
                uri.startsWith("/v3/api-docs") ||
                uri.startsWith("/swagger-resources") ||
                uri.startsWith("/webjars");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {

        String bearer = request.getHeader("Authorization");

        // ============================================
        // 토큰이 있을 때만 검증 시도
        // ============================================
        if (StringUtils.hasText(bearer) && bearer.startsWith("Bearer ")) {
            String jwtToken = bearer.substring(7);

            try {
                // 토큰 파싱 및 검증
                Claims claims = jwtTokenProvider.parseClaims(jwtToken);

                // 권한 정보 추출
                List<GrantedAuthority> authorities = new ArrayList<>();
                Object role = claims.get("role");
                Object tokenType = claims.get("tokenType");
                // 배포 전 access token은 tokenType이 없지만 role은 있다. 기존 refresh token은 둘 다 없다.
                if (role == null || !("access".equals(tokenType) || tokenType == null)) {
                    response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                    response.setContentType("application/json;charset=UTF-8");
                    response.getWriter().write(AuthErrorMessage.INVALID_TOKEN.tokenErrorResponse());
                    return;
                }
                authorities.add(new SimpleGrantedAuthority("ROLE_" + role));

                // 인증 객체 생성 및 SecurityContext에 설정
                UserDetails userDetails = new User(claims.getSubject(), "", authorities);
                SecurityContextHolder.getContext().setAuthentication(
                        new UsernamePasswordAuthenticationToken(
                                userDetails, jwtToken, userDetails.getAuthorities()
                        )
                );

            } catch (ExpiredJwtException e) {
                // ============================================
                // ✅ 만료된 토큰: 401 반환
                // ============================================
                // 프론트엔드 Axios Interceptor가 401을 감지하고
                // 자동으로 /auth/reissue 호출하여 토큰 갱신
                response.setStatus(HttpServletResponse.SC_UNAUTHORIZED); // 401
                response.setContentType("application/json;charset=UTF-8");
                response.getWriter().write(AuthErrorMessage.EXPIRED_TOKEN.tokenErrorResponse());
                return; // 필터 체인 중단!

            } catch (io.jsonwebtoken.security.SecurityException |
                     io.jsonwebtoken.MalformedJwtException e) {
                // ============================================
                // ✅ 유효하지 않은 토큰: 401 반환
                // ============================================
                response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                response.setContentType("application/json;charset=UTF-8");
                response.getWriter().write(AuthErrorMessage.INVALID_TOKEN.tokenErrorResponse());
                return;

            } catch (JwtException | IllegalArgumentException e) {
                // ============================================
                // ✅ 기타 JWT 형식/클레임 예외: 401 반환
                // ============================================
                response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                response.setContentType("application/json;charset=UTF-8");
                response.getWriter().write(AuthErrorMessage.TOKEN_ERROR.tokenErrorResponse());
                return;
            }
        }

        // ============================================
        // 다음 필터로 진행
        // ============================================
        // - 토큰이 없거나
        // - 토큰이 유효해서 인증 설정 완료
        filterChain.doFilter(request, response);
    }
}
