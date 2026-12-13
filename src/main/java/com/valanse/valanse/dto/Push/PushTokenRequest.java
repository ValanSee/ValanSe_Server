package com.valanse.valanse.dto.Push;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * FCM 토큰만 담는 요청 DTO 코드입니다(회원 연결 해제 등).
 */
@Getter
@NoArgsConstructor
public class PushTokenRequest {
    @NotBlank(message = "FCM 토큰을 입력해주세요.")
    @Size(max = 255, message = "FCM 토큰은 255자 이하로 입력해주세요.")
    private String token;
}
