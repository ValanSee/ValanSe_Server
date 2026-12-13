package com.valanse.valanse.dto.Push;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * 알림 설정 조회 응답 DTO 코드입니다. 비회원은 comment, reply 가 null 이라 응답에서 빠집니다.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record PushSettingsResponse(boolean daily, Boolean comment, Boolean reply) {
}
