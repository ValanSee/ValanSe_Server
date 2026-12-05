package com.valanse.valanse.dto.Ranking;

import java.time.LocalDate;
import java.util.List;

/**
 * 지난주 주간 랭킹 정산 결과 응답 DTO 코드입니다. 정산 전이면 winners 는 빈 배열입니다.
 */
public record LastWeekRankingResponse(LocalDate weekStart, List<Winner> winners) {

    /** 정산된 순위 한 줄입니다. rewardPoint 는 정산 때 저장한 보상 포인트입니다. */
    public record Winner(int rank, String nickname, long points, int rewardPoint) {
    }
}
