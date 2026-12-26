package com.valanse.valanse.common.alert;

import com.valanse.valanse.service.ContentSeedService.ContentSeedBatchOutcome;
import com.valanse.valanse.service.ContentSeedService.ContentSeedItemFailure;
import com.valanse.valanse.service.ContentSeedService.ContentSeedRunResult;
import com.valanse.valanse.service.ContentSeedService.ContentSeedUsageSummary;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.HttpStatus;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.net.SocketTimeoutException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.ExpectedCount.once;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withNoContent;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;

class DiscordWebhookClientTest {

    @Test
    @DisplayName("서버 오류 이벤트를 멘션이 비활성화된 Discord embed로 전송한다")
    void send_PostsDiscordEmbedWithWaitEnabled() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

        DiscordAlertProperties properties = new DiscordAlertProperties();
        properties.setWebhookUrl("https://discord.test/api/webhooks/1/token");
        DiscordWebhookClient client = new DiscordWebhookClient(builder.build(), properties);

        server.expect(once(), requestTo("https://discord.test/api/webhooks/1/token?wait=true"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(content().json("""
                        {
                          "username": "ValanSe Error Alert",
                          "allowed_mentions": {"parse": []},
                          "embeds": [{
                            "title": "Server 500 Error",
                            "fields": [
                              {"name": "Environment", "value": "prod", "inline": true},
                              {"name": "Endpoint", "value": "POST /votes", "inline": false},
                              {"name": "Exception", "value": "IllegalStateException: boom", "inline": false},
                              {"name": "Trace ID", "value": "trace-1", "inline": false}
                            ]
                          }]
                        }
                        """, JsonCompareMode.LENIENT))
                .andRespond(withNoContent());

        IllegalStateException cause = new IllegalStateException("boom");
        client.send(new ServerErrorEvent(
                Instant.parse("2026-07-22T06:00:00Z"),
                "prod",
                500,
                "POST",
                "/votes",
                "IllegalStateException",
                "boom",
                "trace-1",
                cause
        ));

        server.verify();
    }

    @Test
    @DisplayName("웹훅 URL이 없으면 전송하지 않고 설정 오류를 반환한다")
    void send_WithoutWebhookUrl_ThrowsConfigurationError() {
        DiscordWebhookClient client = new DiscordWebhookClient(
                RestClient.create(),
                new DiscordAlertProperties()
        );

        assertThatThrownBy(() -> client.send(event()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("webhook URL");
    }

    @Test
    @DisplayName("Discord 5xx 응답은 지수 백오프로 재시도한다")
    void send_ServerErrors_RetriesWithExponentialBackoff() {
        TestClient testClient = testClient();

        testClient.server().expect(once(), requestTo(webhookUri())).andRespond(withServerError());
        testClient.server().expect(once(), requestTo(webhookUri()))
                .andRespond(withStatus(HttpStatus.BAD_GATEWAY));
        testClient.server().expect(once(), requestTo(webhookUri())).andRespond(withNoContent());

        testClient.client().send(event());

        assertThat(testClient.delays()).containsExactly(
                Duration.ofMillis(500),
                Duration.ofSeconds(1)
        );
        testClient.server().verify();
    }

    @Test
    @DisplayName("Discord 429 응답은 Retry-After 헤더를 따라 재시도한다")
    void send_TooManyRequests_UsesRetryAfterHeader() {
        TestClient testClient = testClient();

        testClient.server().expect(once(), requestTo(webhookUri()))
                .andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS)
                        .header(HttpHeaders.RETRY_AFTER, "1.25"));
        testClient.server().expect(once(), requestTo(webhookUri())).andRespond(withNoContent());

        testClient.client().send(event());

        assertThat(testClient.delays()).containsExactly(Duration.ofMillis(1_250));
        testClient.server().verify();
    }

    @Test
    @DisplayName("재시도 대상이 아닌 4xx 응답은 즉시 실패한다")
    void send_NonRetryableClientError_DoesNotRetry() {
        TestClient testClient = testClient();
        testClient.server().expect(once(), requestTo(webhookUri()))
                .andRespond(withStatus(HttpStatus.BAD_REQUEST));

        assertThatThrownBy(() -> testClient.client().send(event()))
                .isInstanceOf(HttpClientErrorException.BadRequest.class);

        assertThat(testClient.delays()).isEmpty();
        testClient.server().verify();
    }

    @Test
    @DisplayName("연결 또는 응답 타임아웃은 재시도한다")
    void send_NetworkTimeout_Retries() {
        TestClient testClient = testClient();

        testClient.server().expect(once(), requestTo(webhookUri()))
                .andRespond(withException(new SocketTimeoutException("timeout")));
        testClient.server().expect(once(), requestTo(webhookUri())).andRespond(withNoContent());

        testClient.client().send(event());

        assertThat(testClient.delays()).containsExactly(Duration.ofMillis(500));
        testClient.server().verify();
    }

    @Test
    @DisplayName("부분 완료된 콘텐츠 시드 실행 결과를 게시글 링크·거절 사유와 함께 전송한다")
    void send_ContentSeedPartialCompletion_PostsSummaryEmbed() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

        DiscordAlertProperties properties = new DiscordAlertProperties();
        properties.setWebhookUrl("https://discord.test/api/webhooks/1/token");
        DiscordWebhookClient client = new DiscordWebhookClient(builder.build(), properties);

        server.expect(once(), requestTo("https://discord.test/api/webhooks/1/token?wait=true"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(content().json("""
                        {
                          "username": "ValanSe Content Seed",
                          "allowed_mentions": {"parse": []},
                          "embeds": [{
                            "title": "콘텐츠 시드 실행 부분 완료",
                            "color": 15844367,
                            "fields": [
                              {"name": "트리거", "value": "SCHEDULED", "inline": true},
                              {"name": "환경", "value": "prod", "inline": true},
                              {"name": "게시글", "value": "2/3", "inline": true},
                              {"name": "상호작용", "value": "5/5", "inline": true},
                              {"name": "API 호출", "value": "2회", "inline": true},
                              {"name": "토큰 사용량", "value": "입력 1000 · 출력 500", "inline": true},
                              {"name": "예상 비용", "value": "$0.007000", "inline": true},
                              {"name": "소요 시간", "value": "65.4초", "inline": true},
                              {"name": "생성된 게시글", "value": "https://valanse.kr/votes/10\\nhttps://valanse.kr/votes/20", "inline": false},
                              {"name": "품질 거절 사유", "value": "제목 길이 위반 (1건)", "inline": false}
                            ]
                          }]
                        }
                        """, JsonCompareMode.LENIENT))
                .andRespond(withNoContent());

        ContentSeedRunResult result = new ContentSeedRunResult(
                List.of(new ContentSeedBatchOutcome(1L, 3, 2, List.of(
                        new ContentSeedItemFailure("d1", "제목 길이 위반")))),
                List.of(new ContentSeedBatchOutcome(1L, 5, 5, List.of())),
                new ContentSeedUsageSummary(2, 1000, 500, new BigDecimal("0.007000")),
                List.of(10L, 20L)
        );
        ContentSeedRunEvent event = ContentSeedRunEvent.completed(
                "prod", "SCHEDULED", Instant.parse("2026-07-22T06:00:00Z"), 65_432L, result, "https://valanse.kr");

        client.send(event);

        server.verify();
    }

    @Test
    @DisplayName("콘텐츠 시드 실행이 치명적 오류로 중단되면 오류 요약을 전송한다")
    void send_ContentSeedFatalError_PostsErrorEmbed() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

        DiscordAlertProperties properties = new DiscordAlertProperties();
        properties.setWebhookUrl("https://discord.test/api/webhooks/1/token");
        DiscordWebhookClient client = new DiscordWebhookClient(builder.build(), properties);

        server.expect(once(), requestTo("https://discord.test/api/webhooks/1/token?wait=true"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().json("""
                        {
                          "username": "ValanSe Content Seed",
                          "allowed_mentions": {"parse": []},
                          "embeds": [{
                            "title": "콘텐츠 시드 실행 실패",
                            "color": 15158332,
                            "fields": [
                              {"name": "트리거", "value": "ADMIN", "inline": true},
                              {"name": "환경", "value": "prod", "inline": true},
                              {"name": "오류", "value": "IllegalStateException: API Key 없음", "inline": false},
                              {"name": "소요 시간", "value": "0.5초", "inline": true}
                            ]
                          }]
                        }
                        """, JsonCompareMode.LENIENT))
                .andRespond(withNoContent());

        ContentSeedRunEvent event = ContentSeedRunEvent.fatal(
                "prod", "ADMIN", Instant.parse("2026-07-22T06:00:00Z"), 500L,
                new IllegalStateException("API Key 없음"));

        client.send(event);

        server.verify();
    }

    @Test
    @DisplayName("DailyVoteEvent payload에 질문과 날짜가 들어간다")
    void DailyVoteEvent_payload에_질문과_날짜가_들어간다() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

        DiscordAlertProperties properties = new DiscordAlertProperties();
        properties.setWebhookUrl("https://discord.test/api/webhooks/1/token");
        DiscordWebhookClient client = new DiscordWebhookClient(builder.build(), properties);

        server.expect(once(), requestTo("https://discord.test/api/webhooks/1/token?wait=true"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().json("""
                        {
                          "username": "ValanSe Daily Vote",
                          "allowed_mentions": {"parse": []},
                          "embeds": [{
                            "title": "오늘의 밸런스 선정",
                            "color": 3066993,
                            "fields": [
                              {"name": "날짜", "value": "2026-11-27", "inline": true},
                              {"name": "질문", "value": "짜장 vs 짬뽕", "inline": false},
                              {"name": "출처", "value": "AUTO", "inline": true}
                            ]
                          }]
                        }
                        """, JsonCompareMode.LENIENT))
                .andRespond(withNoContent());

        client.send(DailyVoteEvent.selected(java.time.LocalDate.of(2026, 11, 27), 10L, "짜장 vs 짬뽕", "AUTO"));

        server.verify();
    }

    @Test
    @DisplayName("후보가 없으면 빨간색 embed로 전송한다")
    void DailyVoteEvent_NO_CANDIDATE는_빨간색이다() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

        DiscordAlertProperties properties = new DiscordAlertProperties();
        properties.setWebhookUrl("https://discord.test/api/webhooks/1/token");
        DiscordWebhookClient client = new DiscordWebhookClient(builder.build(), properties);

        server.expect(once(), requestTo("https://discord.test/api/webhooks/1/token?wait=true"))
                .andExpect(content().json("""
                        {"embeds": [{"title": "오늘의 밸런스 후보 없음", "color": 15158332,
                          "fields": [{"name": "날짜", "value": "2026-11-27", "inline": true}]}]}
                        """, JsonCompareMode.LENIENT))
                .andRespond(withNoContent());

        client.send(DailyVoteEvent.noCandidate(java.time.LocalDate.of(2026, 11, 27)));

        server.verify();
    }

    @Test
    @DisplayName("정산 실패는 빨간색 embed로 전송한다")
    void DailyVoteEvent_SETTLE_FAILED는_빨간색이다() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

        DiscordAlertProperties properties = new DiscordAlertProperties();
        properties.setWebhookUrl("https://discord.test/api/webhooks/1/token");
        DiscordWebhookClient client = new DiscordWebhookClient(builder.build(), properties);

        server.expect(once(), requestTo("https://discord.test/api/webhooks/1/token?wait=true"))
                .andExpect(content().json("""
                        {"embeds": [{"title": "오늘의 밸런스 정산 실패", "color": 15158332,
                          "fields": [{"name": "날짜", "value": "2026-11-25", "inline": true},
                                     {"name": "상세", "value": "IllegalStateException: boom", "inline": false}]}]}
                        """, JsonCompareMode.LENIENT))
                .andRespond(withNoContent());

        client.send(DailyVoteEvent.settleFailed(java.time.LocalDate.of(2026, 11, 25), "IllegalStateException: boom"));

        server.verify();
    }

    @Test
    @DisplayName("주간 랭킹 정산 완료는 초록색 embed로 주차와 상세를 전송한다")
    void WeeklyRankingEvent_SETTLED는_초록색이다() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

        DiscordAlertProperties properties = new DiscordAlertProperties();
        properties.setWebhookUrl("https://discord.test/api/webhooks/1/token");
        DiscordWebhookClient client = new DiscordWebhookClient(builder.build(), properties);

        server.expect(once(), requestTo("https://discord.test/api/webhooks/1/token?wait=true"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().json("""
                        {
                          "username": "ValanSe Weekly Ranking",
                          "allowed_mentions": {"parse": []},
                          "embeds": [{
                            "title": "주간 랭킹 정산",
                            "color": 3066993,
                            "fields": [
                              {"name": "주차", "value": "2026-11-30", "inline": true},
                              {"name": "상세", "value": "1위 일등 · 120P · 보상 100P", "inline": false}
                            ]
                          }]
                        }
                        """, JsonCompareMode.LENIENT))
                .andRespond(withNoContent());

        client.send(WeeklyRankingEvent.settled(java.time.LocalDate.of(2026, 11, 30), "1위 일등 · 120P · 보상 100P"));

        server.verify();
    }

    @Test
    @DisplayName("주간 랭킹 정산 실패는 빨간색 embed로 전송한다")
    void WeeklyRankingEvent_FAILED는_빨간색이다() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

        DiscordAlertProperties properties = new DiscordAlertProperties();
        properties.setWebhookUrl("https://discord.test/api/webhooks/1/token");
        DiscordWebhookClient client = new DiscordWebhookClient(builder.build(), properties);

        server.expect(once(), requestTo("https://discord.test/api/webhooks/1/token?wait=true"))
                .andExpect(content().json("""
                        {"embeds": [{"title": "주간 랭킹 정산 실패", "color": 15158332,
                          "fields": [{"name": "주차", "value": "2026-11-30", "inline": true},
                                     {"name": "상세", "value": "IllegalStateException: boom", "inline": false}]}]}
                        """, JsonCompareMode.LENIENT))
                .andRespond(withNoContent());

        client.send(WeeklyRankingEvent.failed(java.time.LocalDate.of(2026, 11, 30), "IllegalStateException: boom"));

        server.verify();
    }

    private TestClient testClient() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        DiscordAlertProperties properties = new DiscordAlertProperties();
        properties.setWebhookUrl("https://discord.test/api/webhooks/1/token");
        List<Duration> delays = new ArrayList<>();
        DiscordWebhookClient client = new DiscordWebhookClient(builder.build(), properties, delays::add);
        return new TestClient(client, server, delays);
    }

    private String webhookUri() {
        return "https://discord.test/api/webhooks/1/token?wait=true";
    }

    private ServerErrorEvent event() {
        return new ServerErrorEvent(
                Instant.now(), "test", 500, "GET", "/boom",
                "RuntimeException", "boom", "trace-2", new RuntimeException("boom")
        );
    }

    private record TestClient(
            DiscordWebhookClient client,
            MockRestServiceServer server,
            List<Duration> delays
    ) {
    }
}
