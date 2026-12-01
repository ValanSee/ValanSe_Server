package com.valanse.valanse.service.StreakService;

import com.valanse.valanse.common.api.ApiException;
import com.valanse.valanse.common.message.AttendanceErrorMessage;
import com.valanse.valanse.common.message.MemberErrorMessage;
import com.valanse.valanse.domain.Attendance;
import com.valanse.valanse.domain.Member;
import com.valanse.valanse.domain.StreakReward;
import com.valanse.valanse.domain.enums.PointType;
import com.valanse.valanse.domain.enums.StreakRewardKind;
import com.valanse.valanse.dto.Attendance.AttendanceRewardResponse;
import com.valanse.valanse.dto.Attendance.AttendanceStatusResponse;
import com.valanse.valanse.repository.AttendanceRepository;
import com.valanse.valanse.repository.MemberRepository;
import com.valanse.valanse.repository.StreakRewardRepository;
import com.valanse.valanse.service.DailyVoteService.DailyVotePointEligibility;
import com.valanse.valanse.service.PointService.PointService;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/**
 * 출석 현황 조회와 출석 체크(1포인트, 7일 주간 보너스, 한 달 개근 보너스)를 담당하는 서비스 구현체 코드입니다.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class AttendanceServiceImpl implements AttendanceService {

    static final int DEFAULT_RANGE_DAYS = 14;
    static final int MAX_RANGE_DAYS = 62;
    /** 연속 일수를 페이지 단위로 셀 때 한 번에 읽는 날짜 수. */
    static final int STREAK_PAGE_SIZE = 200;
    static final int WEEK_UNIT = 7;
    static final int WEEK_BONUS_POINT = 5;
    static final int MONTH_BONUS_POINT = 20;

    private final AttendanceRepository attendanceRepository;
    private final StreakRewardRepository streakRewardRepository;
    private final MemberRepository memberRepository;
    private final PointService pointService;
    private final DailyVotePointEligibility eligibility;
    private final StreakCalculator streakCalculator;
    private final Clock clock;

    @Override
    public AttendanceStatusResponse getStatus(Long memberId, LocalDate from, LocalDate to) {
        LocalDate today = LocalDate.now(clock);
        LocalDate rangeTo = to == null ? today : to;
        LocalDate rangeFrom = from == null ? rangeTo.minusDays(DEFAULT_RANGE_DAYS - 1) : from;
        if (rangeFrom.isAfter(rangeTo) || ChronoUnit.DAYS.between(rangeFrom, rangeTo) + 1 > MAX_RANGE_DAYS) {
            throw new ApiException(AttendanceErrorMessage.ATTENDANCE_RANGE_INVALID.message(), HttpStatus.BAD_REQUEST);
        }
        List<LocalDate> days = attendanceRepository.findAttendDatesBetween(memberId, rangeFrom, rangeTo);
        return buildStatus(memberId, today, days, null);
    }

    @Override
    @Transactional
    public AttendanceStatusResponse attend(Long memberId) {
        LocalDate today = LocalDate.now(clock);
        if (attendanceRepository.existsByMember_IdAndAttendDate(memberId, today)) {
            return currentStatus(memberId, today, null);
        }

        Member member = memberRepository.findById(memberId)
                .orElseThrow(() -> new ApiException(MemberErrorMessage.MEMBER_NOT_FOUND.message(), HttpStatus.NOT_FOUND));
        boolean eligible = eligibility.canReceive(member);

        // 동시 중복 요청은 unique 제약에서 걸린다. 트랜잭션이 롤백되므로 지급은 일어나지 않고, 클라이언트는 현황을 다시 조회한다.
        try {
            attendanceRepository.saveAndFlush(Attendance.builder()
                    .member(member).attendDate(today).point(eligible ? 1 : 0).build());
        } catch (DataIntegrityViolationException e) {
            throw new ApiException(AttendanceErrorMessage.ATTENDANCE_ALREADY_PROCESSED.message(), HttpStatus.CONFLICT);
        }

        int total = 0;
        List<AttendanceRewardResponse.Bonus> bonuses = new ArrayList<>();
        if (eligible) {
            pointService.givePoint(memberId, PointType.ATTENDANCE);
            total += 1;
        }

        List<LocalDate> monthHistory = loadMonthHistory(memberId, today);
        if (countStreak(memberId, today) % WEEK_UNIT == 0) {
            int paid = reward(member, StreakRewardKind.ATTENDANCE_WEEK, PointType.ATTENDANCE_WEEK,
                    WEEK_BONUS_POINT, today, eligible);
            total += paid;
            bonuses.add(new AttendanceRewardResponse.Bonus(StreakRewardKind.ATTENDANCE_WEEK.name(), paid));
        }
        boolean lastDayOfMonth = today.equals(today.withDayOfMonth(today.lengthOfMonth()));
        if (lastDayOfMonth && streakCalculator.isMonthPerfect(monthHistory, today, today)) {
            int paid = reward(member, StreakRewardKind.ATTENDANCE_MONTH, PointType.ATTENDANCE_MONTH,
                    MONTH_BONUS_POINT, today, eligible);
            total += paid;
            bonuses.add(new AttendanceRewardResponse.Bonus(StreakRewardKind.ATTENDANCE_MONTH.name(), paid));
        }

        return currentStatus(memberId, today, new AttendanceRewardResponse(total, bonuses));
    }

    /** 이미 같은 날 같은 종류의 이력이 있으면 아무것도 하지 않고 0을 반환한다. 자격이 없으면 이력만 0포인트로 남긴다. */
    private int reward(Member member, StreakRewardKind kind, PointType pointType, int point,
                       LocalDate today, boolean eligible) {
        if (streakRewardRepository.existsByMember_IdAndKindAndAchievedDate(member.getId(), kind, today)) {
            return 0;
        }
        int paid = eligible ? point : 0;
        streakRewardRepository.save(StreakReward.builder()
                .member(member).kind(kind).achievedDate(today).point(paid).build());
        if (eligible) {
            pointService.givePoint(member.getId(), pointType);
        }
        return paid;
    }

    private AttendanceStatusResponse currentStatus(Long memberId, LocalDate today, AttendanceRewardResponse reward) {
        List<LocalDate> days = attendanceRepository.findAttendDatesBetween(
                memberId, today.minusDays(DEFAULT_RANGE_DAYS - 1), today);
        return buildStatus(memberId, today, days, reward);
    }

    /** 이번 달 1일부터 today까지만 읽는다. 월간 개근 판정은 이 범위만 필요하다. */
    private List<LocalDate> loadMonthHistory(Long memberId, LocalDate today) {
        return attendanceRepository.findAttendDatesBetween(memberId, today.withDayOfMonth(1), today);
    }

    /** anchor부터 거꾸로, 끊기지 않고 이어지는 출석 일수를 페이지 단위로 센다(상한 없음). */
    private int countStreak(Long memberId, LocalDate anchor) {
        return streakCalculator.countStreakPaged(anchor, STREAK_PAGE_SIZE, (before, pageSize) ->
                attendanceRepository.findAttendDatesUpTo(memberId, before, PageRequest.of(0, pageSize)));
    }

    private AttendanceStatusResponse buildStatus(Long memberId, LocalDate today, List<LocalDate> days,
                                                 AttendanceRewardResponse reward) {
        boolean attendedToday = attendanceRepository.existsByMember_IdAndAttendDate(memberId, today);
        LocalDate streakAnchor = attendedToday ? today : today.minusDays(1);
        int streak = countStreak(memberId, streakAnchor);
        int nextDay = (streak / WEEK_UNIT + 1) * WEEK_UNIT;
        List<LocalDate> monthHistory = loadMonthHistory(memberId, today);
        boolean monthPerfectPossible = today.getDayOfMonth() == 1
                || streakCalculator.isMonthPerfect(monthHistory, today, today.minusDays(1));
        return new AttendanceStatusResponse(
                attendedToday,
                streak,
                new AttendanceStatusResponse.NextBonus(nextDay, WEEK_BONUS_POINT),
                monthPerfectPossible,
                days.stream().map(LocalDate::toString).toList(),
                reward);
    }
}
