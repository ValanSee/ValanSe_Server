package com.valanse.valanse.dto.DailyVote;

import com.valanse.valanse.dto.DailyVote.DailyVoteStreak.StreakRewardItem;

import java.util.List;

/**
 * 오늘의 밸런스 첫 참여 결과(참여 포인트 보상과 그날 첫 참여로 받은 연속 보상 목록) DTO 코드입니다.
 */
public record ParticipationResult(DailyVoteReward reward, List<StreakRewardItem> streakRewards) {
}
