package com.valanse.valanse.service.PushService;

import com.valanse.valanse.common.config.PushProperties;
import com.valanse.valanse.domain.Comment;
import com.valanse.valanse.domain.Member;
import com.valanse.valanse.domain.MemberPushSetting;
import com.valanse.valanse.domain.PushDevice;
import com.valanse.valanse.domain.PushOutbox;
import com.valanse.valanse.domain.enums.PushStatus;
import com.valanse.valanse.domain.enums.PushType;
import com.valanse.valanse.repository.CommentRepository;
import com.valanse.valanse.repository.MemberBlockRepository;
import com.valanse.valanse.repository.MemberPushSettingRepository;
import com.valanse.valanse.repository.PushDeviceRepository;
import com.valanse.valanse.repository.PushOutboxCommentRepository;
import com.valanse.valanse.repository.PushOutboxRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.LinkedHashSet;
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
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");

    private final PushOutboxRepository outboxRepository;
    private final PushOutboxCommentRepository outboxCommentRepository;
    private final PushDeviceRepository deviceRepository;
    private final MemberPushSettingRepository settingRepository;
    private final CommentRepository commentRepository;
    private final MemberBlockRepository blockRepository;
    private final Optional<PushSender> pushSender;
    private final PushProperties properties;
    private final Clock clock;

    /**
     * 한 번의 발송 실행 결과.
     * @param attempted FCM 발송을 시도한 행 수(처리 중 예외가 난 행 포함)
     * @param succeeded 발송에 성공해 SENT 가 된 행 수
     */
    public record DispatchResult(int attempted, int succeeded) {
    }

    private enum Outcome { NOT_ATTEMPTED, SENT, NOT_DELIVERED }

    public DispatchResult dispatchDue() {
        if (!properties.isEnabled() || pushSender.isEmpty()) {
            return new DispatchResult(0, 0);
        }
        LocalDateTime now = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
        List<PushOutbox> due = outboxRepository.findDue(now, PageRequest.of(0, BATCH_SIZE));
        int attempted = 0;
        int succeeded = 0;
        for (PushOutbox row : due) {
            try {
                Outcome outcome = dispatch(row, now, pushSender.get());
                if (outcome != Outcome.NOT_ATTEMPTED) {
                    attempted++;
                }
                if (outcome == Outcome.SENT) {
                    succeeded++;
                }
            } catch (RuntimeException exception) {
                // 한 행의 실패가 나머지 행 발송을 막지 않게 한다. 실패한 시도로 세어 연속 실패 알림에 반영한다.
                attempted++;
                recoverAfterError(row, exception);
            }
        }
        return new DispatchResult(attempted, succeeded);
    }

    private Outcome dispatch(PushOutbox row, LocalDateTime now, PushSender sender) {
        Duration staleAfter = row.getType() == PushType.DAILY ? DAILY_STALE_AFTER : INTERACTION_STALE_AFTER;
        if (row.getSendAfter().isBefore(now.minus(staleAfter))) {
            return skip(row);
        }

        // 방해 금지: 쌓을 때 보정했어도 재시도·지연된 행이 밤에 나가지 않게 발송 시점에 다시 확인한다
        ZonedDateTime nowKst = now.atZone(ZoneOffset.UTC).withZoneSameInstant(KST);
        boolean quiet = QuietHours.blocksDispatch(nowKst);
        if (row.getType() == PushType.DAILY) {
            // 매일 알림은 그날 20:59 전에만 보낸다. 밤을 넘기면 다음 날 아침에 보내지 않고 버린다.
            LocalDate sendDate = row.getSendAfter().atZone(ZoneOffset.UTC).withZoneSameInstant(KST).toLocalDate();
            if (quiet || !sendDate.equals(nowKst.toLocalDate())) {
                return skip(row);
            }
        } else if (quiet) {
            row.deferTo(LocalDateTime.ofInstant(QuietHours.nextOpen(nowKst).toInstant(), ZoneOffset.UTC));
            outboxRepository.save(row);
            return Outcome.NOT_ATTEMPTED;
        }

        if (!stillAllowed(row) || sourceCommentWithdrawn(row)) {
            return skip(row);
        }

        List<PushDevice> devices = targetDevices(row);
        if (devices.isEmpty()) {
            return skip(row);
        }

        // 보내기 전에 시도 횟수를 먼저 저장한다. 발송 뒤 단계가 실패해도 한 행은 최대 MAX_ATTEMPTS 번만 나간다.
        row.claimAttempt();
        outboxRepository.save(row);

        List<String> tokens = devices.stream().map(PushDevice::getToken).toList();
        PushSender.SendResult result = sender.send(tokens, row.getTitle(), row.getBody(),
                Map.of("link", row.getLink(), "type", row.getType().name()));

        boolean sent = result.successCount() > 0;
        if (sent) {
            row.markSent(now);
        } else if (result.retryable()) {
            row.failIfExhausted(MAX_ATTEMPTS);
        } else {
            row.markSkipped();
        }
        outboxRepository.save(row);
        // 결과를 저장한 뒤에 지운다. 비회원 기기를 지우면 이 행도 CASCADE 로 지워지므로 순서가 중요하다.
        deleteInvalidTokens(devices, result.invalidTokens(), row);
        return sent ? Outcome.SENT : Outcome.NOT_DELIVERED;
    }

    private void deleteInvalidTokens(List<PushDevice> devices, List<String> invalidTokens, PushOutbox row) {
        if (invalidTokens.isEmpty()) {
            return;
        }
        try {
            devices.stream()
                    .filter(device -> invalidTokens.contains(device.getToken()))
                    .forEach(deviceRepository::delete);
        } catch (RuntimeException exception) {
            // 발송 결과는 이미 저장했다. 토큰은 다음 발송에서 다시 무효로 응답되면 그때 지운다.
            log.warn("무효 토큰 삭제 실패. outboxId={}", row.getId(), exception);
        }
    }

    /**
     * 행 처리 중 예외가 나면 DB 의 현재 상태를 다시 읽어, 시도 횟수를 다 쓴 PENDING 행은 FAILED 로 닫습니다.
     * 그 사이 행이 지워졌으면(기기·회원 삭제 CASCADE) 할 일이 없으므로 에러로 남기지 않습니다.
     */
    private void recoverAfterError(PushOutbox row, RuntimeException exception) {
        try {
            Optional<PushOutbox> current = outboxRepository.findById(row.getId());
            if (current.isEmpty()) {
                log.info("처리 중 푸시 대기 행이 지워졌습니다. outboxId={}", row.getId());
                return;
            }
            log.error("푸시 발송 중 오류. outboxId={}", row.getId(), exception);
            PushOutbox reloaded = current.get();
            if (reloaded.getStatus() == PushStatus.PENDING && reloaded.getAttempts() >= MAX_ATTEMPTS) {
                reloaded.failIfExhausted(MAX_ATTEMPTS);
                outboxRepository.save(reloaded);
            }
        } catch (RuntimeException recoveryFailure) {
            log.error("푸시 발송 오류 후 상태 복구 실패. outboxId={}", row.getId(), recoveryFailure);
        }
    }

    private Outcome skip(PushOutbox row) {
        row.markSkipped();
        outboxRepository.save(row);
        return Outcome.NOT_ATTEMPTED;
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

    /**
     * 댓글·답글 알림이 기다리는 사이 원 댓글이 삭제됐거나 받는 사람이 작성자를 차단했으면 true.
     * 묶인 행은 묶음에 포함된 댓글(push_outbox_comment)을 모두 확인해, 유효한 댓글이 하나도 남지 않았을 때만 true 입니다.
     * 댓글 기록이 없는 기존 행(이 표가 생기기 전에 쌓인 행)은 dedupe_key 의 원 댓글 id 로 확인합니다.
     */
    private boolean sourceCommentWithdrawn(PushOutbox row) {
        if (row.getType() == PushType.DAILY) {
            return false;
        }
        List<Long> commentIds = sourceCommentIds(row);
        return !commentIds.isEmpty() && commentIds.stream().allMatch(commentId -> commentWithdrawn(row, commentId));
    }

    private List<Long> sourceCommentIds(PushOutbox row) {
        LinkedHashSet<Long> ids = new LinkedHashSet<>(outboxCommentRepository.findCommentIdsByOutboxId(row.getId()));
        // 새 행은 원 댓글도 기록되어 있어 중복이 빠지고, 기록 전에 만들어진 묶음 행은 원 댓글이라도 함께 확인한다
        row.sourceCommentId().ifPresent(ids::add);
        return List.copyOf(ids);
    }

    /** 댓글이 없어졌거나(퍼지) 삭제됐거나, 받는 사람이 그 작성자를 차단했으면 true. */
    private boolean commentWithdrawn(PushOutbox row, Long commentId) {
        Optional<Comment> comment = commentRepository.findById(commentId);
        if (comment.isEmpty() || comment.get().getDeletedAt() != null) {
            return true;
        }
        Member writer = comment.get().getMember();
        return writer != null && row.getMemberId() != null
                && blockRepository.existsByBlockerIdAndBlockedId(row.getMemberId(), writer.getId());
    }

    private List<PushDevice> targetDevices(PushOutbox row) {
        if (row.getMemberId() != null) {
            return deviceRepository.findAllByMemberId(row.getMemberId());
        }
        return deviceRepository.findById(row.getDeviceId()).map(List::of).orElse(List.of());
    }
}
