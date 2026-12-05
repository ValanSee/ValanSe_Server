package com.valanse.valanse.common.util;

import com.valanse.valanse.common.api.ApiException;
import com.valanse.valanse.common.message.VoteErrorMessage;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;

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
        if (header == null || header.isBlank()) {
            throw invalid();
        }
        String value = header.trim();
        if (value.length() != 36) {
            throw invalid();
        }
        try {
            return UUID.fromString(value).toString();
        } catch (IllegalArgumentException e) {
            throw invalid();
        }
    }

    /**
     * X-Forwarded-For 의 첫 값을 우선 사용하고, 없으면 원격 주소를 반환합니다.
     */
    public static String clientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            String first = forwarded.split(",")[0].trim();
            if (!first.isEmpty()) {
                return first;
            }
        }
        return request.getRemoteAddr();
    }

    private static ApiException invalid() {
        return new ApiException(VoteErrorMessage.ANONYMOUS_ID_INVALID.message(), HttpStatus.BAD_REQUEST);
    }
}
