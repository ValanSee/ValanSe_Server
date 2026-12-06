package com.valanse.valanse.dto.Ranking;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * 이번 주 포인트 랭킹 조회 응답 DTO 코드입니다. me 는 비로그인이면 null 입니다.
 * 회원 id 와 이메일은 담지 않습니다.
 */
public record WeeklyRankingResponse(
        LocalDate weekStart,
        LocalDate weekEnd,
        OffsetDateTime endsAt,
        List<Entry> top,
        Me me
) {

    /** 상위 목록 한 줄입니다. titleName 은 장착한 칭호가 없으면 null 입니다. */
    public record Entry(int rank, String nickname, String titleName, long points) {
    }

    /** 내 순위입니다. 집계 대상 포인트가 없으면 rank 는 null, points 는 0 입니다. */
    public record Me(Integer rank, long points) {
    }
}
