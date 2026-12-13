package com.valanse.valanse.dto.Push;

import jakarta.validation.constraints.NotBlank;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * FCM 토큰만 담는 요청 DTO 코드입니다(회원 연결 해제 등).
 */
@Getter
@NoArgsConstructor
public class PushTokenRequest {
    @NotBlank(message = "FCM 토큰을 입력해주세요.")
    private String token;
}
