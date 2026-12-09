package com.valanse.valanse.service.DailyVoteService;

import com.valanse.valanse.common.config.DailyVoteProperties;
import com.valanse.valanse.domain.DailyVote;
import com.valanse.valanse.domain.Vote;
import com.valanse.valanse.domain.VoteOption;
import com.valanse.valanse.domain.enums.DailyVoteSource;
import com.valanse.valanse.domain.enums.VoteLabel;
import com.valanse.valanse.repository.DailyVoteRepository;
import com.valanse.valanse.repository.VoteRepository;
import com.valanse.valanse.service.ContentSeedService.GeneratableVoteCategory;
import com.valanse.valanse.service.ContentSeedService.GeneratedPost;
import com.valanse.valanse.service.ContentSeedService.RecentPost;
import com.valanse.valanse.service.ContentSeedService.SemanticDuplicateGuard;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

@Component
@RequiredArgsConstructor
/**
 * 오늘의 밸런스 후보를 자동으로 고르고, 예약이 없는 날짜에 AUTO 로 채우는 선정 컴포넌트 코드입니다.
 */
public class DailyVoteSelector {

    private static final int RECENT_DAYS = 14;
    // 후보를 1개만 보면 테스트 제목·최근 유사 주제를 걸러낼 다음 후보가 없으므로, 넉넉히 상위 N개를 받아 걸러낸다(#386).
    private static final Pageable CANDIDATE_POOL = PageRequest.of(0, 10);

    private final VoteRepository voteRepository;
    private final DailyVoteRepository dailyVoteRepository;
    private final DailyVoteProperties properties;
    private final SemanticDuplicateGuard semanticDuplicateGuard;
    private final Clock clock;

    /**
     * 최근 14일(KST 기준) 안에 생성된 후보를 최신순으로 우선 고르고, 없으면 반응성 점수 순으로 고릅니다.
     * 두 탐색 모두에서 제목에 TEST/테스트가 포함되거나 최근 선정된 글과 주제가 비슷한 후보는 건너뜁니다(#386).
     */
    public Optional<Vote> pickCandidate() {
        LocalDateTime boundaryUtc = toUtc(LocalDate.now(clock).minusDays(RECENT_DAYS).atStartOfDay());
        List<Vote> recentlySelected = recentlySelectedVotes();

        return firstEligible(voteRepository.findDailyCandidatesRecent(boundaryUtc, CANDIDATE_POOL), recentlySelected)
                .or(() -> firstEligible(voteRepository.findDailyCandidatesByReactivity(CANDIDATE_POOL), recentlySelected));
    }

    private List<Vote> recentlySelectedVotes() {
        LocalDate sinceDate = LocalDate.now(clock).minusDays(properties.getRecentSelectionGuardDays());
        return dailyVoteRepository.findSelectedVotesSince(sinceDate);
    }

    private Optional<Vote> firstEligible(List<Vote> candidates, List<Vote> recentlySelected) {
        return candidates.stream()
                .filter(candidate -> !isTestTitle(candidate.getTitle()))
                .filter(candidate -> !isSimilarToRecentlySelected(candidate, recentlySelected))
                .findFirst();
    }

    // 대소문자·공백 차이를 정규화해 TEST/테스트가 포함된 제목을 후보에서 제외한다(#386).
    private boolean isTestTitle(String title) {
        String normalized = title.toLowerCase(Locale.ROOT).replaceAll("\\s+", "");
        return normalized.contains("test") || normalized.contains("테스트");
    }

    // 최근 N일간 실제 선정된 글과 "표현만 다른 사실상 동일한 주제"인지, 361번에서 만든 AI 기반
    // 의미상 중복 검사기를 그대로 재사용해 판정한다. 호출 실패 시 기존과 동일하게 fail-open(통과)된다(#386).
    private boolean isSimilarToRecentlySelected(Vote candidate, List<Vote> recentlySelected) {
        if (recentlySelected.isEmpty()) {
            return false;
        }
        return semanticDuplicateGuard.isSemanticDuplicate(toGeneratedPost(candidate), toRecentPosts(recentlySelected));
    }

    private GeneratedPost toGeneratedPost(Vote vote) {
        VoteOption optionA = findOption(vote, VoteLabel.A);
        VoteOption optionB = findOption(vote, VoteLabel.B);
        String body = vote.getContent() == null ? "" : vote.getContent();
        return new GeneratedPost(
                vote.getTitle(), body, optionA.getContent(), optionB.getContent(), toGeneratableCategory(vote), "");
    }

    private List<RecentPost> toRecentPosts(List<Vote> votes) {
        return votes.stream().map(this::toRecentPost).toList();
    }

    private RecentPost toRecentPost(Vote vote) {
        VoteOption optionA = findOption(vote, VoteLabel.A);
        VoteOption optionB = findOption(vote, VoteLabel.B);
        return new RecentPost(vote.getTitle(), toGeneratableCategory(vote), optionA.getContent(), optionB.getContent());
    }

    private VoteOption findOption(Vote vote, VoteLabel label) {
        return vote.getVoteOptions().stream()
                .filter(option -> option.getLabel() == label)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException(
                        "선택지 " + label + " 가 없는 게임입니다. voteId=" + vote.getId()));
    }

    // GeneratedPost/RecentPost 스키마는 ALL 카테고리를 허용하지 않으므로, 매핑할 수 없는 카테고리는
    // ETC 로 대체한다 - 의미상 중복 판정 프롬프트는 category 를 비교에 쓰지 않으므로 결과에 영향이 없다.
    private GeneratableVoteCategory toGeneratableCategory(Vote vote) {
        try {
            return GeneratableVoteCategory.valueOf(vote.getCategory().name());
        } catch (IllegalArgumentException | NullPointerException e) {
            return GeneratableVoteCategory.ETC;
        }
    }

    /**
     * 해당 날짜의 오늘의 게임이 없으면 후보로 AUTO 생성합니다. 이미 있으면(예약 포함) 그대로 반환하고, 후보가 없으면 비어 있습니다.
     */
    @Transactional
    public Optional<DailyVote> ensureAutoFor(LocalDate date) {
        Optional<DailyVote> existing = dailyVoteRepository.findById(date);
        if (existing.isPresent()) {
            return existing;
        }
        return pickCandidate().map(vote -> {
            DailyVote dailyVote = DailyVote.builder().voteDate(date).build();
            dailyVote.assign(vote, DailyVoteSource.AUTO);
            return dailyVoteRepository.save(dailyVote);
        });
    }

    private LocalDateTime toUtc(LocalDateTime koreaWallClock) {
        return koreaWallClock.atZone(clock.getZone())
                .withZoneSameInstant(ZoneOffset.UTC)
                .toLocalDateTime();
    }
}
