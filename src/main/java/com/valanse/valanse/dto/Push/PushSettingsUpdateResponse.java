package com.valanse.valanse.dto.Push;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * 알림 설정 변경 응답 DTO 코드입니다. dailyChangedAt 은 이번 요청에서 daily 가 바뀌었을 때만 KST(+09:00) 시각이 담기고, 아니면 null 입니다.
 */
public record PushSettingsUpdateResponse(
        boolean daily,
        @JsonInclude(JsonInclude.Include.NON_NULL) Boolean comment,
        @JsonInclude(JsonInclude.Include.NON_NULL) Boolean reply,
        String dailyChangedAt) {
}
