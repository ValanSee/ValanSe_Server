package com.valanse.valanse.common.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpMethod;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

import java.util.stream.Stream;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * AC-INFRA-406-005: SecurityConfig.securityFilterChain의 authorizeHttpRequests에 정의된
 * requestMatchers 규칙(anyRequest 포함) 중 "test" 프로파일에서 실제로 평가되는 모든 규칙을
 * (HTTP 메서드, 경로, 인증 상태) 조합별로 permit/deny/역할 요구 결과 매트릭스로 검증합니다.
 *
 * 각 규칙은 SecurityConfig의 선언 순서 그대로 한 행씩 대응하며, 비즈니스 로직의 응답 바디/상세
 * 상태 코드(404/400 등)는 검증 대상이 아닙니다 - 오직 보안 계층의 401/403 차단 여부만 봅니다.
 *
 * 범위 제한(의도적): SecurityConfig의 isProdProfile() 분기 중 prod 전용 Swagger denyAll() 규칙
 * (SWAGGER_ENDPOINTS, isProdProfile()==true일 때)은 이 테스트가 @ActiveProfiles("test")로 고정
 * 실행되는 한 절대 평가되지 않으므로 이 매트릭스의 범위 밖입니다. 이 분기는 이번 마이그레이션으로
 * 변경되지 않았고 마이그레이션 이전에도 테스트된 적이 없었으므로(SPEC-INFRA-406은 기존 동작 보존이
 * 목적이며 기존 커버리지 확장이 목적이 아님), 신규 테스트 인프라 추가 없이 범위 밖으로 명시합니다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class SecurityConfigOutcomeMatrixTest {

    @Autowired
    private MockMvc mockMvc;

    private enum Requirement {
        PERMIT_ALL,
        AUTHENTICATED,
        ADMIN_ONLY
    }

    private record Rule(String label, HttpMethod method, String path, Requirement requirement,
                         boolean unauthenticatedGetsUnauthorized) {

        Rule(String label, HttpMethod method, String path, Requirement requirement) {
            this(label, method, path, requirement, false);
        }

        @Override
        public String toString() {
            return label + " (" + method + " " + path + ")";
        }
    }

    /**
     * SecurityConfig.securityFilterChain의 authorizeHttpRequests 선언 순서와 1:1 대응되는
     * 전체 규칙 목록. 각 행은 실제 .requestMatchers(...) 호출 1건(또는 anyRequest() catch-all)을
     * 대표하는 (메서드, 경로) 조합입니다.
     */
    static Stream<Rule> rules() {
        return Stream.of(
                new Rule("swagger 문서 (non-prod)", HttpMethod.GET, "/v3/api-docs", Requirement.PERMIT_ALL),
                new Rule("CORS preflight", HttpMethod.OPTIONS, "/votes", Requirement.PERMIT_ALL),
                new Rule("공개 인증/헬스체크 API", HttpMethod.GET, "/health", Requirement.PERMIT_ALL),
                new Rule("페이지뷰 수집", HttpMethod.POST, "/analytics/events/page-view", Requirement.PERMIT_ALL),
                new Rule("관리자 MAU 조회", HttpMethod.GET, "/admin/analytics/mau", Requirement.ADMIN_ONLY),
                new Rule("관리자 댓글 조회", HttpMethod.GET, "/admin/comments", Requirement.ADMIN_ONLY),
                new Rule("퍼지 미리보기", HttpMethod.GET, "/admin/purge/preview", Requirement.ADMIN_ONLY),
                new Rule("콘텐츠 시드 실행", HttpMethod.POST, "/admin/content-seed/run", Requirement.ADMIN_ONLY),
                new Rule("댓글 시드 실행", HttpMethod.POST, "/admin/content-seed/comments/run", Requirement.ADMIN_ONLY),
                new Rule("검색어 수집", HttpMethod.POST, "/admin/search-keywords/collect", Requirement.ADMIN_ONLY),
                new Rule("데일리 투표 관리", HttpMethod.GET, "/admin/daily-votes/2026-01-01", Requirement.ADMIN_ONLY),
                new Rule("리포트 조회", HttpMethod.GET, "/report", Requirement.ADMIN_ONLY),
                new Rule("리포트 상세 조회", HttpMethod.GET, "/report/1", Requirement.ADMIN_ONLY),
                new Rule("칭호 관리자 목록", HttpMethod.GET, "/member/titles/admin", Requirement.ADMIN_ONLY),
                new Rule("칭호 생성", HttpMethod.POST, "/member/titles", Requirement.ADMIN_ONLY),
                new Rule("칭호 수정", HttpMethod.PATCH, "/member/titles/1", Requirement.ADMIN_ONLY),
                new Rule("칭호 삭제", HttpMethod.DELETE, "/member/titles/1", Requirement.ADMIN_ONLY),
                new Rule("내 투표 조회", HttpMethod.GET, "/votes/mine/created", Requirement.AUTHENTICATED, true),
                new Rule("투표 공개 조회", HttpMethod.GET, "/votes/999999", Requirement.PERMIT_ALL),
                new Rule("데일리 투표 공개 조회", HttpMethod.GET, "/daily-votes", Requirement.PERMIT_ALL),
                new Rule("랭킹 공개 조회", HttpMethod.GET, "/rankings/weekly", Requirement.PERMIT_ALL),
                new Rule("댓글 공개 조회", HttpMethod.GET, "/comments/999999", Requirement.PERMIT_ALL),
                new Rule("투표 생성", HttpMethod.POST, "/votes", Requirement.AUTHENTICATED),
                new Rule("익명 투표 참여", HttpMethod.POST, "/votes/1/vote-options/1/anonymous", Requirement.PERMIT_ALL),
                new Rule("익명 투표 소유권 주장", HttpMethod.POST, "/votes/anonymous/claim", Requirement.AUTHENTICATED),
                new Rule("투표 참여", HttpMethod.POST, "/votes/1/vote-options/1", Requirement.AUTHENTICATED),
                new Rule("댓글 작성", HttpMethod.POST, "/votes/1/comments", Requirement.AUTHENTICATED),
                new Rule("댓글 좋아요", HttpMethod.POST, "/comments/1/like", Requirement.AUTHENTICATED),
                new Rule("이미지 업로드", HttpMethod.POST, "/storage/images", Requirement.AUTHENTICATED),
                new Rule("투표 수정", HttpMethod.PUT, "/votes/1", Requirement.AUTHENTICATED),
                new Rule("댓글 수정", HttpMethod.PUT, "/comments/1", Requirement.AUTHENTICATED),
                new Rule("투표 삭제", HttpMethod.DELETE, "/votes/1", Requirement.AUTHENTICATED),
                new Rule("댓글 삭제", HttpMethod.DELETE, "/comments/1", Requirement.AUTHENTICATED),
                new Rule("투표 핀 고정", HttpMethod.PATCH, "/votes/1/pin", Requirement.ADMIN_ONLY),
                new Rule("회원 전용 API", HttpMethod.GET, "/member/profile", Requirement.AUTHENTICATED),
                new Rule("anyRequest catch-all", HttpMethod.GET, "/__no_matching_rule_probe__", Requirement.AUTHENTICATED)
        );
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @MethodSource("rules")
    @DisplayName("authorizeHttpRequests 규칙이 인증 상태별로 permit/deny를 올바르게 판정한다")
    void rule_EnforcesExpectedOutcome(Rule rule) throws Exception {
        switch (rule.requirement()) {
            case PERMIT_ALL -> assertPermitted(perform(rule, null));
            case AUTHENTICATED -> {
                if (rule.unauthenticatedGetsUnauthorized()) {
                    perform(rule, null).andExpect(status().isUnauthorized());
                } else {
                    perform(rule, null).andExpect(status().isForbidden());
                }
                assertPermitted(perform(rule, "USER"));
            }
            case ADMIN_ONLY -> {
                perform(rule, null).andExpect(status().isForbidden());
                perform(rule, "USER").andExpect(status().isForbidden());
                assertPermitted(perform(rule, "ADMIN"));
            }
        }
    }

    private ResultActions perform(Rule rule, String role) throws Exception {
        MockHttpServletRequestBuilder builder = request(rule.method(), rule.path());
        if (role != null) {
            builder = builder.with(user("outcome-matrix-tester").roles(role));
        }
        return mockMvc.perform(builder);
    }

    /**
     * 보안 계층이 요청을 차단하지 않았는지만 확인합니다. 404/400 등 비즈니스 로직 상태 코드는
     * 이 매트릭스 테스트의 검증 대상이 아니며, 오직 401/403(인증/인가 거부)이 아님을 봅니다.
     */
    private void assertPermitted(ResultActions result) throws Exception {
        result.andExpect(mvcResult -> {
            int statusCode = mvcResult.getResponse().getStatus();
            if (statusCode == 401 || statusCode == 403) {
                throw new AssertionError(
                        "보안 계층이 허용해야 할 요청을 차단했습니다 (status=" + statusCode + ")");
            }
        });
    }
}
