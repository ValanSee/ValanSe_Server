package com.valanse.valanse.dto.Push;

import com.valanse.valanse.domain.enums.PushPlatform;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 푸시 기기 등록(PUT /push/devices) 요청 값을 전달하는 DTO 코드입니다.
 */
@Getter
@NoArgsConstructor
public class PushDeviceRequest {
    @NotBlank(message = "FCM 토큰을 입력해주세요.")
    @Size(max = 255, message = "FCM 토큰은 255자 이하로 입력해주세요.")
    private String token;

    @NotNull(message = "플랫폼을 입력해주세요.")
    private PushPlatform platform;

    private Integer appVersion;
}
