package com.valanse.valanse.service.StreakService;

import com.valanse.valanse.domain.Member;
import com.valanse.valanse.domain.StreakReward;
import com.valanse.valanse.domain.Title;
import com.valanse.valanse.domain.enums.PointType;
import com.valanse.valanse.domain.enums.StreakRewardKind;
import com.valanse.valanse.dto.DailyVote.DailyVoteStreak;
import com.valanse.valanse.dto.DailyVote.DailyVoteStreak.StreakRewardItem;
import com.valanse.valanse.repository.DailyVoteParticipationRepository;
import com.valanse.valanse.repository.StreakRewardRepository;
import com.valanse.valanse.repository.TitleRepository;
import com.valanse.valanse.service.DailyVoteService.DailyVotePointEligibility;
import com.valanse.valanse.service.PointService.PointService;
import com.valanse.valanse.service.TitleService.TitleGrantService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/**
 * 오늘의 밸런스 연속 참여 보상(3일 5포인트, 7일 10포인트+칭호, 30일 30포인트+칭호)과 연속 현황을 담당하는 서비스 코드입니다.
 * 투표 트랜잭션 안에서 호출되므로 예외를 던지지 않도록 지급 자격과 이력 존재를 먼저 확인합니다.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class DailyVoteStreakService {

    /** 연속 일수 계산을 위해 거슬러 읽는 일수. 가장 긴 보상 단계(30일)보다 넉넉하다. */
    static final int LOOKBACK_DAYS = 40;

    /** 현황 표시용 연속 일수를 읽는 일수. 30일 이후에도 이어지는 연속을 정확히 보여주기 위해 길게 읽는다. */
    static final int DISPLAY_LOOKBACK_DAYS = 400;

    private static final List<Step> STEPS = List.of(
            new Step(3, StreakRewardKind.DAILY_VOTE_3, PointType.DAILY_STREAK_3, 5, null),
            new Step(7, StreakRewardKind.DAILY_VOTE_7, PointType.DAILY_STREAK_7, 10, "STREAK_DAILY_VOTE_7"),
            new Step(30, StreakRewardKind.DAILY_VOTE_30, PointType.DAILY_STREAK_30, 30, "STREAK_DAILY_VOTE_30"));

    private final DailyVoteParticipationRepository participationRepository;
    private final StreakRewardRepository streakRewardRepository;
    private final TitleRepository titleRepository;
    private final TitleGrantService titleGrantService;
    private final PointService pointService;
    private final DailyVotePointEligibility eligibility;
    private final StreakCalculator streakCalculator;

    /**
     * 그날 첫 참여 행이 저장된 직후 호출합니다. 그날까지의 연속 일수가 정확히 3·7·30이고 그날 같은 종류 이력이 없을 때만
     * 이력을 남기고 지급합니다. 자격이 없으면 이력만 0포인트로 남깁니다. 받은 보상 목록을 반환합니다.
     */
    @Transactional
    public List<StreakRewardItem> onFirstParticipation(Member member, LocalDate date) {
        int streak = streakCalculator.streakEndingAt(loadHistory(member.getId(), date, LOOKBACK_DAYS), date);
        Optional<Step> reached = STEPS.stream().filter(s -> s.day() == streak).findFirst();
        if (reached.isEmpty()) {
            return List.of();
        }
        Step step = reached.get();
        if (streakRewardRepository.existsByMember_IdAndKindAndAchievedDate(member.getId(), step.kind(), date)) {
            return List.of();
        }

        boolean eligible = eligibility.canReceive(member);
        int point = eligible ? step.point() : 0;
        Optional<Title> title = eligible && step.titleCode() != null
                ? titleGrantService.grantIfAbsent(member, step.titleCode())
                : Optional.empty();

        streakRewardRepository.save(StreakReward.builder()
                .member(member)
                .kind(step.kind())
                .achievedDate(date)
                .point(point)
                .titleId(title.map(Title::getId).orElse(null))
                .build());
        if (eligible) {
            pointService.givePoint(member.getId(), step.pointType());
        }
        return List.of(new StreakRewardItem(step.kind().name(), point, title.map(Title::getName).orElse(null)));
    }

    /**
     * 기준일의 연속 현황입니다. 기준일에 참여했으면 기준일부터, 아니면 전날부터 거꾸로 셉니다. 30일 이후엔 다음 단계가 없습니다.
     */
    public DailyVoteStreak status(Long memberId, LocalDate today, List<StreakRewardItem> rewardedNow) {
        List<LocalDate> history = loadHistory(memberId, today, DISPLAY_LOOKBACK_DAYS);
        int current = streakCalculator.currentStreak(history, today);
        DailyVoteStreak.Next next = STEPS.stream()
                .filter(s -> s.day() > current)
                .findFirst()
                .map(s -> new DailyVoteStreak.Next(s.day(), s.point(), titleName(s.titleCode())))
                .orElse(null);
        return new DailyVoteStreak(current, history.contains(today), next, rewardedNow);
    }

    private List<LocalDate> loadHistory(Long memberId, LocalDate date, int lookbackDays) {
        return participationRepository.findDistinctVoteDatesBetween(memberId, date.minusDays(lookbackDays), date);
    }

    private String titleName(String code) {
        if (code == null) {
            return null;
        }
        return titleRepository.findByCode(code).map(Title::getName).orElse(null);
    }

    private record Step(int day, StreakRewardKind kind, PointType pointType, int point, String titleCode) {
    }
}
