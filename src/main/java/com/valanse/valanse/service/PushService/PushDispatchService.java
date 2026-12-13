package com.valanse.valanse.service.PushService;

import com.valanse.valanse.common.config.PushProperties;
import com.valanse.valanse.domain.MemberPushSetting;
import com.valanse.valanse.domain.PushDevice;
import com.valanse.valanse.domain.PushOutbox;
import com.valanse.valanse.domain.enums.PushType;
import com.valanse.valanse.repository.MemberPushSettingRepository;
import com.valanse.valanse.repository.PushDeviceRepository;
import com.valanse.valanse.repository.PushOutboxRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 시각이 된 push_outbox 행을 발송합니다. 발송 직전에 설정을 다시 확인하고, 너무 오래된 행은 보내지 않습니다.
 * FCM 호출을 트랜잭션 안에 두지 않으려고 행 단위로 저장합니다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PushDispatchService {

    static final int BATCH_SIZE = 200;
    static final int MAX_ATTEMPTS = 3;
    static final Duration DAILY_STALE_AFTER = Duration.ofHours(3);
    static final Duration INTERACTION_STALE_AFTER = Duration.ofHours(24);

    private final PushOutboxRepository outboxRepository;
    private final PushDeviceRepository deviceRepository;
    private final MemberPushSettingRepository settingRepository;
    private final Optional<PushSender> pushSender;
    private final PushProperties properties;
    private final Clock clock;

    /** 발송한(SENT) 행 수를 돌려줍니다. */
    public int dispatchDue() {
        if (!properties.isEnabled() || pushSender.isEmpty()) {
            return 0;
        }
        LocalDateTime now = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
        List<PushOutbox> due = outboxRepository.findDue(now, PageRequest.of(0, BATCH_SIZE));
        int sent = 0;
        for (PushOutbox row : due) {
            try {
                if (dispatch(row, now, pushSender.get())) {
                    sent++;
                }
            } catch (RuntimeException exception) {
                // 한 행의 실패가 나머지 행 발송을 막지 않게 한다. 행은 PENDING 으로 남아 다음 실행에서 재시도된다.
                log.error("푸시 발송 중 오류. outboxId={}", row.getId(), exception);
            }
        }
        return sent;
    }

    private boolean dispatch(PushOutbox row, LocalDateTime now, PushSender sender) {
        Duration staleAfter = row.getType() == PushType.DAILY ? DAILY_STALE_AFTER : INTERACTION_STALE_AFTER;
        if (row.getSendAfter().isBefore(now.minus(staleAfter)) || !stillAllowed(row)) {
            return skip(row);
        }

        List<PushDevice> devices = targetDevices(row);
        if (devices.isEmpty()) {
            return skip(row);
        }

        List<String> tokens = devices.stream().map(PushDevice::getToken).toList();
        PushSender.SendResult result = sender.send(tokens, row.getTitle(), row.getBody(),
                Map.of("link", row.getLink(), "type", row.getType().name()));

        if (!result.invalidTokens().isEmpty()) {
            devices.stream()
                    .filter(device -> result.invalidTokens().contains(device.getToken()))
                    .forEach(deviceRepository::delete);
        }

        if (result.successCount() > 0) {
            row.markSent(now);
            outboxRepository.save(row);
            return true;
        }
        if (result.retryable()) {
            row.recordFailure(MAX_ATTEMPTS);
        } else {
            row.markSkipped();
        }
        outboxRepository.save(row);
        return false;
    }

    private boolean skip(PushOutbox row) {
        row.markSkipped();
        outboxRepository.save(row);
        return false;
    }

    private boolean stillAllowed(PushOutbox row) {
        if (row.getMemberId() != null) {
            Optional<MemberPushSetting> setting = settingRepository.findById(row.getMemberId());
            return switch (row.getType()) {
                case DAILY -> setting.map(s -> s.isDailyEnabled() && s.getDailyConsentedAt() != null).orElse(false);
                case COMMENT -> setting.map(MemberPushSetting::isCommentEnabled).orElse(true);
                case REPLY -> setting.map(MemberPushSetting::isReplyEnabled).orElse(true);
            };
        }
        // 비회원 매일 알림: 기기가 아직 비회원이고 동의 상태여야 한다
        return row.getType() == PushType.DAILY && row.getDeviceId() != null
                && deviceRepository.findById(row.getDeviceId())
                .map(device -> device.getMemberId() == null && device.isDailyEnabled()
                        && device.getDailyConsentedAt() != null)
                .orElse(false);
    }

    private List<PushDevice> targetDevices(PushOutbox row) {
        if (row.getMemberId() != null) {
            return deviceRepository.findAllByMemberId(row.getMemberId());
        }
        return deviceRepository.findById(row.getDeviceId()).map(List::of).orElse(List.of());
    }
}
