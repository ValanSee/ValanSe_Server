package com.valanse.valanse.common.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * 관리자 로그인 실패 횟수 제한(admin-login-rate-limit.*)을 바인딩하는 프로퍼티 코드입니다.
 */
@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "admin-login-rate-limit")
public class AdminLoginRateLimitProperties {

    // 같은 IP 기준으로 window 시간 동안 허용하는 로그인 실패 횟수
    private int maxAttempts = 5;

    private Duration window = Duration.ofMinutes(1);
}
