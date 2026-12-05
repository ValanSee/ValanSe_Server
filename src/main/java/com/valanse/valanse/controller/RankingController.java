package com.valanse.valanse.controller;

import com.valanse.valanse.common.auth.SecurityUtils;
import com.valanse.valanse.domain.Member;
import com.valanse.valanse.domain.WeeklyRankingResult;
import com.valanse.valanse.dto.Ranking.LastWeekRankingResponse;
import com.valanse.valanse.dto.Ranking.WeeklyRankingResponse;
import com.valanse.valanse.repository.WeeklyRankingResultRepository;
import com.valanse.valanse.service.RankingService.WeekRange;
import com.valanse.valanse.service.RankingService.WeeklyRankingCalculator;
import com.valanse.valanse.service.RankingService.WeeklyRankingQueryService;
import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;

/**
 * 주간 포인트 랭킹 공개 조회 API 를 제공하는 컨트롤러 코드입니다. 비로그인도 조회할 수 있습니다.
 */
@RestController
@RequestMapping("/rankings")
@RequiredArgsConstructor
public class RankingController {

    private final WeeklyRankingCalculator calculator;
    private final WeeklyRankingQueryService queryService;
    private final WeeklyRankingResultRepository resultRepository;
    private final Clock clock;

    @Operation(
            summary = "이번 주 포인트 랭킹 조회",
            description = "KST 월요일~일요일 기준 이번 주 상위 20명과 종료 시각을 반환합니다. " +
                    "로그인하면 내 순위(me)가 담기며, 이번 주 집계 대상 포인트가 없으면 rank 는 null, points 는 0 입니다. 비로그인이면 me 는 null 입니다."
    )
    @GetMapping("/weekly")
    public WeeklyRankingResponse getWeekly() {
        WeekRange range = calculator.range(LocalDate.now(clock));
        List<WeeklyRankingResponse.Entry> top = queryService.top(range, WeeklyRankingQueryService.TOP_SIZE).stream()
                .map(row -> new WeeklyRankingResponse.Entry(row.rank(), row.nickname(), row.titleName(), row.points()))
                .toList();

        Long memberId = SecurityUtils.currentMemberIdOrNull();
        WeeklyRankingResponse.Me me = null;
        if (memberId != null) {
            me = queryService.rankOf(range, memberId)
                    .map(row -> new WeeklyRankingResponse.Me(row.rank(), row.points()))
                    .orElseGet(() -> new WeeklyRankingResponse.Me(null, 0));
        }
        return new WeeklyRankingResponse(range.weekStart(), range.weekEnd(), range.endsAt(), top, me);
    }

    @Operation(
            summary = "지난주 랭킹 결과 조회",
            description = "지난주 정산된 상위 순위와 보상 포인트를 순위 순으로 반환합니다. 아직 정산 전이면 winners 는 빈 배열입니다."
    )
    @GetMapping("/weekly/last")
    public LastWeekRankingResponse getLastWeek() {
        LocalDate lastWeekStart = calculator.range(LocalDate.now(clock).minusWeeks(1)).weekStart();
        List<WeeklyRankingResult> results = resultRepository.findWithMemberByWeekStart(lastWeekStart);
        List<LastWeekRankingResponse.Winner> winners = results.stream()
                .map(result -> new LastWeekRankingResponse.Winner(
                        result.getRanking(), visibleNickname(result), result.getPoints(), result.getRewardPoint()))
                .toList();
        return new LastWeekRankingResponse(lastWeekStart, winners, findMyResult(results, SecurityUtils.currentMemberIdOrNull()));
    }

    /** 정산 뒤 탈퇴했거나 삭제된 회원은 스냅샷 닉네임 대신 탈퇴 표시 이름으로 가립니다. */
    private static String visibleNickname(WeeklyRankingResult result) {
        Member member = result.getMember();
        return member == null || member.isWithdrawn() ? Member.WITHDRAWN_NICKNAME : result.getNicknameSnapshot();
    }

    /** 로그인한 회원이 지난주 입상자이고 탈퇴하지 않았으면 입상 정보를, 아니면 null 을 반환합니다. */
    private static LastWeekRankingResponse.Me findMyResult(List<WeeklyRankingResult> results, Long memberId) {
        if (memberId == null) {
            return null;
        }
        return results.stream()
                .filter(result -> result.getMember() != null
                        && !result.getMember().isWithdrawn()
                        && memberId.equals(result.getMember().getId()))
                .findFirst()
                .map(result -> new LastWeekRankingResponse.Me(result.getRanking(), result.getPoints(), result.getRewardPoint()))
                .orElse(null);
    }
}
