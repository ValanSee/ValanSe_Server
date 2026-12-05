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
 * ipSalt 가 비어 있으면 기동이 실패하는지(원본 IP 복원 방지) 검증합니다.
 */
class AnonymousVotePropertiesTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    ConfigurationPropertiesAutoConfiguration.class, ValidationAutoConfiguration.class))
            .withUserConfiguration(Config.class);

    @EnableConfigurationProperties(AnonymousVoteProperties.class)
    static class Config {
    }

    @Test
    @DisplayName("ipSalt 가 없으면 컨텍스트 기동 실패")
    void missingSalt_fails() {
        runner.run(ctx -> assertThat(ctx).hasFailed());
    }

    @Test
    @DisplayName("ipSalt 가 공백이면 컨텍스트 기동 실패")
    void blankSalt_fails() {
        runner.withPropertyValues("anonymous-vote.ip-salt= ").run(ctx -> assertThat(ctx).hasFailed());
    }

    @Test
    @DisplayName("ipSalt 가 있으면 바인딩 성공")
    void validSalt_binds() {
        runner.withPropertyValues("anonymous-vote.ip-salt=s3cret").run(ctx ->
                assertThat(ctx.getBean(AnonymousVoteProperties.class).getIpSalt()).isEqualTo("s3cret"));
    }
}
