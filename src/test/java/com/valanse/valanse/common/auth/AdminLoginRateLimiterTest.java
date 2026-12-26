package com.valanse.valanse.common.auth;

import com.valanse.valanse.common.config.AdminLoginRateLimitProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Redis 연결 없이(가짜 StringRedisTemplate) AdminLoginRateLimiter 의 판단·기록 로직을 검증합니다.
 * 실제 Redis에 의존하면 Redis가 없는 CI 환경에서 fail-open 으로 숨겨진 버그를 놓칠 수 있습니다.
 */
class AdminLoginRateLimiterTest {

    private StringRedisTemplate redisTemplate;
    private ValueOperations<String, String> valueOperations;
    private AdminLoginRateLimitProperties properties;
    private AdminLoginRateLimiter rateLimiter;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        redisTemplate = mock(StringRedisTemplate.class);
        valueOperations = mock(ValueOperations.class);
        properties = new AdminLoginRateLimitProperties();
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        rateLimiter = new AdminLoginRateLimiter(redisTemplate, properties);
    }

    @Test
    @DisplayName("실패 기록이 없으면 차단되지 않는다")
    void isBlocked_NoFailures_ReturnsFalse() {
        when(valueOperations.get("admin-login:fail:1.2.3.4")).thenReturn(null);

        assertThat(rateLimiter.isBlocked("1.2.3.4")).isFalse();
    }

    @Test
    @DisplayName("실패 횟수가 제한 미만이면 차단되지 않는다")
    void isBlocked_BelowLimit_ReturnsFalse() {
        when(valueOperations.get("admin-login:fail:1.2.3.4")).thenReturn("4");

        assertThat(rateLimiter.isBlocked("1.2.3.4")).isFalse();
    }

    @Test
    @DisplayName("실패 횟수가 제한 이상이면 차단된다")
    void isBlocked_AtOrAboveLimit_ReturnsTrue() {
        when(valueOperations.get("admin-login:fail:1.2.3.4")).thenReturn("5");

        assertThat(rateLimiter.isBlocked("1.2.3.4")).isTrue();
    }

    @Test
    @DisplayName("Redis 조회 실패 시 차단하지 않는다(fail-open)")
    void isBlocked_WhenRedisFails_FailsOpen() {
        when(valueOperations.get(anyString())).thenThrow(new RedisConnectionFailureException("down"));

        assertThat(rateLimiter.isBlocked("1.2.3.4")).isFalse();
    }

    @Test
    @DisplayName("실패를 기록하면 INCR·EXPIRE 를 하나의 Lua 스크립트로 원자적으로 실행한다")
    @SuppressWarnings("unchecked")
    void recordFailure_ExecutesAtomicScript() {
        rateLimiter.recordFailure("1.2.3.4");

        verify(redisTemplate).execute(
                any(RedisScript.class),
                eq(List.of("admin-login:fail:1.2.3.4")),
                eq(String.valueOf(Duration.ofMinutes(1).getSeconds()))
        );
    }

    @Test
    @DisplayName("Redis 실행 실패 시 예외를 전파하지 않는다(fail-open)")
    @SuppressWarnings("unchecked")
    void recordFailure_WhenRedisFails_DoesNotThrow() {
        when(redisTemplate.execute(any(RedisScript.class), anyList(), any()))
                .thenThrow(new RedisConnectionFailureException("down"));

        rateLimiter.recordFailure("1.2.3.4");
    }

    @Test
    @DisplayName("성공 시 실패 기록을 삭제한다")
    void reset_DeletesKey() {
        rateLimiter.reset("1.2.3.4");

        verify(redisTemplate).delete("admin-login:fail:1.2.3.4");
    }

    @Test
    @DisplayName("초기화 중 Redis 장애가 나도 예외를 전파하지 않는다")
    void reset_WhenRedisFails_DoesNotThrow() {
        when(redisTemplate.delete(anyString())).thenThrow(new RedisConnectionFailureException("down"));

        rateLimiter.reset("1.2.3.4");
    }
}
