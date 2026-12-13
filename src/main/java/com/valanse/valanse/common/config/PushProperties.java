package com.valanse.valanse.common.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 푸시 알림 설정(push.*)입니다. enabled=false(기본)면 대기열만 쌓고 FCM 으로 발송하지 않습니다.
 * 서비스 계정 키(push.firebase-credentials-base64)는 FirebaseConfig 가 읽습니다.
 */
@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "push")
public class PushProperties {

    private boolean enabled = false;
}
