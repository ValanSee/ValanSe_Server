package com.valanse.valanse.service.ContentSeedService;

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
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * findPostsCreatedToday()의 KST 자정 경계를 검증하는 통합 테스트입니다(#386).
 *
 * <p>vote.created_at은 UTC로 저장되는데 clock은 Asia/Seoul(KST, UTC+9)이다. KST 자정을
 * UTC로 변환하지 않고 그대로 비교하면 경계가 9시간 늦게 잡혀, KST 00:00~08:59에 생성된
 * 글이 "어제"로 밀려나 당일 재검사에서 빠진다. 시계를 2026-12-09T05:00:00 KST(자정 경계
 * 버그가 있었다면 걸렸을 구간 안)로 고정해 이 경계를 결정적으로 검증한다.
 *
 * <p>이 클래스를 {@link ContentSeedCandidateQueryServiceTest}와 분리한 이유: 그 쪽은 시계를
 * 고정하지 않은 채 LocalDateTime.now()의 실제 현재 시각을 기준으로 상대적인 날짜 픽스처를
 * 쓰는 기존 테스트가 많아, 같은 파일에 고정 시계를 두면 그 테스트들이 "고정된 시각"과
 * "실제 현재 시각"의 괴리에 따라 깨지기 쉬워진다.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class ContentSeedCandidateQueryServiceMidnightBoundaryTest {

    @TestConfiguration
    static class FixedClockConfig {
        @Bean
        @Primary
        Clock fixedClock() {
            return Clock.fixed(Instant.parse("2026-12-08T20:00:00Z"), ZoneId.of("Asia/Seoul"));
        }
    }

    @Autowired private ContentSeedCandidateQueryService candidateQueryService;
    @Autowired private MemberRepository memberRepository;
    @Autowired private VoteRepository voteRepository;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private EntityManager em;

    @Test
    @DisplayName("KST 자정 직후(00:00~08:59)에 생성된 글도 당일 재검사 대상에 포함된다")
    void KST_자정_직후에_생성된_글도_당일_재검사_대상에_포함된다() {
        Vote vote = saveVote("자정 직후 글");
        // KST 2026-12-09 02:00:00 = UTC 2026-12-08 17:00:00. UTC 변환 없이 비교하면(버그)
        // "오늘(UTC 2026-12-09 00:00:00) 이전"으로 밀려나 제외된다.
        setCreatedAtUtc(vote, "2026-12-08 17:00:00");

        List<RecentPost> result = candidateQueryService.findPostsCreatedToday();

        assertThat(result).extracting(RecentPost::title).contains("자정 직후 글");
    }

    @Test
    @DisplayName("KST 전날(자정 이전)에 생성된 글은 당일 재검사 대상이 아니다")
    void KST_전날에_생성된_글은_당일_재검사_대상이_아니다() {
        Vote vote = saveVote("전날 글");
        // KST 2026-12-08 23:00:00 = UTC 2026-12-08 14:00:00. 명백히 어제이므로 경계와 무관하게 제외돼야 한다.
        setCreatedAtUtc(vote, "2026-12-08 14:00:00");

        List<RecentPost> result = candidateQueryService.findPostsCreatedToday();

        assertThat(result).extracting(RecentPost::title).doesNotContain("전날 글");
    }

    private Vote saveVote(String title) {
        String socialId = "midnight-boundary-" + System.nanoTime();
        Member member = memberRepository.save(Member.builder()
                .socialId(socialId)
                .email(socialId + "@example.com")
                .name(socialId)
                .nickname(socialId)
                .role(Role.USER)
                .socialType(SocialType.KAKAO)
                .isBot(false)
                .build());

        Vote vote = Vote.builder()
                .member(member)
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
    private void setCreatedAtUtc(Vote vote, String utc) {
        jdbcTemplate.update("update vote set created_at = ? where id = ?",
                java.sql.Timestamp.valueOf(utc), vote.getId());
        em.clear();
    }
}
