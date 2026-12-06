package com.valanse.valanse.service.RankingService;

import com.valanse.valanse.domain.Member;
import com.valanse.valanse.domain.Title;
import com.valanse.valanse.domain.WeeklyRankingResult;
import com.valanse.valanse.domain.WeeklyRankingSettlement;
import com.valanse.valanse.domain.enums.PointType;
import com.valanse.valanse.repository.MemberRepository;
import com.valanse.valanse.repository.WeeklyRankingResultRepository;
import com.valanse.valanse.repository.WeeklyRankingSettlementRepository;
import com.valanse.valanse.service.DailyVoteService.DailyVotePointEligibility;
import com.valanse.valanse.service.PointService.PointService;
import com.valanse.valanse.service.TitleService.TitleGrantService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 한 주의 포인트 랭킹 상위 3명에게 포인트(100/50/30P)와 칭호를 지급하고, 결과와 정산 완료를 한 트랜잭션으로 기록하는 서비스입니다.
 * 예외를 삼키지 않으므로 실패하면 지급·기록이 모두 롤백되고, 스케줄러가 알림 후 다음 안전망에서 재시도합니다.
 */
@Service
@RequiredArgsConstructor
public class WeeklyRankingSettlementService {

    private static final int NICKNAME_SNAPSHOT_MAX_LENGTH = 50;

    private final WeeklyRankingCalculator calculator;
    private final WeeklyRankingQueryService queryService;
    private final WeeklyRankingResultRepository resultRepository;
    private final WeeklyRankingSettlementRepository settlementRepository;
    private final MemberRepository memberRepository;
    private final PointService pointService;
    private final TitleGrantService titleGrantService;
    private final DailyVotePointEligibility pointEligibility;
    private final Clock clock;

    /**
     * weekStart 가 속한 주를 정산하고 1위부터 순서대로 결과를 반환합니다(활동자가 없으면 빈 목록).
     * 이미 정산된 주면 아무것도 하지 않고 빈 값을 반환합니다.
     */
    @Transactional
    public Optional<List<WeeklyRankingResult>> settle(LocalDate weekStart) {
        WeekRange range = calculator.range(weekStart);
        if (settlementRepository.existsById(range.weekStart())) {
            return Optional.empty();
        }
        // 완료 표시를 먼저 flush 해서, 같은 주를 동시에 정산하면 지급 전에 기본키 충돌로 실패(롤백)하게 한다
        settlementRepository.saveAndFlush(WeeklyRankingSettlement.builder()
                .weekStart(range.weekStart())
                .settledAt(LocalDateTime.now(clock.withZone(ZoneOffset.UTC))) // 다른 timestamp 컬럼과 같은 UTC
                .build());

        // 60초 캐시가 아니라 지금 시점 자격(봇·탈퇴·프로필 없음 제외)으로 다시 집계한다
        List<RankRow> winners = queryService.computeTop(range, Reward.values().length);
        List<WeeklyRankingResult> results = new ArrayList<>(winners.size());
        for (RankRow winner : winners) {
            results.add(resultRepository.save(reward(range.weekStart(), winner)));
        }
        return Optional.of(List.copyOf(results));
    }

    private WeeklyRankingResult reward(LocalDate weekStart, RankRow winner) {
        Reward reward = Reward.values()[winner.rank() - 1];
        Member member = memberRepository.findById(winner.memberId())
                .orElseThrow(() -> new IllegalStateException("정산 대상 회원이 없습니다. memberId=" + winner.memberId()));

        int rewardPoint = 0;
        Long titleId = null;
        // givePoint 예외는 정산 트랜잭션 전체를 롤백시키므로 자격을 미리 확인해 0으로 기록한다
        if (pointEligibility.canReceive(member)) {
            pointService.givePoint(member.getId(), reward.pointType);
            rewardPoint = reward.point;
            titleId = titleGrantService.grantIfAbsent(member, reward.titleCode())
                    .map(Title::getId)
                    .orElse(null);
        }

        return WeeklyRankingResult.builder()
                .weekStart(weekStart)
                .ranking(winner.rank())
                .member(member)
                .nicknameSnapshot(nicknameSnapshot(winner.nickname()))
                .points(winner.points())
                .rewardPoint(rewardPoint)
                .titleId(titleId)
                .build();
    }

    // member_profile.nickname 은 NULL·255자까지 허용되므로 NOT NULL VARCHAR(50) 스냅샷에 맞춘다(정산이 매시 실패하지 않게)
    private static String nicknameSnapshot(String nickname) {
        if (nickname == null) {
            return "";
        }
        return nickname.length() <= NICKNAME_SNAPSHOT_MAX_LENGTH
                ? nickname
                : nickname.substring(0, NICKNAME_SNAPSHOT_MAX_LENGTH);
    }

    /**
     * 순위별 보상입니다. 포인트 금액은 PointServiceImpl 의 WEEKLY_RANK_* 지급액과 같아야 하고, 칭호 code 는 PointType 이름과 같습니다.
     */
    private enum Reward {
        FIRST(PointType.WEEKLY_RANK_1, 100),
        SECOND(PointType.WEEKLY_RANK_2, 50),
        THIRD(PointType.WEEKLY_RANK_3, 30);

        private final PointType pointType;
        private final int point;

        Reward(PointType pointType, int point) {
            this.pointType = pointType;
            this.point = point;
        }

        private String titleCode() {
            return pointType.name();
        }
    }
}
