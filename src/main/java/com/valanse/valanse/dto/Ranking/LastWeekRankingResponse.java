package com.valanse.valanse.dto.Ranking;

import java.time.LocalDate;
import java.util.List;

/**
 * 지난주 주간 랭킹 정산 결과 응답 DTO 코드입니다. 정산 전이면 winners 는 빈 배열입니다.
 * me 는 로그인한 회원이 지난주 입상했을 때만 담기며, 그 외(비로그인·미입상·정산 전·탈퇴)에는 null 입니다.
 */
public record LastWeekRankingResponse(LocalDate weekStart, List<Winner> winners, Me me) {

    /** 정산된 순위 한 줄입니다. rewardPoint 는 정산 때 저장한 보상 포인트입니다. */
    public record Winner(int rank, String nickname, long points, int rewardPoint) {
    }

    /** 내 지난주 입상 정보입니다. */
    public record Me(int rank, long points, int rewardPoint) {
    }
}
