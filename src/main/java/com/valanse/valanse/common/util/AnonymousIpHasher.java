package com.valanse.valanse.common.util;

import com.valanse.valanse.common.config.AnonymousVoteProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * 원본 IP 를 저장하지 않기 위해 SHA-256(ip + salt) 소문자 hex 64자로 변환하는 코드입니다.
 */
@Component
@RequiredArgsConstructor
public class AnonymousIpHasher {

    private final AnonymousVoteProperties properties;

    public String hash(String ip) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest((ip + properties.getIpSalt()).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(bytes);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 을 사용할 수 없습니다.", e);
        }
    }
}
