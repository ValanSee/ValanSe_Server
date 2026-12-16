package com.valanse.valanse.common.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.context.ConfigurationPropertiesAutoConfiguration;
import org.springframework.boot.autoconfigure.validation.ValidationAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * admin.username/admin.password 가 비어 있으면 기동이 실패하는지(추측 가능한 기본값으로
 * 조용히 열리는 것 방지) 검증합니다.
 */
class AdminPropertiesTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    ConfigurationPropertiesAutoConfiguration.class, ValidationAutoConfiguration.class))
            .withUserConfiguration(Config.class);

    @EnableConfigurationProperties(AdminProperties.class)
    static class Config {
    }

    @Test
    @DisplayName("username/password 가 없으면 컨텍스트 기동 실패")
    void missingCredentials_fails() {
        runner.run(ctx -> assertThat(ctx).hasFailed());
    }

    @Test
    @DisplayName("username 이 공백이면 컨텍스트 기동 실패")
    void blankUsername_fails() {
        runner.withPropertyValues("admin.username= ", "admin.password=s3cret")
                .run(ctx -> assertThat(ctx).hasFailed());
    }

    @Test
    @DisplayName("password 가 공백이면 컨텍스트 기동 실패")
    void blankPassword_fails() {
        runner.withPropertyValues("admin.username=admin", "admin.password= ")
                .run(ctx -> assertThat(ctx).hasFailed());
    }

    @Test
    @DisplayName("둘 다 있으면 바인딩 성공")
    void validCredentials_bind() {
        runner.withPropertyValues("admin.username=admin", "admin.password=s3cret")
                .run(ctx -> {
                    AdminProperties properties = ctx.getBean(AdminProperties.class);
                    assertThat(properties.getUsername()).isEqualTo("admin");
                    assertThat(properties.getPassword()).isEqualTo("s3cret");
                });
    }
}
