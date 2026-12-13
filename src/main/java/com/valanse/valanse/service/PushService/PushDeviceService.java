package com.valanse.valanse.service.PushService;

import com.valanse.valanse.domain.MemberPushSetting;
import com.valanse.valanse.domain.PushDevice;
import com.valanse.valanse.dto.Push.PushDeviceRequest;
import com.valanse.valanse.repository.MemberPushSettingRepository;
import com.valanse.valanse.repository.PushDeviceRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

/**
 * 푸시 기기(FCM 토큰) 등록과 회원 연결·해제를 담당하는 서비스 코드입니다.
 */
@Service
@Transactional
@RequiredArgsConstructor
public class PushDeviceService {

    private final PushDeviceRepository deviceRepository;
    private final MemberPushSettingRepository settingRepository;
    private final Clock clock;

    /**
     * 토큰으로 기기를 upsert 합니다. memberId 가 있으면 그 회원 소유로(다른 회원 소유였어도 덮어씀), null 이면 비회원으로 저장합니다.
     * 로그인 상태인데 회원 설정 행이 없으면 기기의 매일 알림 설정을 복사해 만듭니다.
     */
    public PushDevice register(Long memberId, PushDeviceRequest request) {
        LocalDateTime now = LocalDateTime.now(clock.withZone(ZoneOffset.UTC));
        PushDevice device = deviceRepository.findByToken(request.getToken())
                .orElseGet(() -> PushDevice.builder().token(request.getToken()).platform(request.getPlatform()).build());
        device.register(memberId, request.getPlatform(), request.getAppVersion(), now);
        device = deviceRepository.save(device);

        if (memberId != null && !settingRepository.existsById(memberId)) {
            settingRepository.save(MemberPushSetting.builder()
                    .memberId(memberId)
                    .dailyEnabled(device.isDailyEnabled())
                    .dailyConsentedAt(device.getDailyConsentedAt())
                    .build());
        }
        return device;
    }

    /**
     * 토큰의 회원 연결을 끊습니다. 로그인한 호출자(callerMemberId)는 자기 소유 기기만 끊을 수 있고, 아니면 아무 일도 하지 않습니다.
     * 비로그인(만료된 토큰으로 로그아웃)은 토큰 자체를 자격으로 보고 허용합니다. 모르는 토큰도 아무 일도 하지 않습니다.
     */
    public void unlinkMember(Long callerMemberId, String token) {
        deviceRepository.findByToken(token)
                .filter(device -> callerMemberId == null || callerMemberId.equals(device.getMemberId()))
                .ifPresent(PushDevice::unlinkMember);
    }

    /**
     * 회원 탈퇴 시 그 회원의 모든 기기 연결을 끊습니다. 비회원 기기로 돌아간 뒤 예전 비회원 동의로 매일 알림이
     * 다시 가지 않도록, 켜져 있던 기기의 매일 알림은 먼저 철회(daily_withdrawn_at = now)합니다.
     */
    public void unlinkAllForMember(Long memberId) {
        LocalDateTime now = LocalDateTime.now(clock.withZone(ZoneOffset.UTC));
        deviceRepository.findAllByMemberId(memberId).forEach(device -> {
            if (device.isDailyEnabled()) {
                device.changeDaily(false, now);
            }
            device.unlinkMember();
        });
    }
}
