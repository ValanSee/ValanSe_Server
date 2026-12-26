package com.valanse.valanse.common.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 비회원 글쓰기 설정(anonymous-create.*)을 바인딩하는 프로퍼티 코드입니다.
 * 운영에서는 환경변수 ANONYMOUS_CREATE_ENABLED(relaxed binding)로 비상 스위치를 주입합니다.
 */
@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "anonymous-create")
public class AnonymousCreateProperties {

    // false 면 비회원 글 작성 API 가 403 을 돌려준다(비상 스위치)
    private boolean enabled = true;

    // 같은 anonymous_id 로 최근 24시간 동안 허용하는 글 수
    private int anonDailyLimit = 3;

    // 같은 IP 해시로 최근 24시간 동안 허용하는 비회원 글 수
    private int ipDailyLimit = 10;
}
