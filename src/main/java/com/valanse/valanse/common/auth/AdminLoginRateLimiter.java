package com.valanse.valanse.common.auth;

import com.valanse.valanse.common.config.AdminLoginRateLimitProperties;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * 관리자 로그인 실패를 같은 IP 기준으로 세어, window 시간 내 maxAttempts 회를 넘으면 일시 차단하는
 * Redis 기반 rate limiter 코드입니다. Redis 장애 시에는 관리자 로그인 자체가 막히지 않도록 fail-open 으로 동작합니다.
 */
@Component
@RequiredArgsConstructor
public class AdminLoginRateLimiter {

    private static final Logger log = LoggerFactory.getLogger(AdminLoginRateLimiter.class);
    private static final String KEY_PREFIX = "admin-login:fail:";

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
     * 로그인 실패를 1회 기록하는 메서드입니다. 첫 실패일 때만 만료 시간을 건다.
     */
    public void recordFailure(String clientIp) {
        try {
            Long count = redisTemplate.opsForValue().increment(key(clientIp));
            if (count != null && count == 1L) {
                redisTemplate.expire(key(clientIp), properties.getWindow());
            }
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
