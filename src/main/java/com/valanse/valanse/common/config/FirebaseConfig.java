package com.valanse.valanse.common.config;

import com.google.auth.oauth2.GoogleCredentials;
import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseOptions;
import com.google.firebase.messaging.FirebaseMessaging;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Base64;

/**
 * push.enabled=true 일 때만 FirebaseApp·FirebaseMessaging 빈을 만듭니다.
 * 서비스 계정 JSON 은 base64 로 받으며, push.firebase-credentials-base64 또는 환경변수 FIREBASE_CREDENTIALS_BASE64 에서 읽습니다.
 */
@Configuration
@ConditionalOnProperty(prefix = "push", name = "enabled", havingValue = "true")
public class FirebaseConfig {

    @Bean
    public FirebaseApp firebaseApp(
            @Value("${push.firebase-credentials-base64:${FIREBASE_CREDENTIALS_BASE64:}}") String credentialsBase64
    ) throws IOException {
        if (credentialsBase64 == null || credentialsBase64.isBlank()) {
            throw new IllegalStateException("push.enabled=true 이면 push.firebase-credentials-base64 가 필요합니다.");
        }
        byte[] json = Base64.getDecoder().decode(credentialsBase64.trim());
        FirebaseOptions options = FirebaseOptions.builder()
                .setCredentials(GoogleCredentials.fromStream(new ByteArrayInputStream(json)))
                .build();
        return FirebaseApp.initializeApp(options);
    }

    @Bean
    public FirebaseMessaging firebaseMessaging(FirebaseApp firebaseApp) {
        return FirebaseMessaging.getInstance(firebaseApp);
    }
}
