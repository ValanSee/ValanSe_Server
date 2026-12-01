package com.valanse.valanse.service.StreakService;

import com.valanse.valanse.domain.Member;
import com.valanse.valanse.domain.StreakReward;
import com.valanse.valanse.domain.Title;
import com.valanse.valanse.domain.enums.PointType;
import com.valanse.valanse.domain.enums.StreakRewardKind;
import com.valanse.valanse.dto.DailyVote.DailyVoteStreak;
import com.valanse.valanse.dto.DailyVote.DailyVoteStreak.StreakRewardItem;
import com.valanse.valanse.repository.DailyVoteParticipationRepository;
import com.valanse.valanse.repository.MemberProfileRepository;
import com.valanse.valanse.repository.StreakRewardRepository;
import com.valanse.valanse.repository.TitleRepository;
import com.valanse.valanse.service.DailyVoteService.DailyVotePointEligibility;
import com.valanse.valanse.service.PointService.PointService;
import com.valanse.valanse.service.TitleService.TitleGrantService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Pageable;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 오늘의 밸런스 연속 참여 보상(3·7·30일)과 연속 현황 계산을 Mockito 로 검증합니다. 계산기는 실제 객체를 씁니다.
 */
@ExtendWith(MockitoExtension.class)
class DailyVoteStreakServiceTest {

    private static final Long MEMBER_ID = 1L;
    private static final LocalDate TODAY = LocalDate.of(2026, 11, 29);

    @Mock DailyVoteParticipationRepository participationRepository;
    @Mock StreakRewardRepository streakRewardRepository;
    @Mock TitleRepository titleRepository;
    @Mock TitleGrantService titleGrantService;
    @Mock PointService pointService;
    @Mock MemberProfileRepository memberProfileRepository;

    DailyVoteStreakService service;
    Member member;

    @BeforeEach
    void setUp() {
        service = new DailyVoteStreakService(participationRepository, streakRewardRepository, titleRepository,
                titleGrantService, pointService, new DailyVotePointEligibility(memberProfileRepository),
                new StreakCalculator());
        member = Member.builder().id(MEMBER_ID).build();
        lenient().when(memberProfileRepository.existsByMemberId(MEMBER_ID)).thenReturn(true);
    }

    /** end 를 포함해 거꾸로 days 일 연속 참여한 날짜 목록 */
    private static List<LocalDate> streakOf(int days, LocalDate end) {
        List<LocalDate> dates = new ArrayList<>();
        for (int i = 0; i < days; i++) {
            dates.add(end.minusDays(i));
        }
        return dates;
    }

    /**
     * onFirstParticipation()/status() 모두 findDistinctVoteDatesUpTo 를 페이지 단위로 호출해 연속 일수를 센다.
     * dates 로부터 그 페이지 조회 결과와(countByVoteDateAndMember_Id 로의) 오늘 참여 여부를 함께 스텁한다.
     */
    private void stubParticipationDates(List<LocalDate> dates) {
        when(participationRepository.findDistinctVoteDatesUpTo(eq(MEMBER_ID), any(), any())).thenAnswer(inv -> {
            LocalDate before = inv.getArgument(1);
            Pageable pageable = inv.getArgument(2);
            return dates.stream().filter(d -> !d.isAfter(before))
                    .sorted(Comparator.reverseOrder())
                    .skip(pageable.getOffset())
                    .limit(pageable.getPageSize())
                    .toList();
        });
        lenient().when(participationRepository.countByVoteDateAndMember_Id(TODAY, MEMBER_ID))
                .thenReturn(dates.contains(TODAY) ? 1L : 0L);
    }

    private static Title title(long id, String code, String name) {
        return Title.builder().id(id).code(code).name(name).build();
    }

    private StreakReward savedReward() {
        ArgumentCaptor<StreakReward> captor = ArgumentCaptor.forClass(StreakReward.class);
        verify(streakRewardRepository).save(captor.capture());
        return captor.getValue();
    }

    @Test
    @DisplayName("3일째 그날 첫 참여면 5포인트를 주고 칭호는 없다")
    void _3일째_첫참여면_5포인트() {
        stubParticipationDates(streakOf(3, TODAY));

        List<StreakRewardItem> rewarded = service.onFirstParticipation(member, TODAY);

        assertThat(rewarded).containsExactly(new StreakRewardItem("DAILY_VOTE_3", 5, null));
        verify(pointService).givePoint(MEMBER_ID, PointType.DAILY_STREAK_3);
        verify(titleGrantService, never()).grantIfAbsent(any(), anyString());
        StreakReward saved = savedReward();
        assertThat(saved.getKind()).isEqualTo(StreakRewardKind.DAILY_VOTE_3);
        assertThat(saved.getAchievedDate()).isEqualTo(TODAY);
        assertThat(saved.getPoint()).isEqualTo(5);
        assertThat(saved.getTitleId()).isNull();
    }

    @Test
    @DisplayName("7일째는 10포인트와 꾸준한 밸런서 칭호를 준다")
    void _7일째는_10포인트와_칭호() {
        stubParticipationDates(streakOf(7, TODAY));
        when(titleGrantService.grantIfAbsent(member, "STREAK_DAILY_VOTE_7"))
                .thenReturn(Optional.of(title(70L, "STREAK_DAILY_VOTE_7", "꾸준한 밸런서")));

        List<StreakRewardItem> rewarded = service.onFirstParticipation(member, TODAY);

        assertThat(rewarded).containsExactly(new StreakRewardItem("DAILY_VOTE_7", 10, "꾸준한 밸런서"));
        verify(pointService).givePoint(MEMBER_ID, PointType.DAILY_STREAK_7);
        StreakReward saved = savedReward();
        assertThat(saved.getKind()).isEqualTo(StreakRewardKind.DAILY_VOTE_7);
        assertThat(saved.getPoint()).isEqualTo(10);
        assertThat(saved.getTitleId()).isEqualTo(70L);
    }

    @Test
    @DisplayName("30일째는 30포인트와 밸런스 개근상 칭호를 준다")
    void _30일째는_30포인트와_칭호() {
        stubParticipationDates(streakOf(30, TODAY));
        when(titleGrantService.grantIfAbsent(member, "STREAK_DAILY_VOTE_30"))
                .thenReturn(Optional.of(title(300L, "STREAK_DAILY_VOTE_30", "밸런스 개근상")));

        List<StreakRewardItem> rewarded = service.onFirstParticipation(member, TODAY);

        assertThat(rewarded).containsExactly(new StreakRewardItem("DAILY_VOTE_30", 30, "밸런스 개근상"));
        verify(pointService).givePoint(MEMBER_ID, PointType.DAILY_STREAK_30);
        assertThat(savedReward().getTitleId()).isEqualTo(300L);
    }

    @Test
    @DisplayName("연속 일수가 3·7·30이 아니면 아무 보상도 기록하지 않는다")
    void 단계가_아닌_날은_보상이_없다() {
        stubParticipationDates(streakOf(31, TODAY));

        assertThat(service.onFirstParticipation(member, TODAY)).isEmpty();
        verify(streakRewardRepository, never()).save(any());
        verify(pointService, never()).givePoint(anyLong(), any());
    }

    @Test
    @DisplayName("같은 날 같은 종류 이력이 이미 있으면 다시 지급하지 않는다")
    void 이미_받은_날은_다시_지급하지_않는다() {
        stubParticipationDates(streakOf(3, TODAY));
        when(streakRewardRepository.existsByMember_IdAndKindAndAchievedDate(MEMBER_ID, StreakRewardKind.DAILY_VOTE_3, TODAY))
                .thenReturn(true);

        assertThat(service.onFirstParticipation(member, TODAY)).isEmpty();
        verify(streakRewardRepository, never()).save(any());
        verify(pointService, never()).givePoint(anyLong(), any());
    }

    @Test
    @DisplayName("끊긴 뒤 다시 30일을 채우면 칭호는 이미 있어 포인트만 다시 받는다")
    void 다시_30일을_채우면_포인트만_다시_받는다() {
        stubParticipationDates(streakOf(30, TODAY));
        when(titleGrantService.grantIfAbsent(member, "STREAK_DAILY_VOTE_30")).thenReturn(Optional.empty());

        List<StreakRewardItem> rewarded = service.onFirstParticipation(member, TODAY);

        assertThat(rewarded).containsExactly(new StreakRewardItem("DAILY_VOTE_30", 30, null));
        verify(pointService).givePoint(MEMBER_ID, PointType.DAILY_STREAK_30);
        StreakReward saved = savedReward();
        assertThat(saved.getPoint()).isEqualTo(30);
        assertThat(saved.getTitleId()).isNull();
    }

    @Test
    @DisplayName("프로필이 없는 회원은 이력만 0포인트로 남기고 포인트·칭호를 주지 않는다")
    void 프로필이_없는_회원은_보상_0이고_칭호가_없다() {
        stubParticipationDates(streakOf(7, TODAY));
        when(memberProfileRepository.existsByMemberId(MEMBER_ID)).thenReturn(false);

        List<StreakRewardItem> rewarded = service.onFirstParticipation(member, TODAY);

        assertThat(rewarded).containsExactly(new StreakRewardItem("DAILY_VOTE_7", 0, null));
        verify(pointService, never()).givePoint(anyLong(), any());
        verify(titleGrantService, never()).grantIfAbsent(any(), anyString());
        StreakReward saved = savedReward();
        assertThat(saved.getPoint()).isZero();
        assertThat(saved.getTitleId()).isNull();
    }

    @Test
    @DisplayName("현황: 오늘 참여해 3일 연속이면 다음은 7일 단계와 칭호 이름이다")
    void 현황_다음단계는_7일과_칭호이름() {
        stubParticipationDates(streakOf(3, TODAY));
        when(titleRepository.findByCode("STREAK_DAILY_VOTE_7"))
                .thenReturn(Optional.of(title(70L, "STREAK_DAILY_VOTE_7", "꾸준한 밸런서")));
        List<StreakRewardItem> now = List.of(new StreakRewardItem("DAILY_VOTE_3", 5, null));

        DailyVoteStreak streak = service.status(MEMBER_ID, TODAY, now);

        assertThat(streak.current()).isEqualTo(3);
        assertThat(streak.participatedToday()).isTrue();
        assertThat(streak.next()).isEqualTo(new DailyVoteStreak.Next(7, 10, "꾸준한 밸런서"));
        assertThat(streak.rewarded()).isEqualTo(now);
    }

    @Test
    @DisplayName("현황: 오늘 아직 안 했으면 어제까지 연속으로 세고 다음은 3일 단계다")
    void 현황_오늘_미참여면_어제까지_센다() {
        stubParticipationDates(streakOf(2, TODAY.minusDays(1)));

        DailyVoteStreak streak = service.status(MEMBER_ID, TODAY, List.of());

        assertThat(streak.current()).isEqualTo(2);
        assertThat(streak.participatedToday()).isFalse();
        assertThat(streak.next()).isEqualTo(new DailyVoteStreak.Next(3, 5, null));
        assertThat(streak.rewarded()).isEmpty();
        verify(titleRepository, never()).findByCode(anyString());
    }

    @Test
    @DisplayName("현황: 30일 칭호가 시드에 없으면 titleName 은 null 이고, 30일 이후엔 다음 단계가 없다")
    void 현황_30일_이후는_next_null() {
        stubParticipationDates(streakOf(10, TODAY));
        when(titleRepository.findByCode("STREAK_DAILY_VOTE_30")).thenReturn(Optional.empty());
        assertThat(service.status(MEMBER_ID, TODAY, List.of()).next())
                .isEqualTo(new DailyVoteStreak.Next(30, 30, null));

        stubParticipationDates(streakOf(30, TODAY));
        DailyVoteStreak streak = service.status(MEMBER_ID, TODAY, List.of());
        assertThat(streak.current()).isEqualTo(30);
        assertThat(streak.next()).isNull();
    }

    @Test
    @DisplayName("현황: 표시용 연속 일수는 41일을 넘어도 정확하다")
    void 표시용_연속일수는_41일을_넘어도_정확하다() {
        stubParticipationDates(streakOf(45, TODAY));

        DailyVoteStreak streak = service.status(MEMBER_ID, TODAY, List.of());

        assertThat(streak.current()).isEqualTo(45);
        assertThat(streak.next()).isNull();
    }

    @Test
    @DisplayName("현황: 기존 조회 상한(400일)을 넘긴 연속도 정확하다")
    void 현황_사백일_초과도_정확하다() {
        stubParticipationDates(streakOf(405, TODAY));

        DailyVoteStreak streak = service.status(MEMBER_ID, TODAY, List.of());

        assertThat(streak.current()).isEqualTo(405);
    }
}
