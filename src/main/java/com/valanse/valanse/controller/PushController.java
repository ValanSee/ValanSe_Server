package com.valanse.valanse.controller;

import com.valanse.valanse.common.auth.SecurityUtils;
import com.valanse.valanse.domain.PushDevice;
import com.valanse.valanse.dto.Push.PushDeviceRequest;
import com.valanse.valanse.dto.Push.PushDeviceResponse;
import com.valanse.valanse.dto.Push.PushSettingsRequest;
import com.valanse.valanse.dto.Push.PushSettingsResponse;
import com.valanse.valanse.dto.Push.PushSettingsUpdateResponse;
import com.valanse.valanse.dto.Push.PushTokenRequest;
import com.valanse.valanse.service.PushService.PushDeviceService;
import com.valanse.valanse.service.PushService.PushSettingService;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 푸시 기기 등록과 알림 설정 API 를 제공하는 컨트롤러 코드입니다. 비로그인도 호출할 수 있고, 로그인 여부로 회원·비회원을 가릅니다.
 */
@RestController
@RequestMapping("/push")
@RequiredArgsConstructor
public class PushController {

    private final PushDeviceService deviceService;
    private final PushSettingService settingService;

    @Operation(
            summary = "푸시 기기 등록",
            description = "FCM 토큰으로 기기를 등록·갱신합니다. 로그인 상태면 현재 회원 소유가 되고(다른 회원 소유였어도 덮어씀), 비로그인이면 회원 연결이 끊긴 비회원 기기로 저장됩니다."
    )
    @PutMapping("/devices")
    public PushDeviceResponse registerDevice(@Valid @RequestBody PushDeviceRequest request) {
        PushDevice device = deviceService.register(SecurityUtils.currentMemberIdOrNull(), request);
        return new PushDeviceResponse(device.getId());
    }

    @Operation(summary = "푸시 기기 회원 연결 해제", description = "로그아웃 시 호출합니다. 토큰의 member_id 를 비웁니다. 만료된 access token 을 보내면 401 이므로 Authorization 헤더 없이 호출하세요(토큰 자체가 자격).")
    @DeleteMapping("/devices/member")
    public ResponseEntity<Void> unlinkMember(@Valid @RequestBody PushTokenRequest request) {
        deviceService.unlinkMember(SecurityUtils.currentMemberIdOrNull(), request.getToken());
        return ResponseEntity.noContent().build();
    }

    @Operation(
            summary = "알림 설정 조회",
            description = "로그인하면 회원 설정 {daily, comment, reply}(행이 없으면 기본값), 비로그인이면 토큰 기기의 {daily} 를 반환합니다. 비로그인에서 모르는 토큰이면 404 입니다."
    )
    @GetMapping("/settings")
    public PushSettingsResponse getSettings(@RequestParam(required = false) String token) {
        return settingService.get(SecurityUtils.currentMemberIdOrNull(), token);
    }

    @Operation(
            summary = "알림 설정 변경",
            description = "보낸 항목만 바꿉니다. daily 가 바뀌면 dailyChangedAt(KST)을 돌려줍니다. 비로그인이 comment/reply 를 보내면 400 입니다."
    )
    @PutMapping("/settings")
    public PushSettingsUpdateResponse updateSettings(@Valid @RequestBody PushSettingsRequest request) {
        return settingService.update(SecurityUtils.currentMemberIdOrNull(), request);
    }
}
