package com.valanse.valanse.service.RankingService;

/**
 * 주간 랭킹 한 줄입니다. titleName 은 장착한 칭호가 없으면 null 입니다.
 */
public record RankRow(int rank, long memberId, String nickname, String titleName, long points) {
}
