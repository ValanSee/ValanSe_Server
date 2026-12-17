package com.valanse.valanse.service.ContentSeedService;

import com.valanse.valanse.common.alert.ContentSeedWeeklySummaryEvent;
import com.valanse.valanse.common.config.ContentSeedProperties;
import com.valanse.valanse.domain.ContentSeedExecution;
import com.valanse.valanse.domain.Member;
import com.valanse.valanse.domain.enums.ContentSeedExecutionStatus;
import com.valanse.valanse.domain.enums.ContentSeedExecutionType;
import com.valanse.valanse.repository.ContentSeedExecutionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

/**
 * 주 1회 그 주의 콘텐츠 시드 실행 계획 15행(게시글 5 + 댓글 10)을 미리 깔아 두는 계획 생성기입니다(SPEC-CONTENT-361 M3 / D6).
 * 콘텐츠는 여기서 생성하지 않습니다 - 각 행의 예약 시각이 지나면 {@link ContentSeedDispatcher} 가 한 틱에 1건씩 집어 처리합니다.
 *
 * <p>호출자({@link ContentSeedScheduler})가 기존 cron 자리(월 04:00 Asia/Seoul)와 기존 ShedLock 락
 * {@code contentSeedRun} 을 그대로 쓰므로, 계획 생성은 관리자 수동 실행과 상호 배제됩니다.
 * 디스패처만 전용 락을 씁니다(D5).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ContentSeedWeeklyPlanner {

    static final int POST_COUNT = 5;

    // 게시글 5건 × 글당 봇 댓글 상한(maxCommentsPerVote=2)이 이번 주 신규 글 기준
    // 보장 가능한 상한(10)이다. 과거에는 15였으나, 후보가 그 상한을 넘지 못해 매주
    // 일부 댓글 실행 행이 FAILED로 끝났다(#394). 상한에 맞춰 목표를 낮춘다.
    static final int COMMENT_COUNT = 10;

    /** 하루의 마지막 배정 가능 분. 날짜 경계를 넘지 않도록 23:59로 고정합니다. */
    private static final LocalTime LAST_SLOT_OF_DAY = LocalTime.of(23, 59);

    /** 취소 대상 상태. 조건부 UPDATE와 같은 집합이어야 중복 취소가 영향 행 0으로 무해해집니다. */
    private static final List<ContentSeedExecutionStatus> INCOMPLETE_STATUSES =
            List.of(ContentSeedExecutionStatus.PENDING, ContentSeedExecutionStatus.RUNNING);

    /** 같은 분에 두 건이 겹치지 않도록 다시 뽑아 보는 횟수. 소진하면 빈 분을 순차 탐색합니다. */
    private static final int SLOT_RETRY_LIMIT = 20;

    private final ContentSeedExecutionRepository executionRepository;
    private final BotAccountSelector botAccountSelector;
    private final ApplicationEventPublisher eventPublisher;
    private final ContentSeedProperties properties;

    private final Random random = new Random();

    /**
     * {@code now} 가 속한 주의 계획을 세웁니다. 지난 주차 미완료 행 취소 → 이번 주 20행 저장 → 지난 주차 요약 발송 순서입니다.
     *
     * <p><b>멱등</b>: 이번 주 행이 이미 있으면 아무것도 하지 않습니다. 재기동이나 중복 발화로 예약 시각·담당 봇을
     * 다시 추첨하면 이미 처리된 건과 계획이 어긋나므로, 재추첨 자체를 막는 쪽이 정답입니다(REQ-002).
     * 이 조기 반환 덕분에 요약 알림도 주당 1회만 나갑니다.
     */
    @Transactional
    public void plan(LocalDateTime now) {
        LocalDate weekStart = mondayOf(now.toLocalDate());
        if (executionRepository.existsByWeekStart(weekStart)) {
            log.info("이번 주 콘텐츠 시드 실행 계획이 이미 있어 재생성하지 않습니다. weekStart={}", weekStart);
            return;
        }

        cancelExpiredBefore(weekStart);

        List<Member> postBots = botAccountSelector.assignBotsEvenly(POST_COUNT);
        List<Member> commentBots = botAccountSelector.assignBotsEvenly(COMMENT_COUNT);
        if (postBots.isEmpty() || commentBots.isEmpty()) {
            log.warn("활성 봇이 없어 주간 콘텐츠 시드 실행 계획을 건너뜁니다. weekStart={}", weekStart);
            return;
        }

        List<LocalDate> candidateDates = candidateDates(weekStart, now);
        if (candidateDates.isEmpty()) {
            log.warn("배정 가능한 날짜가 없어 주간 콘텐츠 시드 실행 계획을 건너뜁니다. weekStart={}, now={}", weekStart, now);
            return;
        }

        executionRepository.saveAll(buildPlan(weekStart, now, candidateDates, postBots, commentBots));
        log.info("주간 콘텐츠 시드 실행 계획을 저장했습니다. weekStart={}, posts={}, comments={}",
                weekStart, POST_COUNT, COMMENT_COUNT);

        publishLastWeekSummary(weekStart.minusWeeks(1));
    }

    private List<ContentSeedExecution> buildPlan(
            LocalDate weekStart,
            LocalDateTime now,
            List<LocalDate> candidateDates,
            List<Member> postBots,
            List<Member> commentBots
    ) {
        // 분 단위 충돌 회피는 게시글·댓글을 합쳐 한 집합으로 본다 - 서로 다른 유형끼리도 같은 분에 겹칠 이유가 없다.
        Set<LocalDateTime> takenSlots = new HashSet<>();

        List<LocalDate> postDates = distinctDates(candidateDates, POST_COUNT);
        List<LocalDate> commentDates = cycledDates(candidateDates, COMMENT_COUNT);

        // 논쟁적 주제는 게시글 5건 중 정확히 1건(D1). 어느 글이 그 1건인지는 생성 시점에
        // ContentSeedSingleItemGenerator 가 이 플래그를 읽어 프롬프트 분기로 넘긴다.
        int controversialIndex = random.nextInt(POST_COUNT);
        Set<Integer> trendIndexes = pickTrendIndexes();

        List<ContentSeedExecution> rows = new ArrayList<>(POST_COUNT + COMMENT_COUNT);
        for (int i = 0; i < POST_COUNT; i++) {
            rows.add(pendingRow(
                    weekStart,
                    ContentSeedExecutionType.POST,
                    randomSlotOn(postDates.get(i), now, takenSlots),
                    postBots.get(i),
                    i == controversialIndex,
                    trendIndexes.contains(i)));
        }
        for (int i = 0; i < COMMENT_COUNT; i++) {
            rows.add(pendingRow(
                    weekStart,
                    ContentSeedExecutionType.COMMENT,
                    randomSlotOn(commentDates.get(i), now, takenSlots),
                    commentBots.get(i),
                    false,
                    false));
        }
        return rows;
    }

    /**
     * 트렌드 키워드를 시도할 게시글의 자리를 무작위로 고릅니다(D10). 실제 키워드는 여기서 고르지 않고
     * 실행 시점에 최신 수집 데이터에서 고릅니다 - 주초에 뽑아 두면 주 후반 실행 건이 낡은 키워드를 씁니다.
     * 상한이 게시글 수보다 크면 게시글 수로 자연 포화하고, 0이면 한 건도 고르지 않습니다.
     */
    private Set<Integer> pickTrendIndexes() {
        int cap = Math.min(properties.getTrendPostsPerWeek(), POST_COUNT);
        if (cap <= 0) {
            return Set.of();
        }
        List<Integer> slots = new ArrayList<>(POST_COUNT);
        for (int i = 0; i < POST_COUNT; i++) {
            slots.add(i);
        }
        Collections.shuffle(slots);
        return new HashSet<>(slots.subList(0, cap));
    }

    private ContentSeedExecution pendingRow(
            LocalDate weekStart,
            ContentSeedExecutionType executionType,
            LocalDateTime scheduledAt,
            Member bot,
            boolean controversial,
            boolean trendAttempt
    ) {
        return ContentSeedExecution.builder()
                .weekStart(weekStart)
                .executionType(executionType)
                .scheduledAt(scheduledAt)
                .botMemberId(bot.getId())
                .status(ContentSeedExecutionStatus.PENDING)
                .attemptCount(0)
                .isTrendAttempt(trendAttempt)
                .isControversialPost(controversial)
                .build();
    }

    /**
     * 지난 주차 미완료 행을 취소합니다. 행마다 새 {@code claim_token} 을 발급하는 것이 핵심입니다 -
     * 그 행을 선점한 채 AI 생성 중인 작업자가 나중에 돌아와 옛 토큰으로 저장하는 경로를 막는 보조 방어선입니다(D3).
     * 일괄 UPDATE로 한 토큰을 공유시키면 fencing 의미가 사라지므로 행별로 호출합니다(주당 20행 이하).
     */
    private void cancelExpiredBefore(LocalDate weekStart) {
        List<ContentSeedExecution> expired =
                executionRepository.findByWeekStartLessThanAndStatusIn(weekStart, INCOMPLETE_STATUSES);
        if (expired.isEmpty()) {
            return;
        }

        for (ContentSeedExecution row : expired) {
            executionRepository.cancel(row.getId(), UUID.randomUUID().toString());
        }
        log.info("지난 주차 미완료 실행 행을 취소했습니다. count={}, weekStart<{}", expired.size(), weekStart);
    }

    private void publishLastWeekSummary(LocalDate lastWeekStart) {
        List<ContentSeedExecution> rows = executionRepository.findByWeekStartOrderByScheduledAtAsc(lastWeekStart);
        eventPublisher.publishEvent(new ContentSeedWeeklySummaryEvent(
                lastWeekStart,
                countOf(rows, ContentSeedExecutionStatus.COMPLETED),
                countOf(rows, ContentSeedExecutionStatus.FAILED),
                countOf(rows, ContentSeedExecutionStatus.CANCELLED),
                rows.size()));
    }

    private long countOf(List<ContentSeedExecution> rows, ContentSeedExecutionStatus status) {
        return rows.stream().filter(row -> row.getStatus() == status).count();
    }

    /**
     * 배정 가능한 날짜 목록입니다. <b>후보 구간의 시작은 "그 주 월요일 00:00"이 아니라 계획 생성 시각</b>입니다(REQ-003) -
     * 월요일 04:00에 계획을 세우면서 그날 01:00 슬롯을 뽑으면 그 행은 태어나는 순간 이미 밀린 건이 되어
     * 디스패처 첫 틱에 즉시 집혀 가고, 주중 분산이라는 목적 자체가 깨집니다.
     */
    private List<LocalDate> candidateDates(LocalDate weekStart, LocalDateTime now) {
        List<LocalDate> dates = new ArrayList<>(7);
        for (int day = 0; day < 7; day++) {
            LocalDate date = weekStart.plusDays(day);
            if (!slotLowerBound(date, now).isAfter(date.atTime(LAST_SLOT_OF_DAY))) {
                dates.add(date);
            }
        }
        return dates;
    }

    /** 그 날짜에서 배정 가능한 가장 이른 분. 계획 생성 시각과 같은 분도 제외해 "반드시 미래"를 보장합니다. */
    private LocalDateTime slotLowerBound(LocalDate date, LocalDateTime now) {
        LocalDateTime startOfDay = date.atStartOfDay();
        return startOfDay.isAfter(now) ? startOfDay : now.truncatedTo(ChronoUnit.MINUTES).plusMinutes(1);
    }

    /** 게시글용 - 서로 다른 날짜를 뽑는다(AC-002). 후보가 모자라면 중복을 허용해 고르게 돌린다. */
    private List<LocalDate> distinctDates(List<LocalDate> candidateDates, int count) {
        if (candidateDates.size() < count) {
            return cycledDates(candidateDates, count);
        }
        List<LocalDate> pool = new ArrayList<>(candidateDates);
        Collections.shuffle(pool);
        return new ArrayList<>(pool.subList(0, count));
    }

    /**
     * 댓글용 - 섞은 후보 날짜를 순회해 배정한다. 날짜 중복은 허용하지만 모든 후보 날짜를 한 바퀴 돌므로
     * 후보가 3일 이상이면 분산 날짜 수도 3 이상이 구조적으로 보장된다(AC-002).
     */
    private List<LocalDate> cycledDates(List<LocalDate> candidateDates, int count) {
        List<LocalDate> pool = new ArrayList<>(candidateDates);
        Collections.shuffle(pool);
        List<LocalDate> dates = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            dates.add(pool.get(i % pool.size()));
        }
        return dates;
    }

    private LocalDateTime randomSlotOn(LocalDate date, LocalDateTime now, Set<LocalDateTime> takenSlots) {
        LocalDateTime lower = slotLowerBound(date, now);
        int span = (int) ChronoUnit.MINUTES.between(lower, date.atTime(LAST_SLOT_OF_DAY));

        for (int attempt = 0; attempt < SLOT_RETRY_LIMIT; attempt++) {
            LocalDateTime slot = lower.plusMinutes(random.nextInt(span + 1));
            if (takenSlots.add(slot)) {
                return slot;
            }
        }
        // 재추첨으로 못 피했으면 빈 분을 순차 탐색한다(하루 1,440분 대비 주당 20건이므로 실질적으로 항상 찾는다).
        for (int minute = 0; minute <= span; minute++) {
            LocalDateTime slot = lower.plusMinutes(minute);
            if (takenSlots.add(slot)) {
                return slot;
            }
        }
        return lower;
    }

    // 주차 경계는 BotAccountSelector와 같은 정책(그 날짜가 속한 주의 월요일)을 쓴다.
    private LocalDate mondayOf(LocalDate date) {
        return date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
    }
}
