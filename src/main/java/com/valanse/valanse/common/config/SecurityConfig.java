package com.valanse.valanse.common.config;

import com.valanse.valanse.common.auth.JwtTokenFilter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.DelegatingAuthenticationEntryPoint;
import org.springframework.security.web.authentication.Http403ForbiddenEntryPoint;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;

@Configuration
/**
 * Spring Security 인가 규칙, CORS, JWT 필터 체인을 구성하는 보안 설정 코드입니다.
 */
public class SecurityConfig {
    private static final String DEFAULT_PREVIEW_ORIGIN_PATTERN =
            "https://valanse-origin-repo-*-emithens-projects.vercel.app";

    private static final String[] SWAGGER_ENDPOINTS = {
            "/v3/api-docs/**",
            "/swagger-ui/**",
            "/swagger-ui.html",
            "/swagger-resources/**",
            "/webjars/**"
    };

    private final JwtTokenFilter jwtTokenFilter;
    private final Environment environment;
    // 테스트용 주석
    /**
     * SecurityConfig 의존성을 주입하거나 객체를 초기화하는 생성자입니다.
     */
    public SecurityConfig(JwtTokenFilter jwtTokenFilter, Environment environment) {
        this.jwtTokenFilter = jwtTokenFilter;
        this.environment = environment;
    }

    /**
     * SecurityConfig의 makePassword 기능을 수행하는 메서드입니다.
     */
    @Bean
    public PasswordEncoder makePassword() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }

    /**
     * SecurityConfig의 securityFilterChain 기능을 수행하는 메서드입니다.
     */
    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        return http
                .authorizeHttpRequests(auth -> {
                    if (isProdProfile()) {
                        auth.requestMatchers(SWAGGER_ENDPOINTS).denyAll();
                    } else {
                        auth.requestMatchers(SWAGGER_ENDPOINTS).permitAll();
                    }

                    auth
                        // Preflight (CORS)
                        .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()

                        // 공개 API
                        .requestMatchers(
                                "/auth/kakao/login",
                                "/auth/apple/login",
                                "/auth/admin/login",
                                "/auth/test/login",
                                "/auth/reissue",
                                "/health"
                        ).permitAll()

                        .requestMatchers(HttpMethod.POST, "/analytics/events/page-view").permitAll()
                        .requestMatchers(HttpMethod.GET, "/admin/analytics/mau").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.GET, "/admin/comments").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.GET, "/admin/purge/preview").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.POST, "/admin/content-seed/run").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.POST, "/admin/content-seed/comments/run").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.POST, "/admin/search-keywords/collect").hasRole("ADMIN")
                        .requestMatchers("/admin/daily-votes", "/admin/daily-votes/**").hasRole("ADMIN")
                        .requestMatchers("/admin/votes/**").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.GET, "/report").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.GET, "/report/**").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.GET, "/member/titles/admin").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.POST, "/member/titles").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.PATCH, "/member/titles/*").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.DELETE, "/member/titles/*").hasRole("ADMIN")

                        // ============================================
                        // HTTP 메서드별 설정 (중요! 순서 지키기!)
                        // ============================================

                        // 회원 전용 투표 조회
                        .requestMatchers("/votes/mine/**").authenticated()

                        // GET - 공개 (모든 사람이 볼 수 있음)
                        .requestMatchers(HttpMethod.GET, "/votes/**").permitAll()
                        .requestMatchers(HttpMethod.GET, "/daily-votes", "/daily-votes/**").permitAll()
                        .requestMatchers(HttpMethod.GET, "/rankings/**").permitAll()
                        .requestMatchers(HttpMethod.GET, "/comments/**").permitAll()

                        // POST - 인증 필요 (로그인해야 가능)
                        .requestMatchers(HttpMethod.POST, "/votes").authenticated()
                        .requestMatchers(HttpMethod.POST, "/votes/anonymous").permitAll()
                        .requestMatchers(HttpMethod.POST, "/votes/*/vote-options/*/anonymous").permitAll()
                        .requestMatchers(HttpMethod.POST, "/votes/anonymous/claim").authenticated()
                        .requestMatchers(HttpMethod.POST, "/votes/*/vote-options/*").authenticated()
                        .requestMatchers(HttpMethod.POST, "/votes/*/comments").authenticated()
                        .requestMatchers(HttpMethod.POST, "/comments/*/like").authenticated()
                        .requestMatchers(HttpMethod.POST, "/storage/images").authenticated()

                        // PUT - 인증 필요 (수정)
                        .requestMatchers(HttpMethod.PUT, "/votes/*").authenticated()
                        .requestMatchers(HttpMethod.PUT, "/comments/*").authenticated()

                        // DELETE - 인증 필요 (삭제)
                        .requestMatchers(HttpMethod.DELETE, "/votes/*/anonymous").permitAll()
                        .requestMatchers(HttpMethod.DELETE, "/votes/*").authenticated()
                        .requestMatchers(HttpMethod.DELETE, "/comments/*").authenticated()

                        // PATCH
                        .requestMatchers(HttpMethod.PATCH, "/votes/*/pin").hasRole("ADMIN")

                        // 푸시 기기 등록·설정 (비로그인 허용, 로그인 여부는 컨트롤러에서 판단)
                        .requestMatchers("/push/**").permitAll()

                        // 회원 관련
                        .requestMatchers("/member/**").authenticated()

                        // 나머지 모든 요청
                        .anyRequest().authenticated();
                })
                .cors(c -> c.configurationSource(corsConfigurationSource()))
                .csrf(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .exceptionHandling(exception -> exception.authenticationEntryPoint(authenticationEntryPoint()))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .addFilterBefore(jwtTokenFilter, UsernamePasswordAuthenticationFilter.class)
                .build();
    }

    private AuthenticationEntryPoint authenticationEntryPoint() {
        LinkedHashMap<RequestMatcher, AuthenticationEntryPoint> entryPoints = new LinkedHashMap<>();
        entryPoints.put(
                PathPatternRequestMatcher.withDefaults().matcher("/votes/mine/**"),
                new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)
        );
        entryPoints.put(
                new OrRequestMatcher(
                        PathPatternRequestMatcher.withDefaults().matcher("/attendance"),
                        PathPatternRequestMatcher.withDefaults().matcher("/attendance/**")),
                new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)
        );

        DelegatingAuthenticationEntryPoint entryPoint = new DelegatingAuthenticationEntryPoint(entryPoints);
        entryPoint.setDefaultEntryPoint(new Http403ForbiddenEntryPoint());
        return entryPoint;
    }

    /**
     * SecurityConfig의 corsConfigurationSource 기능을 수행하는 메서드입니다.
     */
    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration configuration = new CorsConfiguration();

        configuration.setAllowedOrigins(allowedOrigins());
        configuration.setAllowedOriginPatterns(allowedOriginPatterns());

        configuration.setAllowedMethods(Arrays.asList("GET", "POST", "PUT", "DELETE", "OPTIONS", "PATCH"));
        configuration.setAllowedHeaders(Arrays.asList("*"));
        configuration.setExposedHeaders(List.of("X-Trace-Id"));
        configuration.setAllowCredentials(true);
        configuration.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/member/titles", configuration);
        source.registerCorsConfiguration("/member/titles/**", configuration);
        source.registerCorsConfiguration("/**", configuration);
        return source;
    }

    private List<String> allowedOrigins() {
        if (isProdProfile()) {
            return List.of(
                    "https://valanse.kr",
                    "https://www.valanse.kr",
                    "https://valanse-cms.vercel.app"
            );
        }

        return Arrays.asList(
                "http://localhost:3000",
                "https://develop.valanse.kr",
                "https://develop-valanse-cms.vercel.app"
        );
    }

    private List<String> allowedOriginPatterns() {
        if (isProdProfile()) {
            return List.of();
        }

        return Arrays.asList(
                "http://localhost:*",
                "http://127.0.0.1:*",
                environment.getProperty("cors.preview-origin-pattern", DEFAULT_PREVIEW_ORIGIN_PATTERN)
        );
    }

    private boolean isProdProfile() {
        return Arrays.asList(environment.getActiveProfiles()).contains("prod");
    }
}
