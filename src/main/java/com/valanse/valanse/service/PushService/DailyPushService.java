package com.valanse.valanse.service.PushService;

import com.valanse.valanse.domain.PushDevice;
import com.valanse.valanse.domain.PushOutbox;
import com.valanse.valanse.domain.enums.PushType;
import com.valanse.valanse.repository.AttendanceRepository;
import com.valanse.valanse.repository.MemberPushSettingRepository;
import com.valanse.valanse.repository.PushDeviceRepository;
import com.valanse.valanse.repository.PushOutboxRepository;
import com.valanse.valanse.service.StreakService.StreakCalculator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

/**
 * 매일 알림을 push_outbox 에 쌓습니다. 회원은 회원 단위, 연결 회원이 없는 기기는 기기 단위로 1행씩 쌓고,
 * 오늘 이미 출석한 회원은 제외합니다. 행마다 별도 트랜잭션(저장소 단위)이라 한 건의 중복 충돌이 나머지에 영향을 주지 않습니다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DailyPushService {

    static final String TITLE = "발란세";
    static final String LINK = "/?from=push&type=daily";
    static final String DEFAULT_BODY = "오늘의 밸런스 나왔어요. 지금 투표해 보세요";
    private static final int STREAK_PAGE_SIZE = 200;

    private final MemberPushSettingRepository settingRepository;
    private final PushDeviceRepository deviceRepository;
    private final PushOutboxRepository outboxRepository;
    private final AttendanceRepository attendanceRepository;
    private final StreakCalculator streakCalculator;
    private final Clock clock;

    /** 오늘 보낼 매일 알림을 쌓고, 새로 쌓은 행 수를 돌려줍니다. 이미 쌓인 대상은 건너뜁니다. */
    public int enqueueToday() {
        LocalDate today = LocalDate.now(clock);
        LocalDateTime sendAfter = LocalDateTime.now(clock.withZone(ZoneOffset.UTC));
        int queued = 0;

        for (Long memberId : settingRepository.findDailyTargetMemberIds()) {
            if (attendanceRepository.existsByMember_IdAndAttendDate(memberId, today)) {
                continue;
            }
            int streak = streakUpToYesterday(memberId, today);
            PushOutbox row = PushOutbox.builder()
                    .type(PushType.DAILY)
                    .memberId(memberId)
                    .groupKey(dedupeKey(today, "M", memberId))
                    .title(TITLE)
                    .body(streak >= 1
                            ? "오늘의 밸런스 나왔어요 · 출석 " + streak + "일째, 오늘도 이어가세요"
                            : DEFAULT_BODY)
                    .link(LINK)
                    .sendAfter(sendAfter)
                    .dedupeKey(dedupeKey(today, "M", memberId))
                    .build();
            if (save(row)) {
                queued++;
            }
        }

        for (PushDevice device : deviceRepository.findAllByMemberIdIsNullAndDailyEnabledTrueAndDailyConsentedAtIsNotNull()) {
            PushOutbox row = PushOutbox.builder()
                    .type(PushType.DAILY)
                    .deviceId(device.getId())
                    .groupKey(dedupeKey(today, "D", device.getId()))
                    .title(TITLE)
                    .body(DEFAULT_BODY)
                    .link(LINK)
                    .sendAfter(sendAfter)
                    .dedupeKey(dedupeKey(today, "D", device.getId()))
                    .build();
            if (save(row)) {
                queued++;
            }
        }
        return queued;
    }

    private int streakUpToYesterday(Long memberId, LocalDate today) {
        return streakCalculator.countStreakPaged(today.minusDays(1), STREAK_PAGE_SIZE, (before, pageSize) ->
                attendanceRepository.findAttendDatesUpTo(memberId, before, PageRequest.of(0, pageSize)));
    }

    /** 이미 쌓였거나(중복 키) 동시에 쌓인 경우 false. */
    private boolean save(PushOutbox row) {
        if (outboxRepository.existsByDedupeKey(row.getDedupeKey())) {
            return false;
        }
        try {
            outboxRepository.saveAndFlush(row);
            return true;
        } catch (DataIntegrityViolationException exception) {
            log.info("매일 알림이 이미 쌓여 있어 건너뜁니다. dedupeKey={}", row.getDedupeKey());
            return false;
        }
    }

    private static String dedupeKey(LocalDate today, String targetPrefix, Long id) {
        return "DAILY:" + today + ":" + targetPrefix + id;
    }
}
