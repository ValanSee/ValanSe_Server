package com.valanse.valanse.dto.Push;

import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 알림 설정 변경(PUT /push/settings) 요청 값을 전달하는 DTO 코드입니다. 보내지 않은 항목은 바꾸지 않습니다.
 */
@Getter
@NoArgsConstructor
public class PushSettingsRequest {
    @Size(max = 255, message = "FCM 토큰은 255자 이하로 입력해주세요.")
    private String token;
    private Boolean daily;
    private Boolean comment;
    private Boolean reply;
}
