package com.valanse.valanse.service.DailyVoteService;

import com.valanse.valanse.common.api.ApiException;
import com.valanse.valanse.domain.DailyVote;
import com.valanse.valanse.domain.DailyVoteParticipation;
import com.valanse.valanse.domain.Member;
import com.valanse.valanse.domain.enums.PointType;
import com.valanse.valanse.dto.DailyVote.DailyVoteReward;
import com.valanse.valanse.dto.DailyVote.DailyVoteStreak.StreakRewardItem;
import com.valanse.valanse.dto.DailyVote.DailyVoteTally;
import com.valanse.valanse.dto.DailyVote.ParticipationResult;
import com.valanse.valanse.repository.DailyVoteParticipationRepository;
import com.valanse.valanse.repository.DailyVoteRepository;
import com.valanse.valanse.repository.MemberProfileRepository;
import com.valanse.valanse.service.PointService.PointService;
import com.valanse.valanse.service.StreakService.DailyVoteStreakService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DailyVoteParticipationServiceImplTest {

    private static final LocalDate DATE = LocalDate.of(2026, 11, 26);

    @Mock DailyVoteRepository dailyVoteRepository;
    @Mock DailyVoteParticipationRepository participationRepository;
    @Mock PointService pointService;
    @Mock MemberProfileRepository memberProfileRepository;
    @Mock DailyVoteStreakService streakService;

    DailyVoteParticipationServiceImpl service;
    DailyVote today;

    @BeforeEach
    void setUp() {
        Clock clock = Clock.fixed(Instant.parse("2026-11-25T15:00:05Z"), ZoneId.of("Asia/Seoul"));
        service = new DailyVoteParticipationServiceImpl(dailyVoteRepository, participationRepository, pointService,
                new DailyVotePointEligibility(memberProfileRepository), streakService, clock);
        lenient().when(memberProfileRepository.existsByMemberId(anyLong())).thenReturn(true);
        today = DailyVote.builder().voteDate(DATE).voteId(10L).optionAId(100L).optionBId(200L).build();
    }

    private Member member(boolean bot) {
        return Member.builder().id(1L).isBot(bot).build();
    }

    @Test
    @DisplayName("첫_참여면_3포인트를_주고_기록한다")
    void 첫_참여면_3포인트를_주고_기록한다() {
        when(participationRepository.existsByVoteDateAndMember_IdAndParticipationPointGreaterThan(DATE, 1L, 0)).thenReturn(false);

        DailyVoteReward reward = service.participate(today, member(false), 100L);

        assertThat(reward).isEqualTo(new DailyVoteReward(3, false));
        verify(pointService).givePoint(1L, PointType.DAILY_VOTE);
        ArgumentCaptor<DailyVoteParticipation> cap = ArgumentCaptor.forClass(DailyVoteParticipation.class);
        verify(participationRepository).saveAndFlush(cap.capture());
        DailyVoteParticipation saved = cap.getValue();
        assertThat(saved.getFirstOptionId()).isEqualTo(100L);
        assertThat(saved.getCurrentOptionId()).isEqualTo(100L);
        assertThat(saved.getParticipationPoint()).isEqualTo(3);
        assertThat(saved.getVoteDate()).isEqualTo(DATE);
        assertThat(saved.getVoteId()).isEqualTo(10L);
    }

    @Test
    @DisplayName("같은날_다른게임에_참여해도_포인트는_한번")
    void 같은날_다른게임에_참여해도_포인트는_한번() {
        when(participationRepository.existsByVoteDateAndMember_IdAndParticipationPointGreaterThan(DATE, 1L, 0)).thenReturn(true);

        DailyVoteReward reward = service.participate(today, member(false), 200L);

        assertThat(reward).isEqualTo(new DailyVoteReward(0, true));
        verify(pointService, never()).givePoint(anyLong(), any());
        ArgumentCaptor<DailyVoteParticipation> cap = ArgumentCaptor.forClass(DailyVoteParticipation.class);
        verify(participationRepository).saveAndFlush(cap.capture());
        assertThat(cap.getValue().getParticipationPoint()).isZero();
    }

    @Test
    @DisplayName("봇은_포인트_없이_0으로_기록한다")
    void 봇은_포인트_없이_0으로_기록한다() {
        when(participationRepository.existsByVoteDateAndMember_IdAndParticipationPointGreaterThan(DATE, 1L, 0)).thenReturn(false);

        DailyVoteReward reward = service.participate(today, member(true), 100L);

        assertThat(reward).isEqualTo(new DailyVoteReward(0, false));
        verify(pointService, never()).givePoint(anyLong(), any());
        ArgumentCaptor<DailyVoteParticipation> cap = ArgumentCaptor.forClass(DailyVoteParticipation.class);
        verify(participationRepository).saveAndFlush(cap.capture());
        assertThat(cap.getValue().getParticipationPoint()).isZero();
    }

    @Test
    @DisplayName("참여 저장이 유니크 위반이면 400으로 바꾸고 포인트를 주지 않는다")
    void 참여_저장이_유니크_위반이면_400으로_바꾸고_포인트를_주지_않는다() {
        when(participationRepository.existsByVoteDateAndMember_IdAndParticipationPointGreaterThan(DATE, 1L, 0)).thenReturn(false);
        when(participationRepository.saveAndFlush(any(DailyVoteParticipation.class)))
                .thenThrow(new DataIntegrityViolationException("duplicate"));

        ApiException ex = assertThrows(ApiException.class, () -> service.participate(today, member(false), 100L));

        assertThat(ex.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
        verify(pointService, never()).givePoint(anyLong(), any());
        verify(streakService, never()).onFirstParticipation(any(), any());
    }

    @Test
    @DisplayName("tally는_current_option_기준으로_센다")
    void tally는_current_option_기준으로_센다() {
        when(participationRepository.countByVoteDateAndVoteIdAndCurrentOptionId(DATE, 10L, 100L)).thenReturn(7L);
        when(participationRepository.countByVoteDateAndVoteIdAndCurrentOptionId(DATE, 10L, 200L)).thenReturn(4L);

        assertThat(service.tally(today)).isEqualTo(new DailyVoteTally(7, 4));
    }

    @Test
    @DisplayName("findTodayFor는_clock의_KST_날짜를_쓴다")
    void findTodayFor는_clock의_KST_날짜를_쓴다() {
        when(dailyVoteRepository.findByVoteDateAndVoteId(DATE, 10L)).thenReturn(Optional.of(today));

        assertThat(service.findTodayFor(10L)).contains(today);
        verify(dailyVoteRepository).findByVoteDateAndVoteId(eq(LocalDate.of(2026, 11, 26)), eq(10L));
    }

    @Test
    @DisplayName("updateCurrentOption은_현재_선택만_바꾸고_첫_선택은_유지한다")
    void updateCurrentOption은_현재_선택만_바꾸고_첫_선택은_유지한다() {
        DailyVoteParticipation p = DailyVoteParticipation.builder()
                .voteDate(DATE).voteId(10L).firstOptionId(100L).currentOptionId(100L).build();
        when(participationRepository.findByVoteDateAndVoteIdAndMember_Id(DATE, 10L, 1L)).thenReturn(Optional.of(p));

        service.updateCurrentOption(today, 1L, null);

        assertThat(p.getCurrentOptionId()).isNull();
        assertThat(p.getFirstOptionId()).isEqualTo(100L);
    }

    @Test
    @DisplayName("프로필이_없는_회원은_참여포인트_0")
    void 프로필이_없는_회원은_참여포인트_0() {
        when(memberProfileRepository.existsByMemberId(1L)).thenReturn(false);
        when(participationRepository.existsByVoteDateAndMember_IdAndParticipationPointGreaterThan(DATE, 1L, 0)).thenReturn(false);

        DailyVoteReward reward = service.participate(today, member(false), 100L);

        assertThat(reward).isEqualTo(new DailyVoteReward(0, false));
        verify(pointService, never()).givePoint(anyLong(), any());
        ArgumentCaptor<DailyVoteParticipation> cap = ArgumentCaptor.forClass(DailyVoteParticipation.class);
        verify(participationRepository).saveAndFlush(cap.capture());
        assertThat(cap.getValue().getParticipationPoint()).isZero();
    }

    @Test
    @DisplayName("그날 첫 참여 행이면 참여 저장과 포인트 지급 뒤에 연속 보상을 계산해 함께 돌려준다")
    void 그날_첫_참여행이면_저장과_지급_뒤에_연속보상을_계산한다() {
        Member member = member(false);
        when(participationRepository.countByVoteDateAndMember_Id(DATE, 1L)).thenReturn(0L);
        when(participationRepository.existsByVoteDateAndMember_IdAndParticipationPointGreaterThan(DATE, 1L, 0)).thenReturn(false);
        List<StreakRewardItem> streakRewards = List.of(new StreakRewardItem("DAILY_VOTE_3", 5, null));
        when(streakService.onFirstParticipation(member, DATE)).thenReturn(streakRewards);

        ParticipationResult result = service.participateWithStreak(today, member, 100L);

        assertThat(result.reward()).isEqualTo(new DailyVoteReward(3, false));
        assertThat(result.streakRewards()).isEqualTo(streakRewards);
        InOrder order = inOrder(participationRepository, pointService, streakService);
        order.verify(participationRepository).countByVoteDateAndMember_Id(DATE, 1L);
        order.verify(participationRepository).saveAndFlush(any(DailyVoteParticipation.class));
        order.verify(pointService).givePoint(1L, PointType.DAILY_VOTE);
        order.verify(streakService).onFirstParticipation(member, DATE);
    }

    @Test
    @DisplayName("같은 날 두 번째 참여 행이면 연속 보상을 다시 계산하지 않는다")
    void 같은날_두번째_참여행은_보상을_다시_계산하지_않는다() {
        when(participationRepository.countByVoteDateAndMember_Id(DATE, 1L)).thenReturn(1L);
        when(participationRepository.existsByVoteDateAndMember_IdAndParticipationPointGreaterThan(DATE, 1L, 0)).thenReturn(true);

        ParticipationResult result = service.participateWithStreak(today, member(false), 200L);

        assertThat(result.reward()).isEqualTo(new DailyVoteReward(0, true));
        assertThat(result.streakRewards()).isEmpty();
        verify(streakService, never()).onFirstParticipation(any(), any());
    }
}
