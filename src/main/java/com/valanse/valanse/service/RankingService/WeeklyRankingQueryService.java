package com.valanse.valanse.service.RankingService;

import com.valanse.valanse.domain.MemberProfileTitle;
import com.valanse.valanse.repository.MemberProfileTitleRepository;
import com.valanse.valanse.repository.WeeklyPointTotal;
import com.valanse.valanse.repository.WeeklyRankingQueryRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * 주간 포인트 랭킹(상위 목록·내 순위)을 조회합니다.
 * 상위 목록만 주 시작일 키로 60초 메모리 캐시하며(인스턴스별 최대 1분 차이 허용), 내 순위는 캐시하지 않습니다.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class WeeklyRankingQueryService {

    /** 캐시하는 상위 목록 크기이자 top 이 받을 수 있는 최대 limit 입니다. */
    public static final int TOP_SIZE = 20;
    private static final Duration CACHE_TTL = Duration.ofSeconds(60);

    private final WeeklyRankingQueryRepository weeklyRankingQueryRepository;
    private final MemberProfileTitleRepository memberProfileTitleRepository;
    private final Clock clock;

    private final Map<LocalDate, CachedTop> topCache = new ConcurrentHashMap<>();

    /**
     * 그 주 상위 limit 명(최대 20)을 순위 순서대로 반환합니다.
     */
    public List<RankRow> top(WeekRange range, int limit) {
        if (limit < 0 || limit > TOP_SIZE) {
            throw new IllegalArgumentException("limit 은 0 이상 " + TOP_SIZE + " 이하여야 합니다.");
        }
        List<RankRow> rows = cachedTop(range);
        return rows.subList(0, Math.min(limit, rows.size()));
    }

    /**
     * 회원의 그 주 순위를 반환합니다. 그 주 집계 대상 포인트가 없거나 제외 대상이면 비어 있습니다.
     */
    public Optional<RankRow> rankOf(WeekRange range, long memberId) {
        List<WeeklyPointTotal> totals = weeklyRankingQueryRepository.findAll(range.startUtc(), range.endUtc());
        for (int i = 0; i < totals.size(); i++) {
            if (totals.get(i).memberId() == memberId) {
                return Optional.of(toRankRows(List.of(totals.get(i)), i + 1).get(0));
            }
        }
        return Optional.empty();
    }

    /**
     * 캐시를 거치지 않고 그 주 상위 limit 명을 새로 집계합니다. 정산처럼 최신 값이 필요한 곳에서 씁니다.
     */
    public List<RankRow> computeTop(WeekRange range, int limit) {
        return toRankRows(weeklyRankingQueryRepository.findTop(range.startUtc(), range.endUtc(), limit), 1);
    }

    /** 상위 목록 캐시를 비웁니다. 시계를 고정하는 테스트에서만 씁니다. */
    public void clearCacheForTest() {
        topCache.clear();
    }

    private List<RankRow> cachedTop(WeekRange range) {
        Instant now = clock.instant();
        CachedTop cached = topCache.get(range.weekStart());
        if (cached != null && now.isBefore(cached.expiresAt())) {
            return cached.rows();
        }
        topCache.values().removeIf(entry -> !now.isBefore(entry.expiresAt()));
        List<RankRow> rows = computeTop(range, TOP_SIZE);
        topCache.put(range.weekStart(), new CachedTop(rows, now.plus(CACHE_TTL)));
        return rows;
    }

    /** 집계 결과에 장착 칭호 이름을 한 번의 조회로 붙여 firstRank 부터 순위를 매깁니다. */
    private List<RankRow> toRankRows(List<WeeklyPointTotal> totals, int firstRank) {
        if (totals.isEmpty()) {
            return List.of();
        }
        List<Long> memberIds = totals.stream().map(WeeklyPointTotal::memberId).toList();
        Map<Long, String> titleNames = memberProfileTitleRepository.findAllEquippedWithTitleByMemberIds(memberIds)
                .stream()
                .collect(Collectors.toMap(
                        memberProfileTitle -> memberProfileTitle.getMemberProfile().getId(),
                        memberProfileTitle -> memberProfileTitle.getTitle().getName(),
                        (first, second) -> first));
        List<RankRow> rows = new ArrayList<>(totals.size());
        for (int i = 0; i < totals.size(); i++) {
            WeeklyPointTotal total = totals.get(i);
            rows.add(new RankRow(firstRank + i, total.memberId(), total.nickname(),
                    titleNames.get(total.memberId()), total.points()));
        }
        return List.copyOf(rows);
    }

    private record CachedTop(List<RankRow> rows, Instant expiresAt) {
    }
}
