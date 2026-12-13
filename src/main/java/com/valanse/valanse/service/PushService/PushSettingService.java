package com.valanse.valanse.service.PushService;

import com.valanse.valanse.common.api.ApiException;
import com.valanse.valanse.domain.MemberPushSetting;
import com.valanse.valanse.domain.PushDevice;
import com.valanse.valanse.dto.Push.PushSettingsRequest;
import com.valanse.valanse.dto.Push.PushSettingsResponse;
import com.valanse.valanse.dto.Push.PushSettingsUpdateResponse;
import com.valanse.valanse.repository.MemberPushSettingRepository;
import com.valanse.valanse.repository.PushDeviceRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

/**
 * 회원·비회원 푸시 알림 설정 조회와 변경을 담당하는 서비스 코드입니다.
 * 회원은 member_push_setting(행이 없으면 기본값), 비회원은 토큰으로 찾은 기기 행을 설정으로 씁니다.
 */
@Service
@Transactional
@RequiredArgsConstructor
public class PushSettingService {

    private static final ZoneOffset KST_OFFSET = ZoneOffset.ofHours(9);

    private final PushDeviceRepository deviceRepository;
    private final MemberPushSettingRepository settingRepository;
    private final Clock clock;

    @Transactional(readOnly = true)
    public PushSettingsResponse get(Long memberId, String token) {
        if (memberId != null) {
            MemberPushSetting setting = settingRepository.findById(memberId).orElseGet(() -> defaults(memberId));
            return new PushSettingsResponse(setting.isDailyEnabled(), setting.isCommentEnabled(), setting.isReplyEnabled());
        }
        return new PushSettingsResponse(findGuestDevice(token).isDailyEnabled(), null, null);
    }

    public PushSettingsUpdateResponse update(Long memberId, PushSettingsRequest request) {
        LocalDateTime now = LocalDateTime.now(clock.withZone(ZoneOffset.UTC));
        if (memberId != null) {
            return updateMember(memberId, request, now);
        }
        if (request.getComment() != null || request.getReply() != null) {
            throw new ApiException("비회원은 댓글·답글 알림을 설정할 수 없습니다.", HttpStatus.BAD_REQUEST);
        }
        PushDevice device = findGuestDevice(request.getToken());
        boolean dailyChanged = request.getDaily() != null && request.getDaily() != device.isDailyEnabled();
        if (dailyChanged) {
            device.changeDaily(request.getDaily(), now);
        }
        return new PushSettingsUpdateResponse(device.isDailyEnabled(), null, null, changedAt(dailyChanged, now));
    }

    /** 회원 탈퇴 시 알림 설정을 삭제합니다. */
    public void deleteForMember(Long memberId) {
        if (settingRepository.existsById(memberId)) {
            settingRepository.deleteById(memberId);
        }
    }

    private PushSettingsUpdateResponse updateMember(Long memberId, PushSettingsRequest request, LocalDateTime now) {
        MemberPushSetting setting = settingRepository.findById(memberId)
                .orElseGet(() -> settingRepository.save(defaults(memberId)));
        boolean dailyChanged = request.getDaily() != null && request.getDaily() != setting.isDailyEnabled();
        if (dailyChanged) {
            setting.changeDaily(request.getDaily(), now);
        }
        if (Boolean.FALSE.equals(request.getDaily())) {
            withdrawDeviceDaily(memberId, request.getToken(), now);
        }
        if (request.getComment() != null) {
            setting.changeComment(request.getComment());
        }
        if (request.getReply() != null) {
            setting.changeReply(request.getReply());
        }
        return new PushSettingsUpdateResponse(setting.isDailyEnabled(), setting.isCommentEnabled(),
                setting.isReplyEnabled(), changedAt(dailyChanged, now));
    }

    /**
     * 회원이 매일 알림을 끄면, 토큰으로 준 자기 기기에 남은 비회원 시절 동의도 철회합니다.
     * 그러지 않으면 로그아웃·탈퇴로 기기가 비회원으로 돌아갈 때 끈 사람에게 매일 알림이 다시 갑니다.
     */
    private void withdrawDeviceDaily(Long memberId, String token, LocalDateTime now) {
        if (token == null || token.isBlank()) {
            return;
        }
        deviceRepository.findByToken(token)
                .filter(device -> memberId.equals(device.getMemberId()) && device.isDailyEnabled())
                .ifPresent(device -> device.changeDaily(false, now));
    }

    /** 비로그인이 쓰는 기기 조회. 회원 소유 기기면 토큰만으로 설정을 건드릴 수 없으므로 403 입니다. */
    private PushDevice findGuestDevice(String token) {
        PushDevice device = findDevice(token);
        if (device.getMemberId() != null) {
            throw new ApiException("로그인이 필요한 기기입니다.", HttpStatus.FORBIDDEN);
        }
        return device;
    }

    private PushDevice findDevice(String token) {
        if (token == null || token.isBlank()) {
            throw new ApiException("등록된 기기를 찾을 수 없습니다.", HttpStatus.NOT_FOUND);
        }
        return deviceRepository.findByToken(token)
                .orElseThrow(() -> new ApiException("등록된 기기를 찾을 수 없습니다.", HttpStatus.NOT_FOUND));
    }

    private static MemberPushSetting defaults(Long memberId) {
        return MemberPushSetting.builder().memberId(memberId).build();
    }

    private static String changedAt(boolean changed, LocalDateTime nowUtc) {
        if (!changed) {
            return null;
        }
        return DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(nowUtc.atOffset(ZoneOffset.UTC).withOffsetSameInstant(KST_OFFSET));
    }
}
