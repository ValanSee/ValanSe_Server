package com.valanse.valanse.service.StreakService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.valanse.valanse.domain.Attendance;
import com.valanse.valanse.domain.Member;
import com.valanse.valanse.domain.StreakReward;
import com.valanse.valanse.domain.enums.PointType;
import com.valanse.valanse.domain.enums.StreakRewardKind;
import com.valanse.valanse.dto.Attendance.AttendanceStatusResponse;
import com.valanse.valanse.repository.AttendanceRepository;
import com.valanse.valanse.repository.MemberRepository;
import com.valanse.valanse.repository.StreakRewardRepository;
import com.valanse.valanse.service.DailyVoteService.DailyVotePointEligibility;
import com.valanse.valanse.service.PointService.PointService;
import org.springframework.data.domain.Pageable;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class AttendanceServiceImplTest {

    private static final Long MEMBER_ID = 1L;
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");

    private AttendanceRepository attendanceRepository;
    private StreakRewardRepository streakRewardRepository;
    private MemberRepository memberRepository;
    private PointService pointService;
    private DailyVotePointEligibility eligibility;
    private final List<LocalDate> stored = new ArrayList<>();
    private final List<StreakReward> rewards = new ArrayList<>();

    @BeforeEach
    void setUp() {
        attendanceRepository = mock(AttendanceRepository.class);
        streakRewardRepository = mock(StreakRewardRepository.class);
        memberRepository = mock(MemberRepository.class);
        pointService = mock(PointService.class);
        eligibility = mock(DailyVotePointEligibility.class);

        Member member = Member.builder().id(MEMBER_ID).build();
        when(memberRepository.findById(MEMBER_ID)).thenReturn(java.util.Optional.of(member));
        when(eligibility.canReceive(any())).thenReturn(true);
        when(attendanceRepository.existsByMember_IdAndAttendDate(eq(MEMBER_ID), any()))
                .thenAnswer(inv -> stored.contains(inv.<LocalDate>getArgument(1)));
        when(attendanceRepository.saveAndFlush(any(Attendance.class))).thenAnswer(inv -> {
            Attendance a = inv.getArgument(0);
            stored.add(a.getAttendDate());
            return a;
        });
        when(attendanceRepository.findAttendDatesBetween(eq(MEMBER_ID), any(), any())).thenAnswer(inv -> {
            LocalDate from = inv.getArgument(1);
            LocalDate to = inv.getArgument(2);
            return stored.stream().filter(d -> !d.isBefore(from) && !d.isAfter(to))
                    .sorted(Comparator.reverseOrder()).toList();
        });
        when(attendanceRepository.findAttendDatesUpTo(eq(MEMBER_ID), any(), any())).thenAnswer(inv -> {
            LocalDate before = inv.getArgument(1);
            Pageable pageable = inv.getArgument(2);
            return stored.stream().filter(d -> !d.isAfter(before))
                    .sorted(Comparator.reverseOrder())
                    .skip(pageable.getOffset())
                    .limit(pageable.getPageSize())
                    .toList();
        });
        when(streakRewardRepository.existsByMember_IdAndKindAndAchievedDate(eq(MEMBER_ID), any(), any()))
                .thenAnswer(inv -> rewards.stream().anyMatch(r -> r.getKind() == inv.getArgument(1)
                        && r.getAchievedDate().equals(inv.getArgument(2))));
        when(streakRewardRepository.save(any(StreakReward.class))).thenAnswer(inv -> {
            StreakReward r = inv.getArgument(0);
            rewards.add(r);
            return r;
        });
    }

    private AttendanceServiceImpl serviceAt(String instant) {
        Clock clock = Clock.fixed(Instant.parse(instant), KST);
        return new AttendanceServiceImpl(attendanceRepository, streakRewardRepository, memberRepository,
                pointService, eligibility, new StreakCalculator(), clock);
    }

    /** 2026-11-{from..to} 를 이미 출석한 것으로 채운다. */
    private void attendedNovember(int from, int to) {
        for (int d = from; d <= to; d++) {
            stored.add(LocalDate.of(2026, 11, d));
        }
    }

    @Test
    @DisplayName("첫 출석은 1포인트")
    void 첫_출석은_1포인트() {
        AttendanceStatusResponse res = serviceAt("2026-11-10T03:00:00Z").attend(MEMBER_ID);

        assertThat(res.isAttendedToday()).isTrue();
        assertThat(res.getCurrentStreak()).isEqualTo(1);
        assertThat(res.getNextBonus().getDay()).isEqualTo(7);
        assertThat(res.getNextBonus().getPoint()).isEqualTo(5);
        assertThat(res.getDays()).containsExactly("2026-11-10");
        assertThat(res.getReward().getPoint()).isEqualTo(1);
        assertThat(res.getReward().getBonuses()).isEmpty();
        verify(pointService).givePoint(MEMBER_ID, PointType.ATTENDANCE);
    }

    @Test
    @DisplayName("같은 날 두 번 출석해도 한 번만 지급된다")
    void 같은날_두번_출석해도_한번만_지급된다() {
        AttendanceServiceImpl service = serviceAt("2026-11-10T03:00:00Z");
        service.attend(MEMBER_ID);
        AttendanceStatusResponse second = service.attend(MEMBER_ID);

        assertThat(second.isAttendedToday()).isTrue();
        assertThat(second.getReward()).isNull();
        verify(pointService, times(1)).givePoint(any(), any());
        assertThat(stored).hasSize(1);
    }

    @Test
    @DisplayName("연속 7일째는 주간 보너스")
    void 연속_7일째_주간보너스() {
        attendedNovember(3, 8);

        AttendanceStatusResponse res = serviceAt("2026-11-09T03:00:00Z").attend(MEMBER_ID);

        assertThat(res.getCurrentStreak()).isEqualTo(7);
        assertThat(res.getNextBonus().getDay()).isEqualTo(14);
        assertThat(res.getReward().getPoint()).isEqualTo(6);
        assertThat(res.getReward().getBonuses()).hasSize(1);
        assertThat(res.getReward().getBonuses().get(0).getKind()).isEqualTo("ATTENDANCE_WEEK");
        assertThat(res.getReward().getBonuses().get(0).getPoint()).isEqualTo(5);
        verify(pointService).givePoint(MEMBER_ID, PointType.ATTENDANCE_WEEK);
        assertThat(rewards).extracting(StreakReward::getKind).containsExactly(StreakRewardKind.ATTENDANCE_WEEK);
    }

    @Test
    @DisplayName("14일째도 주간 보너스")
    void 십사일째도_주간보너스() {
        attendedNovember(1, 13);

        AttendanceStatusResponse res = serviceAt("2026-11-14T03:00:00Z").attend(MEMBER_ID);

        assertThat(res.getCurrentStreak()).isEqualTo(14);
        assertThat(res.getReward().getBonuses()).extracting(b -> b.getKind()).containsExactly("ATTENDANCE_WEEK");
        verify(pointService).givePoint(MEMBER_ID, PointType.ATTENDANCE_WEEK);
    }

    @Test
    @DisplayName("말일에 개근이면 월간 보너스")
    void 말일에_개근이면_월간보너스() {
        // 11/1~11/29 출석 후 11/30 출석 -> 연속 30일(30 % 7 = 2 이라 주간 보너스 아님), 말일 개근
        attendedNovember(1, 29);

        AttendanceStatusResponse res = serviceAt("2026-11-30T03:00:00Z").attend(MEMBER_ID);

        assertThat(res.getReward().getBonuses()).extracting(b -> b.getKind()).containsExactly("ATTENDANCE_MONTH");
        assertThat(res.getReward().getPoint()).isEqualTo(21);
        verify(pointService).givePoint(MEMBER_ID, PointType.ATTENDANCE_MONTH);
        verify(pointService, never()).givePoint(MEMBER_ID, PointType.ATTENDANCE_WEEK);
    }

    @Test
    @DisplayName("주간과 월간이 겹치면 둘 다")
    void 주간과_월간이_겹치면_둘다() {
        // 2026-02: 28일, 2/1~2/27 출석 후 2/28 출석 -> 연속 28 = 7의 배수, 말일 개근
        for (int d = 1; d <= 27; d++) {
            stored.add(LocalDate.of(2026, 2, d));
        }

        AttendanceStatusResponse res = serviceAt("2026-02-28T03:00:00Z").attend(MEMBER_ID);

        assertThat(res.getReward().getBonuses()).extracting(b -> b.getKind())
                .containsExactly("ATTENDANCE_WEEK", "ATTENDANCE_MONTH");
        assertThat(res.getReward().getPoint()).isEqualTo(26);
        verify(pointService).givePoint(MEMBER_ID, PointType.ATTENDANCE_WEEK);
        verify(pointService).givePoint(MEMBER_ID, PointType.ATTENDANCE_MONTH);
    }

    @Test
    @DisplayName("자격이 없으면 기록은 남고 0포인트")
    void 자격이_없으면_기록은_남고_0포인트() {
        when(eligibility.canReceive(any())).thenReturn(false);
        attendedNovember(3, 8);

        AttendanceStatusResponse res = serviceAt("2026-11-09T03:00:00Z").attend(MEMBER_ID);

        assertThat(res.isAttendedToday()).isTrue();
        assertThat(res.getReward().getPoint()).isZero();
        assertThat(res.getReward().getBonuses()).hasSize(1);
        assertThat(res.getReward().getBonuses().get(0).getPoint()).isZero();
        assertThat(rewards).hasSize(1);
        assertThat(rewards.get(0).getPoint()).isZero();
        verify(pointService, never()).givePoint(any(), any());
    }

    @Test
    @DisplayName("기존 조회 상한(400일)을 넘긴 연속도 정확히 계산되어 주간 보너스가 계속 지급된다")
    void 사백일_초과_연속도_정확하다() {
        LocalDate today = LocalDate.of(2027, 3, 1);
        for (int i = 1; i <= 405; i++) {
            stored.add(today.minusDays(i));
        }

        AttendanceStatusResponse res = serviceAt(today + "T03:00:00Z").attend(MEMBER_ID);

        assertThat(res.getCurrentStreak()).isEqualTo(406);
        assertThat(res.getReward().getBonuses()).extracting(b -> b.getKind()).containsExactly("ATTENDANCE_WEEK");
        assertThat(res.getReward().getPoint()).isEqualTo(6);
        verify(pointService).givePoint(MEMBER_ID, PointType.ATTENDANCE_WEEK);
    }

    @Test
    @DisplayName("출석 날짜는 KST 기준이다")
    void 출석_날짜는_KST_기준이다() {
        // UTC 11/29 15:00:05 = KST 11/30 00:00:05
        serviceAt("2026-11-29T15:00:05Z").attend(MEMBER_ID);

        assertThat(stored).containsExactly(LocalDate.of(2026, 11, 30));
    }
}
