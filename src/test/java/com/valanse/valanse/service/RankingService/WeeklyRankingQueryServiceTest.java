package com.valanse.valanse.service.RankingService;

import com.valanse.valanse.repository.MemberProfileTitleRepository;
import com.valanse.valanse.repository.WeeklyPointTotal;
import com.valanse.valanse.repository.WeeklyRankingQueryRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 상위 목록 60초 캐시를 검증하는 단위 테스트입니다.
 */
class WeeklyRankingQueryServiceTest {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");

    private WeeklyRankingQueryRepository queryRepository;
    private MemberProfileTitleRepository memberProfileTitleRepository;
    private MutableClock clock;
    private WeeklyRankingQueryService service;
    private WeekRange week;

    @BeforeEach
    void setUp() {
        queryRepository = mock(WeeklyRankingQueryRepository.class);
        memberProfileTitleRepository = mock(MemberProfileTitleRepository.class);
        clock = new MutableClock(Instant.parse("2025-03-12T03:00:00Z"));
        service = new WeeklyRankingQueryService(queryRepository, memberProfileTitleRepository, clock);
        week = new WeeklyRankingCalculator(clock).range(LocalDate.of(2025, 3, 12));
        when(queryRepository.findTop(any(), any(), anyInt())).thenReturn(List.of(
                new WeeklyPointTotal(1L, "일등", 30L, LocalDateTime.of(2025, 3, 10, 0, 0))));
        when(memberProfileTitleRepository.findAllEquippedWithTitleByMemberIds(any())).thenReturn(List.of());
    }

    @Test
    @DisplayName("캐시는 60초 동안 같은 결과를 주고, 지나면 다시 조회한다")
    void 캐시는_60초_동안_같은_결과() {
        List<RankRow> first = service.top(week, 20);
        clock.advance(Duration.ofSeconds(59));
        List<RankRow> cached = service.top(week, 20);

        assertThat(cached).isEqualTo(first);
        verify(queryRepository, times(1)).findTop(any(), any(), anyInt());

        clock.advance(Duration.ofSeconds(1));
        service.top(week, 20);

        verify(queryRepository, times(2)).findTop(any(), any(), anyInt());
    }

    @Test
    @DisplayName("캐시된 상위 목록에서 요청한 개수만큼 잘라준다")
    void 캐시된_목록을_limit만큼_자른다() {
        when(queryRepository.findTop(any(), any(), anyInt())).thenReturn(List.of(
                new WeeklyPointTotal(1L, "일등", 30L, LocalDateTime.of(2025, 3, 10, 0, 0)),
                new WeeklyPointTotal(2L, "이등", 20L, LocalDateTime.of(2025, 3, 10, 0, 0))));

        assertThat(service.top(week, 20)).hasSize(2);
        assertThat(service.top(week, 1)).extracting(RankRow::memberId).containsExactly(1L);
        verify(queryRepository, times(1)).findTop(any(), any(), anyInt());
    }

    @Test
    @DisplayName("computeTop 은 캐시를 거치지 않고 매번 새로 조회한다")
    void computeTop은_캐시를_거치지_않는다() {
        service.top(week, 20);

        List<RankRow> fresh = service.computeTop(week, 3);
        service.computeTop(week, 3);

        assertThat(fresh).extracting(RankRow::memberId).containsExactly(1L);
        verify(queryRepository, times(1)).findTop(any(), any(), eq(20));
        verify(queryRepository, times(2)).findTop(any(), any(), eq(3));
    }

    /** 테스트에서 시간을 앞으로 돌릴 수 있는 고정 시계입니다. */
    private static final class MutableClock extends Clock {
        private Instant instant;

        private MutableClock(Instant instant) {
            this.instant = instant;
        }

        void advance(Duration duration) {
            instant = instant.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return KST;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }
}
