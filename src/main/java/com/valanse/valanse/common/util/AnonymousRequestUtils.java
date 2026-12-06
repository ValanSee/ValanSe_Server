package com.valanse.valanse.common.util;

import com.valanse.valanse.common.api.ApiException;
import com.valanse.valanse.common.message.VoteErrorMessage;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import org.springframework.http.HttpStatus;

import java.util.Optional;
import java.util.UUID;

/**
 * 비회원(익명) 투표 요청에서 익명 식별자와 클라이언트 IP 를 추출하는 유틸 코드입니다.
 */
public final class AnonymousRequestUtils {

    private AnonymousRequestUtils() {
    }

    /**
     * X-Anon-Id 헤더를 검증하고 소문자 표준 UUID 문자열로 반환합니다. 형식이 아니면 400 입니다.
     */
    public static String requireAnonId(String header) {
        return parseAnonId(header).orElseThrow(AnonymousRequestUtils::invalid);
    }

    /**
     * X-Anon-Id 헤더를 검증하되 예외를 던지지 않고, 형식이 아니면 빈 값을 반환합니다.
     */
    public static Optional<String> parseAnonId(String header) {
        if (header == null || header.isBlank()) {
            return Optional.empty();
        }
        String value = header.trim();
        if (value.length() != 36) {
            return Optional.empty();
        }
        try {
            return Optional.of(UUID.fromString(value).toString());
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    /**
     * X-Forwarded-For 의 마지막 값을 우선 사용하고, 없으면 원격 주소를 반환합니다.
     * 앞단 nginx 가 클라이언트가 보낸 값을 보존한 채 실제 접속 주소를 맨 뒤에 덧붙이므로,
     * 첫 값은 클라이언트가 임의로 바꿀 수 있어 IP 한도 우회에 쓰일 수 있습니다.
     */
    public static String clientIp(HttpServletRequest request) {
        // ForwardedHeaderFilter hides the header and rewrites remoteAddr to its first value.
        // Read the original request so nginx's appended (last) value remains available.
        HttpServletRequest original = request;
        while (original instanceof HttpServletRequestWrapper wrapper
                && wrapper.getRequest() instanceof HttpServletRequest nested) {
            original = nested;
        }
        String forwarded = original.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            String[] tokens = forwarded.split(",");
            for (int i = tokens.length - 1; i >= 0; i--) {
                String token = tokens[i].trim();
                if (!token.isEmpty()) {
                    return token;
                }
            }
        }
        return original.getRemoteAddr();
    }

    private static ApiException invalid() {
        return new ApiException(VoteErrorMessage.ANONYMOUS_ID_INVALID.message(), HttpStatus.BAD_REQUEST);
    }
}
