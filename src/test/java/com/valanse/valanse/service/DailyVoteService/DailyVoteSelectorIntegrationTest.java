package com.valanse.valanse.service.DailyVoteService;

import com.valanse.valanse.domain.DailyVote;
import com.valanse.valanse.domain.Member;
import com.valanse.valanse.domain.Report;
import com.valanse.valanse.domain.Vote;
import com.valanse.valanse.domain.VoteOption;
import com.valanse.valanse.domain.enums.DailyVoteSource;
import com.valanse.valanse.domain.enums.PinType;
import com.valanse.valanse.domain.enums.ReportReason;
import com.valanse.valanse.domain.enums.ReportType;
import com.valanse.valanse.domain.enums.Role;
import com.valanse.valanse.domain.enums.SocialType;
import com.valanse.valanse.domain.enums.VoteCategory;
import com.valanse.valanse.domain.enums.VoteLabel;
import com.valanse.valanse.repository.DailyVoteRepository;
import com.valanse.valanse.repository.MemberRepository;
import com.valanse.valanse.repository.ReportRepository;
import com.valanse.valanse.repository.VoteRepository;
import com.valanse.valanse.service.ContentSeedService.ClaudeContentGenerator;
import com.valanse.valanse.service.ContentSeedService.GenerationResult;
import com.valanse.valanse.service.ContentSeedService.SemanticDuplicateVerdict;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.when;

/**
 * 오늘의 밸런스 자동 선정 후보 쿼리와 ensureAutoFor 동작을 H2 로 검증하는 통합 테스트입니다.
 * 시계는 2026-11-26 10:00 KST 로 고정하며, 14일 경계는 2026-11-12 00:00 KST(= 11-11 15:00 UTC)입니다.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class DailyVoteSelectorIntegrationTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 26);

    @TestConfiguration
    static class FixedClockConfig {
        @Bean
        @Primary
        Clock fixedClock() {
            return Clock.fixed(Instant.parse("2026-11-26T01:00:00Z"), ZoneId.of("Asia/Seoul"));
        }
    }

    @Autowired private DailyVoteSelector selector;
    @Autowired private MemberRepository memberRepository;
    @Autowired private VoteRepository voteRepository;
    @Autowired private DailyVoteRepository dailyVoteRepository;
    @Autowired private ReportRepository reportRepository;
    @Autowired private EntityManager em;
    @Autowired private JdbcTemplate jdbcTemplate;

    // 실제 Claude API를 부르지 않도록 대체한다. DailyVoteSelector는 fail-closed라(#386)
    // 스텁하지 않은 호출은 null -> 예외 -> "유사함(건너뛰기)"으로 처리된다 - 최근 선정 글이
    // 있는 테스트는 통과시키고 싶은 후보에 대해 명시적으로 "중복 아님" 판정을 스텁해야 한다.
    @MockitoBean private ClaudeContentGenerator contentGenerator;

    @Test
    @DisplayName("선택지가 3개면 후보가 아니다")
    void 선택지가_3개면_후보가_아니다() {
        Vote threeOptions = saveVote(false, 0, 3);
        Vote twoOptions = saveVote(false, 0, 2);
        setCreatedAtUtc(threeOptions, "2026-11-25 00:00:00");
        setCreatedAtUtc(twoOptions, "2026-11-20 00:00:00");

        assertThat(selector.pickCandidate()).map(Vote::getId).contains(twoOptions.getId());
    }

    @Test
    @DisplayName("신고된 게임은 후보가 아니다")
    void 신고된_게임은_후보가_아니다() {
        Vote reported = saveVote(false, 0, 2);
        Vote clean = saveVote(false, 0, 2);
        setCreatedAtUtc(reported, "2026-11-25 00:00:00");
        setCreatedAtUtc(clean, "2026-11-20 00:00:00");
        reportRepository.saveAndFlush(Report.builder()
                .member(saveMember(false)).reportType(ReportType.VOTE)
                .targetId(reported.getId()).reason(ReportReason.SPAM).build());

        assertThat(selector.pickCandidate()).map(Vote::getId).contains(clean.getId());
    }

    @Test
    @DisplayName("이미 오늘의 게임이었던 게임은 후보가 아니다")
    void 이미_오늘의_게임이었던_게임은_후보가_아니다() {
        Vote used = saveVote(false, 0, 2);
        Vote fresh = saveVote(false, 0, 2);
        setCreatedAtUtc(used, "2026-11-25 00:00:00");
        setCreatedAtUtc(fresh, "2026-11-20 00:00:00");
        DailyVote past = DailyVote.builder().voteDate(TODAY.minusDays(3)).build();
        past.assign(used, DailyVoteSource.AUTO);
        dailyVoteRepository.saveAndFlush(past);
        // used가 최근 14일(recentSelectionGuardDays) 안에 선정된 글로 잡히므로, 그와 비교되는
        // fresh가 "중복 아님"으로 판정돼야 통과한다 - fail-closed라 스텁 없인 건너뛰어진다(#386).
        when(contentGenerator.checkSemanticDuplicate(any(), any()))
                .thenReturn(new GenerationResult<>(new SemanticDuplicateVerdict(false, "다른 주제"), 1, 1));

        assertThat(selector.pickCandidate()).map(Vote::getId).contains(fresh.getId());
    }

    @Test
    @DisplayName("삭제된 게임은 후보가 아니다")
    void 삭제된_게임은_후보가_아니다() {
        Vote deleted = saveVote(false, 0, 2);
        Vote alive = saveVote(false, 0, 2);
        setCreatedAtUtc(deleted, "2026-11-25 00:00:00");
        setCreatedAtUtc(alive, "2026-11-20 00:00:00");
        jdbcTemplate.update("update vote set deleted_at = ? where id = ?", LocalDateTime.of(2026, 11, 25, 1, 0), deleted.getId());
        em.clear();

        assertThat(selector.pickCandidate()).map(Vote::getId).contains(alive.getId());
    }

    @Test
    @DisplayName("최근 14일 게임이 있으면 최신순으로, 경계 이전 게임은 제외한다")
    void 최근_14일_게임은_최신순으로_고른다() {
        Vote older = saveVote(false, 999, 2);
        Vote newer = saveVote(false, 0, 2);
        Vote beforeBoundary = saveVote(false, 5000, 2);
        setCreatedAtUtc(older, "2026-11-15 00:00:00");
        setCreatedAtUtc(newer, "2026-11-24 00:00:00");
        // 경계(11-11 15:00 UTC) 직전이라 최근 14일에 들지 않는다.
        setCreatedAtUtc(beforeBoundary, "2026-11-11 14:59:59");

        assertThat(selector.pickCandidate()).map(Vote::getId).contains(newer.getId());
    }

    @Test
    @DisplayName("14일 경계 시각 정각에 생성된 게임은 최근 게임에 포함된다")
    void 경계_정각_게임은_최근_게임이다() {
        Vote onBoundary = saveVote(false, 0, 2);
        Vote highScoreOld = saveVote(false, 5000, 2);
        setCreatedAtUtc(onBoundary, "2026-11-11 15:00:00");
        setCreatedAtUtc(highScoreOld, "2026-11-01 00:00:00");

        assertThat(selector.pickCandidate()).map(Vote::getId).contains(onBoundary.getId());
    }

    @Test
    @DisplayName("최근 14일 게임이 없으면 반응성순으로 고른다")
    void 최근_14일_게임이_없으면_반응성순으로_고른다() {
        Vote low = saveVote(false, 10, 2);
        Vote high = saveVote(false, 500, 2);
        setCreatedAtUtc(low, "2026-10-01 00:00:00");
        setCreatedAtUtc(high, "2026-09-01 00:00:00");

        assertThat(selector.pickCandidate()).map(Vote::getId).contains(high.getId());
    }

    @Test
    @DisplayName("봇이 만든 게임도 후보다")
    void 봇이_만든_게임도_후보다() {
        Vote botVote = saveVote(true, 0, 2);
        setCreatedAtUtc(botVote, "2026-11-25 00:00:00");

        assertThat(selector.pickCandidate()).map(Vote::getId).contains(botVote.getId());
    }

    @Test
    @DisplayName("후보가 없으면 ensureAutoFor 는 비어 있다")
    void 후보가_없으면_ensureAutoFor는_비어있다() {
        assertThat(selector.ensureAutoFor(TODAY.plusDays(1))).isEmpty();
    }

    @Test
    @DisplayName("ensureAutoFor 는 없는 날짜를 AUTO 로 채운다")
    void ensureAutoFor는_없는_날짜를_AUTO로_채운다() {
        Vote vote = saveVote(false, 0, 2);
        setCreatedAtUtc(vote, "2026-11-25 00:00:00");

        Optional<DailyVote> result = selector.ensureAutoFor(TODAY.plusDays(1));

        assertThat(result).isPresent();
        assertThat(result.get().getVoteId()).isEqualTo(vote.getId());
        assertThat(result.get().getSource()).isEqualTo(DailyVoteSource.AUTO);
        assertThat(dailyVoteRepository.findById(TODAY.plusDays(1))).isPresent();
    }

    @Test
    @DisplayName("예약이 있으면 ensureAutoFor 는 덮어쓰지 않는다")
    void 예약이_있으면_ensureAutoFor는_덮어쓰지_않는다() {
        Vote reservedVote = saveVote(false, 0, 2);
        Vote candidate = saveVote(false, 0, 2);
        setCreatedAtUtc(candidate, "2026-11-25 00:00:00");
        DailyVote reserved = DailyVote.builder().voteDate(TODAY.plusDays(1)).build();
        reserved.assign(reservedVote, DailyVoteSource.RESERVED);
        dailyVoteRepository.saveAndFlush(reserved);

        DailyVote result = selector.ensureAutoFor(TODAY.plusDays(1)).orElseThrow();

        assertThat(result.getVoteId()).isEqualTo(reservedVote.getId());
        assertThat(result.getSource()).isEqualTo(DailyVoteSource.RESERVED);
    }

    @Test
    @DisplayName("제목에 TEST가 포함되면 후보가 아니다")
    void 제목에_TEST가_포함되면_후보가_아니다() {
        Vote testTitled = saveVote("[ TEST ] 슈퍼 유저 댓글 삭제하기", false, 0, 2);
        Vote clean = saveVote("일반 제목", false, 0, 2);
        setCreatedAtUtc(testTitled, "2026-11-25 00:00:00");
        setCreatedAtUtc(clean, "2026-11-20 00:00:00");

        assertThat(selector.pickCandidate()).map(Vote::getId).contains(clean.getId());
    }

    @Test
    @DisplayName("제목에 테스트가 포함되면(대소문자·공백 무시) 후보가 아니다")
    void 제목에_테스트가_포함되면_후보가_아니다() {
        Vote testTitled = saveVote("투표 삭제 테스트", false, 0, 2);
        Vote clean = saveVote("일반 제목", false, 0, 2);
        setCreatedAtUtc(testTitled, "2026-11-25 00:00:00");
        setCreatedAtUtc(clean, "2026-11-20 00:00:00");

        assertThat(selector.pickCandidate()).map(Vote::getId).contains(clean.getId());
    }

    @Test
    @DisplayName("최근 선정된 글과 의미상 유사하면 후보가 아니다")
    void 최근_선정된_글과_의미상_유사하면_후보가_아니다() {
        Vote recentlySelected = saveVote("연애할 때 연락 빈도 어느 정도", false, 0, 2);
        Vote similarNew = saveVote("커플 연락 빈도 어느 정도가 적당할까", false, 0, 2);
        Vote distinctNew = saveVote("오늘 점심 뭐 먹지", false, 0, 2);
        setCreatedAtUtc(recentlySelected, "2026-11-20 00:00:00");
        setCreatedAtUtc(similarNew, "2026-11-25 00:00:00");
        setCreatedAtUtc(distinctNew, "2026-11-24 00:00:00");

        DailyVote past = DailyVote.builder().voteDate(TODAY.minusDays(2)).build();
        past.assign(recentlySelected, DailyVoteSource.AUTO);
        dailyVoteRepository.saveAndFlush(past);

        // fail-closed라(#386) 기본값을 먼저 "중복 아님"으로 깔고, 실제로 유사한 후보만 덮어
        // "중복"으로 스텁한다 - 그래야 distinctNew가 스텁 없이 건너뛰어지지 않는다.
        when(contentGenerator.checkSemanticDuplicate(any(), any()))
                .thenReturn(new GenerationResult<>(new SemanticDuplicateVerdict(false, "다른 주제"), 1, 1));
        when(contentGenerator.checkSemanticDuplicate(
                argThat(post -> post != null && post.title().equals("커플 연락 빈도 어느 정도가 적당할까")), any()))
                .thenReturn(new GenerationResult<>(new SemanticDuplicateVerdict(true, "같은 주제"), 1, 1));

        assertThat(selector.pickCandidate()).map(Vote::getId).contains(distinctNew.getId());
    }

    @Test
    @DisplayName("의미상 유사도 체크 호출이 실패하면(fail-closed) 이 후보를 건너뛰고 다음 후보를 찾는다")
    void 의미상_유사도_체크가_실패하면_건너뛰고_다음_후보를_찾는다() {
        Vote recentlySelected = saveVote("아무 주제 글", false, 0, 2);
        Vote checkFails = saveVote("체크가 실패하는 글", false, 0, 2);
        Vote fallback = saveVote("정상적으로 통과할 글", false, 0, 2);
        setCreatedAtUtc(recentlySelected, "2026-11-20 00:00:00");
        setCreatedAtUtc(checkFails, "2026-11-25 00:00:00");
        setCreatedAtUtc(fallback, "2026-11-24 00:00:00");

        DailyVote past = DailyVote.builder().voteDate(TODAY.minusDays(2)).build();
        past.assign(recentlySelected, DailyVoteSource.AUTO);
        dailyVoteRepository.saveAndFlush(past);

        when(contentGenerator.checkSemanticDuplicate(any(), any()))
                .thenReturn(new GenerationResult<>(new SemanticDuplicateVerdict(false, "다른 주제"), 1, 1));
        when(contentGenerator.checkSemanticDuplicate(
                argThat(post -> post != null && post.title().equals("체크가 실패하는 글")), any()))
                .thenThrow(new RuntimeException("Claude 호출 실패"));

        assertThat(selector.pickCandidate()).map(Vote::getId).contains(fallback.getId());
    }

    @Test
    @DisplayName("한 페이지가 모두 제외돼도 다음 페이지에서 적격 후보를 계속 찾는다")
    void 한_페이지가_모두_제외돼도_다음_페이지를_계속_찾는다() {
        // 페이지 크기(CANDIDATE_PAGE_SIZE)만큼 TEST 제목 후보로 1페이지를 가득 채운다 - 전부
        // 제외되므로 2페이지로 넘어가야만 아래 적격 후보를 찾을 수 있다(#386).
        for (int i = 0; i < DailyVoteSelector.CANDIDATE_PAGE_SIZE; i++) {
            Vote testTitled = saveVote("테스트 글 " + i, false, 0, 2);
            setCreatedAtUtc(testTitled, "2026-11-25 00:00:" + String.format("%02d", i));
        }
        Vote eligibleOnNextPage = saveVote("이번엔 통과할 글", false, 0, 2);
        setCreatedAtUtc(eligibleOnNextPage, "2026-11-20 00:00:00");

        assertThat(selector.pickCandidate()).map(Vote::getId).contains(eligibleOnNextPage.getId());
    }

    @Test
    @DisplayName("적격 후보가 모두 제외되면 선정하지 않는다")
    void 적격_후보가_모두_제외되면_선정하지_않는다() {
        Vote onlyTestTitled = saveVote("회원 테스트 글", false, 0, 2);
        setCreatedAtUtc(onlyTestTitled, "2026-11-25 00:00:00");

        assertThat(selector.pickCandidate()).isEmpty();
    }

    private Member saveMember(boolean isBot) {
        String socialId = "selector-" + System.nanoTime();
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

    private Vote saveVote(boolean botAuthor, int reactivityScore, int optionCount) {
        return saveVote("vote", botAuthor, reactivityScore, optionCount);
    }

    private Vote saveVote(String title, boolean botAuthor, int reactivityScore, int optionCount) {
        Vote vote = Vote.builder()
                .member(saveMember(botAuthor))
                .title(title)
                .content("content")
                .category(VoteCategory.ALL)
                .totalVoteCount(0)
                .reactivityScore(reactivityScore)
                .pinType(PinType.NONE)
                .build();
        VoteLabel[] labels = {VoteLabel.A, VoteLabel.B, VoteLabel.C};
        for (int i = 0; i < optionCount; i++) {
            vote.addVoteOption(VoteOption.builder()
                    .content("opt" + i).label(labels[i]).voteCount(0).build());
        }
        return voteRepository.saveAndFlush(vote);
    }

    /** createdAt 은 감사(Auditing) 필드라 네이티브 쿼리로 UTC 값을 직접 지정합니다. */
    private void setCreatedAtUtc(Vote vote, String utc) {
        jdbcTemplate.update("update vote set created_at = ? where id = ?",
                java.sql.Timestamp.valueOf(utc), vote.getId());
        em.clear();
    }
}
