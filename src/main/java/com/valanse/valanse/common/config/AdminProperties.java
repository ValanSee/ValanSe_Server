package com.valanse.valanse.common.config;

import jakarta.validation.constraints.NotBlank;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;

/**
 * CMS 관리자 로그인 계정(admin.*)을 바인딩하는 프로퍼티 코드입니다.
 * username/password 는 필수이며 비어 있으면 기동이 실패합니다(미설정 시 추측 가능한 기본값으로 조용히 열리는 것을 방지).
 * 실제 값은 환경변수 ADMIN_USERNAME/ADMIN_PASSWORD(relaxed binding) 로 주입합니다.
 */
@Getter
@Setter
@Validated
@Component
@ConfigurationProperties(prefix = "admin")
public class AdminProperties {

    @NotBlank
    private String username;

    @NotBlank
    private String password;
}
