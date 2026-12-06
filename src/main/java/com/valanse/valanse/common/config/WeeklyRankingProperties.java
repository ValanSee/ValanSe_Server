package com.valanse.valanse.common.config;

import jakarta.validation.constraints.NotBlank;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;

/**
 * 주간 랭킹 정산 스케줄러 설정(weekly-ranking.*)을 바인딩하는 프로퍼티 코드입니다.
 */
@Getter
@Setter
@Validated
@Component
@ConfigurationProperties(prefix = "weekly-ranking")
public class WeeklyRankingProperties {

    private boolean enabled = true;

    @NotBlank
    private String settleCron = "0 5 0 * * MON";

    @NotBlank
    private String safetyCron = "0 10 * * * *";

    // ClockConfig 의 Clock(Asia/Seoul)과 반드시 같은 값이어야 한다
    @NotBlank
    private String zone = "Asia/Seoul";
}
