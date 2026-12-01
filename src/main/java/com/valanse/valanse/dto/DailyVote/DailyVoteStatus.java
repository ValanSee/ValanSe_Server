package com.valanse.valanse.dto.DailyVote;

/**
 * 오늘의 밸런스 투표 응답에 담는 이번 요청의 참여 보상, 오늘 표 집계, 연속 참여 현황 DTO 코드입니다.
 */
public record DailyVoteStatus(DailyVoteReward reward, DailyVoteTally todayTally, DailyVoteStreak streak) {
}
