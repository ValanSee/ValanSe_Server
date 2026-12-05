package com.valanse.valanse.common.config;

import jakarta.validation.constraints.NotBlank;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;

/**
 * 비회원(익명) 투표 설정(anonymous-vote.*)을 바인딩하는 프로퍼티 코드입니다.
 * ipSalt 는 필수이며 비어 있으면 기동이 실패합니다(솔트 없는 SHA-256 은 IPv4 를 무차별 대입으로 복원할 수 있음).
 * 운영에서는 환경변수 ANONYMOUS_VOTE_IP_SALT(relaxed binding) 또는 APPLICATION_PROPERTIES 시크릿의 anonymous-vote.ip-salt 로 주입합니다.
 */
@Getter
@Setter
@Validated
@Component
@ConfigurationProperties(prefix = "anonymous-vote")
public class AnonymousVoteProperties {

    @NotBlank
    private String ipSalt;

    // 같은 투표·같은 IP 해시로 최근 24시간 동안 허용하는 새 투표 수
    private int ipDailyLimit = 5;
}
