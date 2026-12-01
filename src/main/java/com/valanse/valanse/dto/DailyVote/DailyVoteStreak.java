package com.valanse.valanse.dto.DailyVote;

import java.util.List;

/**
 * 오늘의 밸런스 연속 참여 현황(현재 연속 일수, 오늘 참여 여부, 다음 보상 단계, 이번 요청에서 받은 보상) DTO 코드입니다.
 */
public record DailyVoteStreak(int current, boolean participatedToday, Next next, List<StreakRewardItem> rewarded) {

    /**
     * 다음 연속 보상 단계(3 → 7 → 30)입니다. 칭호가 없는 단계면 titleName 은 null 입니다.
     */
    public record Next(int day, int point, String titleName) {
    }

    /**
     * 이번 참여로 받은 연속 보상입니다. 자격이 없으면 point 0, 새로 받은 칭호가 없으면 titleName null 입니다.
     */
    public record StreakRewardItem(String kind, int point, String titleName) {
    }
}
