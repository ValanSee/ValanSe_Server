package com.valanse.valanse.common.auth;

import com.valanse.valanse.common.config.AdminLoginRateLimitProperties;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 관리자 로그인 실패를 같은 IP 기준으로 세어, window 시간 내 maxAttempts 회를 넘으면 일시 차단하는
 * Redis 기반 rate limiter 코드입니다. Redis 장애 시에는 관리자 로그인 자체가 막히지 않도록 fail-open 으로 동작합니다.
 */
@Component
@RequiredArgsConstructor
public class AdminLoginRateLimiter {

    private static final Logger log = LoggerFactory.getLogger(AdminLoginRateLimiter.class);
    private static final String KEY_PREFIX = "admin-login:fail:";
    // INCR 와 EXPIRE 를 한 번에 묶어 원자적으로 실행한다. 두 명령을 따로 보내면
    // INCR 직후 프로세스가 죽거나 EXPIRE 가 실패했을 때 키가 영영 만료되지 않아 해당 IP가 계속 차단될 수 있다.
    private static final DefaultRedisScript<Long> INCREMENT_AND_EXPIRE_SCRIPT = new DefaultRedisScript<>(
            """
            local count = redis.call('INCR', KEYS[1])
            if count == 1 then
                redis.call('EXPIRE', KEYS[1], ARGV[1])
            end
            return count
            """,
            Long.class
    );

    private final StringRedisTemplate redisTemplate;
    private final AdminLoginRateLimitProperties properties;

    /**
     * 같은 IP의 최근 실패 횟수가 제한을 넘었는지 확인하는 메서드입니다.
     */
    public boolean isBlocked(String clientIp) {
        try {
            String raw = redisTemplate.opsForValue().get(key(clientIp));
            return raw != null && Long.parseLong(raw) >= properties.getMaxAttempts();
        } catch (RuntimeException exception) {
            log.warn(
                    "Failed to check admin login rate limit; allowing request. failureType={}",
                    exception.getClass().getSimpleName()
            );
            return false;
        }
    }

    /**
     * 로그인 실패를 1회 기록하는 메서드입니다. INCR·EXPIRE 를 Lua 스크립트로 묶어 원자적으로 실행한다.
     */
    public void recordFailure(String clientIp) {
        try {
            redisTemplate.execute(
                    INCREMENT_AND_EXPIRE_SCRIPT,
                    List.of(key(clientIp)),
                    String.valueOf(properties.getWindow().getSeconds())
            );
        } catch (RuntimeException exception) {
            log.warn(
                    "Failed to record admin login failure. failureType={}",
                    exception.getClass().getSimpleName()
            );
        }
    }

    /**
     * 로그인 성공 시 같은 IP의 실패 기록을 초기화하는 메서드입니다.
     */
    public void reset(String clientIp) {
        try {
            redisTemplate.delete(key(clientIp));
        } catch (RuntimeException exception) {
            log.warn(
                    "Failed to reset admin login rate limit. failureType={}",
                    exception.getClass().getSimpleName()
            );
        }
    }

    private String key(String clientIp) {
        return KEY_PREFIX + clientIp;
    }
}
