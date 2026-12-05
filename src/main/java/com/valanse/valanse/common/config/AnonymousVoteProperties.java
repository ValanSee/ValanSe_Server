package com.valanse.valanse.common.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 비회원(익명) 투표 설정(anonymous-vote.*)을 바인딩하는 프로퍼티 코드입니다.
 * ipSalt 는 환경변수 ANONYMOUS_VOTE_IP_SALT 로 주입합니다.
 */
@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "anonymous-vote")
public class AnonymousVoteProperties {

    private String ipSalt = "";

    // 같은 투표·같은 IP 해시로 최근 24시간 동안 허용하는 새 투표 수
    private int ipDailyLimit = 5;
}
