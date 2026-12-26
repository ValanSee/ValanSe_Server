package com.valanse.valanse.service.ContentSeedService;

import com.valanse.valanse.common.config.ContentSeedProperties;
import com.valanse.valanse.domain.Member;
import com.valanse.valanse.domain.Vote;
import com.valanse.valanse.domain.VoteOption;
import com.valanse.valanse.domain.enums.PinType;
import com.valanse.valanse.domain.enums.Role;
import com.valanse.valanse.domain.enums.SocialType;
import com.valanse.valanse.domain.enums.VoteCategory;
import com.valanse.valanse.domain.enums.VoteLabel;
import com.valanse.valanse.repository.MemberRepository;
import com.valanse.valanse.repository.VoteRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * findInteractionCandidates()의 targetVoteLookbackDays 경계가 KST/UTC 변환을 제대로
 * 반영하는지 검증하는 통합 테스트입니다(#394).
 *
 * <p>vote.created_at은 UTC로 저장되는데 clock은 Asia/Seoul(KST, UTC+9)이다. lookback 경계
 * ({@code since})를 KST 숫자값 그대로 UTC 컬럼과 비교하면, 실제 UTC 경계보다 9시간
 * 이르게(더 타이트하게) 잡혀 그 사이에 생성된 글이 억울하게 범위 밖으로 밀려난다.
 * 시계를 2026-12-15T04:00:00 KST로 고정해 이 경계를 결정적으로 검증한다.
 *
 * <p>이 클래스를 {@link ContentSeedCandidateQueryServiceTest}와 분리한 이유는
 * {@link ContentSeedCandidateQueryServiceMidnightBoundaryTest}와 같다 - 고정 시계를 기존
 * "실제 현재 시각 기준 상대 날짜" 테스트들과 같은 파일에 두면 서로 깨지기 쉬워진다.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class ContentSeedCandidateQueryServiceLookbackTimezoneTest {

    @TestConfiguration
    static class FixedClockConfig {
        @Bean
        @Primary
        Clock fixedClock() {
            return Clock.fixed(Instant.parse("2026-12-14T19:00:00Z"), ZoneId.of("Asia/Seoul"));
        }
    }

    @Autowired private ContentSeedCandidateQueryService candidateQueryService;
    @Autowired private ContentSeedProperties properties;
    @Autowired private Clock clock;
    @Autowired private MemberRepository memberRepository;
    @Autowired private VoteRepository voteRepository;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private EntityManager em;

    @Test
    @DisplayName("KST/UTC 변환을 반영한 lookback 경계 바로 안쪽(UTC 기준)에 생성된 글도 상호작용 후보에 포함된다")
    void findInteractionCandidates_IncludesVoteJustInsideUtcConvertedLookbackBoundary() {
        LocalDateTime nowUtc = LocalDateTime.now(clock)
                .atZone(clock.getZone())
                .withZoneSameInstant(ZoneOffset.UTC)
                .toLocalDateTime();
        LocalDateTime correctSinceUtc = nowUtc.minusDays(properties.getTargetVoteLookbackDays());

        Member creator = saveMember("lookback-tz-creator", false);
        Vote vote = saveVoteWithOptions(creator, "경계 안쪽 글");
        // UTC 변환 없이 비교하면(버그) KST 숫자값을 그대로 쓰므로 경계가 9시간 이르게(타이트하게)
        // 잡혀 제외된다. 실제 UTC 경계보다 3시간 뒤, 버그 경계(실제+9시간)보다는 앞인 지점.
        setCreatedAtUtc(vote.getId(), correctSinceUtc.plusHours(3));

        Member bot = saveMember("content-seed-bot-lookback-tz", true);

        List<CandidatePost> result = candidateQueryService.findInteractionCandidates(bot.getId(), Set.of(bot.getId()));

        assertThat(result).extracting(CandidatePost::id).contains(vote.getId());
    }

    private Member saveMember(String socialId, boolean isBot) {
        return memberRepository.save(Member.builder()
                .socialId(socialId)
                .email(socialId + "@example.com")
                .name(socialId)
                .nickname(socialId)
                .role(Role.USER)
                .socialType(SocialType.KAKAO)
                .isBot(isBot)
                .build());
    }

    private Vote saveVoteWithOptions(Member creator, String title) {
        Vote vote = Vote.builder()
                .member(creator)
                .title(title)
                .content("content")
                .category(VoteCategory.FOOD)
                .totalVoteCount(0)
                .pinType(PinType.NONE)
                .build();
        vote.addVoteOption(VoteOption.builder().content("optA").label(VoteLabel.A).voteCount(0).build());
        vote.addVoteOption(VoteOption.builder().content("optB").label(VoteLabel.B).voteCount(0).build());
        return voteRepository.saveAndFlush(vote);
    }

    /** createdAt 은 감사(Auditing) 필드라 네이티브 쿼리로 UTC 값을 직접 지정합니다. */
    private void setCreatedAtUtc(Long voteId, LocalDateTime utc) {
        jdbcTemplate.update("update vote set created_at = ? where id = ?",
                java.sql.Timestamp.valueOf(utc), voteId);
        em.clear();
    }
}
