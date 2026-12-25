package com.valanse.valanse.service.ContentSeedService;

import com.valanse.valanse.common.config.ContentSeedProperties;
import com.valanse.valanse.domain.Comment;
import com.valanse.valanse.domain.CommentGroup;
import com.valanse.valanse.domain.Member;
import com.valanse.valanse.domain.Vote;
import com.valanse.valanse.domain.VoteOption;
import com.valanse.valanse.domain.enums.Role;
import com.valanse.valanse.domain.enums.SocialType;
import com.valanse.valanse.domain.enums.VoteCategory;
import com.valanse.valanse.domain.enums.VoteLabel;
import com.valanse.valanse.domain.mapping.MemberVoteOption;
import com.valanse.valanse.repository.CommentGroupRepository;
import com.valanse.valanse.repository.CommentRepository;
import com.valanse.valanse.repository.MemberProfileRepository;
import com.valanse.valanse.repository.MemberRepository;
import com.valanse.valanse.repository.MemberVoteOptionRepository;
import com.valanse.valanse.repository.VoteOptionRepository;
import com.valanse.valanse.repository.VoteRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * PR3-1 "생성 대상 조회"의 규칙(최근 활성 게시글, 7일 이내 활성 게시글, 우선순위,
 * 자기 글/기존 투표/기존 댓글 제외, 최근 최상위 댓글 첨부, 게시글당 자동 댓글 제한)이
 * 실제로 지켜지는지 검증하는 통합 테스트입니다.
 */
@SpringBootTest
@ActiveProfiles("test")
class ContentSeedCandidateQueryServiceTest {

    @Autowired private ContentSeedCandidateQueryService candidateQueryService;
    @Autowired private ContentSeedProperties properties;

    @Autowired private MemberRepository memberRepository;
    @Autowired private MemberProfileRepository memberProfileRepository;
    @Autowired private VoteRepository voteRepository;
    @Autowired private VoteOptionRepository voteOptionRepository;
    @Autowired private MemberVoteOptionRepository memberVoteOptionRepository;
    @Autowired private CommentGroupRepository commentGroupRepository;
    @Autowired private CommentRepository commentRepository;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void cleanUpBefore() {
        cleanUp();
    }

    @AfterEach
    void cleanUpAfter() {
        cleanUp();
    }

    @Test
    @DisplayName("최근 활성 게시글을 최신순으로 recentTitleLimit개까지만 반환한다")
    void findRecentActivePosts_LimitsToConfiguredCount() {
        int limit = properties.getRecentTitleLimit();
        Member creator = saveMember("recent-creator", false);
        for (int i = 0; i < limit + 3; i++) {
            saveVoteWithOptions(creator, "title-" + i, VoteCategory.FOOD, 2);
        }

        List<RecentPost> result = candidateQueryService.findRecentActivePosts();

        assertThat(result).hasSize(limit);
    }

    @Test
    @DisplayName("ALL 카테고리 게시글은 참고 목록에서 제외한다")
    void findRecentActivePosts_ExcludesAllCategory() {
        Member creator = saveMember("all-category-creator", false);
        saveVoteWithOptions(creator, "all-category-title", VoteCategory.ALL, 2);
        saveVoteWithOptions(creator, "food-title", VoteCategory.FOOD, 2);

        List<RecentPost> result = candidateQueryService.findRecentActivePosts();

        assertThat(result).extracting(RecentPost::title).containsExactly("food-title");
    }

    @Test
    @DisplayName("최근 활성 게시글에 A/B 선택지 내용을 함께 담아 반환한다 - 선택지 조합 중복 비교의 입력 (AC-013)")
    void findRecentActivePosts_IncludesOptionPair() {
        Member creator = saveMember("option-pair-creator", false);
        saveVoteWithOptions(creator, "option-pair-title", VoteCategory.FOOD, 2);

        List<RecentPost> result = candidateQueryService.findRecentActivePosts();

        assertThat(result).singleElement()
                .satisfies(post -> {
                    assertThat(post.optionA()).isEqualTo("option-" + VoteLabel.A);
                    assertThat(post.optionB()).isEqualTo("option-" + VoteLabel.B);
                });
    }

    @Test
    @DisplayName("선택지가 1개뿐인 게시글은 선택지 조합이 비어 반환된다 - 비교 대상에서 자연히 빠진다 (AC-013)")
    void findRecentActivePosts_LeavesOptionPairEmptyWhenNotTwoOptions() {
        Member creator = saveMember("single-option-creator", false);
        saveVoteWithOptions(creator, "single-option-title", VoteCategory.FOOD, 1);

        List<RecentPost> result = candidateQueryService.findRecentActivePosts();

        assertThat(result).singleElement()
                .satisfies(post -> assertThat(post.optionB()).isNull());
    }

    @Test
    @DisplayName("targetVoteLookbackDays보다 오래된 게시글은 상호작용 후보에서 제외한다")
    void findInteractionCandidates_ExcludesOldVotes() {
        Member creator = saveMember("lookback-creator", false);
        Vote recentVote = saveVoteWithOptions(creator, "recent", VoteCategory.FOOD, 2);
        setVoteCreatedAt(recentVote.getId(), LocalDateTime.now().minusDays(3));

        Vote oldVote = saveVoteWithOptions(creator, "old", VoteCategory.FOOD, 2);
        setVoteCreatedAt(oldVote.getId(), LocalDateTime.now().minusDays(properties.getTargetVoteLookbackDays() + 1));

        Member bot = saveMember("content-seed-bot-101", true);

        List<CandidatePost> result = candidateQueryService.findInteractionCandidates(bot.getId(), Set.of(bot.getId()));

        assertThat(result).extracting(CandidatePost::id).containsExactly(recentVote.getId());
    }

    @Test
    @DisplayName("숨긴 글은 상호작용 후보에서 제외한다")
    void findInteractionCandidates_ExcludesHiddenVotes() {
        Member creator = saveMember("hidden-creator", false);
        Vote normalVote = saveVoteWithOptions(creator, "normal", VoteCategory.FOOD, 2);
        Vote hiddenVote = saveVoteWithOptions(creator, "hidden", VoteCategory.FOOD, 2);
        jdbcTemplate.update("update vote set hidden_at = ? where id = ?", LocalDateTime.now(), hiddenVote.getId());
        Member bot = saveMember("content-seed-bot-102", true);

        List<CandidatePost> result = candidateQueryService.findInteractionCandidates(bot.getId(), Set.of(bot.getId()));

        assertThat(result).extracting(CandidatePost::id).containsExactly(normalVote.getId());
    }

    @Test
    @DisplayName("applyRecencyLimit=false(관리자 댓글 전용 수동 실행)이면 targetVoteLookbackDays보다 오래된 게시글도 후보에 포함한다")
    void findInteractionCandidates_WithRecencyLimitDisabled_IncludesOldVotes() {
        Member creator = saveMember("recency-disabled-creator", false);
        Vote recentVote = saveVoteWithOptions(creator, "recent", VoteCategory.FOOD, 2);
        setVoteCreatedAt(recentVote.getId(), LocalDateTime.now().minusDays(3));

        Vote oldVote = saveVoteWithOptions(creator, "old", VoteCategory.FOOD, 2);
        setVoteCreatedAt(oldVote.getId(), LocalDateTime.now().minusDays(properties.getTargetVoteLookbackDays() + 1));

        Member bot = saveMember("content-seed-bot-108", true);

        List<CandidatePost> result =
                candidateQueryService.findInteractionCandidates(bot.getId(), Set.of(bot.getId()), false);

        assertThat(result).extracting(CandidatePost::id)
                .containsExactlyInAnyOrder(recentVote.getId(), oldVote.getId());
    }

    @Test
    @DisplayName("applyRecencyLimit=false여도 후보 풀 크기는 상한(MAX_INTERACTION_CANDIDATES) 이하로 제한된다")
    void findInteractionCandidates_WithRecencyLimitDisabled_CapsCandidatePoolSize() {
        // 전체 이력을 후보로 삼더라도(이슈 #328), Claude 프롬프트에 그대로 들어가므로
        // 후보 수가 무한히 늘어나면 컨텍스트 초과/비용 증가/거대한 IN(...) 쿼리로
        // 이어진다 - 상한을 두어 가장 최근 후보만 프롬프트에 전달해야 한다.
        Member creator = saveMember("cap-creator", false);
        int voteCount = ContentSeedCandidateQueryService.MAX_INTERACTION_CANDIDATES + 10;
        for (int i = 0; i < voteCount; i++) {
            Vote v = saveVoteWithOptions(creator, "cap-vote-" + i, VoteCategory.FOOD, 2);
            setVoteCreatedAt(v.getId(), LocalDateTime.now().minusDays(voteCount - i));
        }

        Member bot = saveMember("content-seed-bot-109", true);

        List<CandidatePost> result =
                candidateQueryService.findInteractionCandidates(bot.getId(), Set.of(bot.getId()), false);

        assertThat(result).hasSize(ContentSeedCandidateQueryService.MAX_INTERACTION_CANDIDATES);
        // 상한에 걸리더라도 가장 최근(마지막으로 생성된) 게시글이 후보에 남아야 한다.
        assertThat(result).extracting(CandidatePost::id)
                .contains(voteCountLastId(voteCount));
    }

    @Test
    @DisplayName("상한에 걸리는 최신 N건이 모두 부적격(선택지 2개 아님)이어도 더 오래된 적격 게시글을 찾는다")
    void findInteractionCandidates_WithRecencyLimitDisabled_FindsOlderEligibleVoteBeyondCap() {
        // 상한을 ID 조회 단계(최신순)에서 먼저 적용하면, 상한 안에 든 후보가 전부
        // 부적격이어도 그보다 오래된 적격 후보를 아예 조회하지 못해 후보가 0건이 될 수
        // 있다 - 적격성(선택지 정확히 2개) 검사를 먼저 적용한 뒤 상한을 둬야 한다.
        Member creator = saveMember("cap-ineligible-creator", false);
        for (int i = 0; i < ContentSeedCandidateQueryService.MAX_INTERACTION_CANDIDATES; i++) {
            Vote ineligible = saveVoteWithOptions(creator, "ineligible-" + i, VoteCategory.FOOD, 3);
            setVoteCreatedAt(ineligible.getId(), LocalDateTime.now().minusMinutes(i));
        }
        Vote olderEligible = saveVoteWithOptions(creator, "older-eligible", VoteCategory.FOOD, 2);
        setVoteCreatedAt(olderEligible.getId(), LocalDateTime.now().minusDays(1));

        Member bot = saveMember("content-seed-bot-110", true);

        List<CandidatePost> result =
                candidateQueryService.findInteractionCandidates(bot.getId(), Set.of(bot.getId()), false);

        assertThat(result).extracting(CandidatePost::id).containsExactly(olderEligible.getId());
    }

    @Test
    @DisplayName("상한을 적용해도 오래된 실사용자 글이 최신 봇 글보다 우선된다")
    void findInteractionCandidates_WithRecencyLimitDisabled_PrioritizesOldHumanVoteOverRecentBotVotes() {
        // 상한을 ID 조회 단계(최신순)에서 먼저 적용하면, 실사용자 글이 아무리 오래됐어도
        // 최신 봇 글 N개에 밀려 상한 밖으로 잘릴 수 있다 - 우선순위(실사용자 > 봇) 정렬을
        // 먼저 적용한 뒤 상한을 둬야, 오래된 실사용자 글이 항상 살아남는다.
        Member human = saveMember("cap-priority-human", false);
        Vote oldHumanVote = saveVoteWithOptions(human, "old-human-vote", VoteCategory.FOOD, 2);
        setVoteCreatedAt(oldHumanVote.getId(), LocalDateTime.now().minusDays(100));

        int extraBotVotes = ContentSeedCandidateQueryService.MAX_INTERACTION_CANDIDATES + 9;
        for (int i = 0; i < extraBotVotes; i++) {
            Member otherBot = saveMember("cap-priority-other-bot-" + i, true);
            Vote botVote = saveVoteWithOptions(otherBot, "recent-bot-vote-" + i, VoteCategory.FOOD, 2);
            setVoteCreatedAt(botVote.getId(), LocalDateTime.now().minusMinutes(i));
        }

        Member bot = saveMember("content-seed-bot-111", true);

        List<CandidatePost> result =
                candidateQueryService.findInteractionCandidates(bot.getId(), Set.of(bot.getId()), false);

        assertThat(result).hasSize(ContentSeedCandidateQueryService.MAX_INTERACTION_CANDIDATES);
        assertThat(result.get(0).id()).isEqualTo(oldHumanVote.getId());
    }

    @Test
    @DisplayName("자동 생성(applyRecencyLimit=true)은 상한 없이 7일 내 모든 적격 후보를 조회한다")
    void findInteractionCandidates_AutoRun_IsNotCappedByMaxInteractionCandidates() {
        // 상한을 ID 조회 단계에서 무조건 적용하면, 7일 제한이 그대로 유지되는 주간
        // 자동 생성(applyRecencyLimit=true)의 기존 동작까지 바뀐다 - 상한은 관리자
        // 댓글 전용 수동 실행(applyRecencyLimit=false)에만 적용해야 한다.
        Member creator = saveMember("auto-run-no-cap-creator", false);
        int voteCount = ContentSeedCandidateQueryService.MAX_INTERACTION_CANDIDATES + 5;
        for (int i = 0; i < voteCount; i++) {
            Vote v = saveVoteWithOptions(creator, "auto-run-vote-" + i, VoteCategory.FOOD, 2);
            setVoteCreatedAt(v.getId(), LocalDateTime.now().minusDays(1));
        }

        Member bot = saveMember("content-seed-bot-112", true);

        List<CandidatePost> result = candidateQueryService.findInteractionCandidates(bot.getId(), Set.of(bot.getId()));

        assertThat(result).hasSize(voteCount);
    }

    @Test
    @DisplayName("탈퇴/퍼지로 member_id가 null인 게시글도 실사용자 우선순위(tier 0)로 후보에 포함된다")
    void findInteractionCandidates_WithRecencyLimitDisabled_IncludesWithdrawnMemberVoteAtTopPriority() {
        // vote.member.isBot처럼 member를 명시적으로 leftJoin하지 않고 경로로만 참조하면
        // Hibernate가 암묵적 INNER JOIN을 만들어, member_id가 null인(탈퇴/퍼지) 게시글이
        // CASE의 null 체크에 도달하기도 전에 결과에서 통째로 제거될 수 있다.
        Vote withdrawnVote = saveVoteWithoutMember("withdrawn-vote");
        setVoteCreatedAt(withdrawnVote.getId(), LocalDateTime.now().minusDays(100));

        int extraBotVotes = ContentSeedCandidateQueryService.MAX_INTERACTION_CANDIDATES + 9;
        for (int i = 0; i < extraBotVotes; i++) {
            Member otherBot = saveMember("withdrawn-priority-other-bot-" + i, true);
            Vote botVote = saveVoteWithOptions(otherBot, "withdrawn-recent-bot-vote-" + i, VoteCategory.FOOD, 2);
            setVoteCreatedAt(botVote.getId(), LocalDateTime.now().minusMinutes(i));
        }

        Member bot = saveMember("content-seed-bot-113", true);

        List<CandidatePost> result =
                candidateQueryService.findInteractionCandidates(bot.getId(), Set.of(bot.getId()), false);

        assertThat(result).hasSize(ContentSeedCandidateQueryService.MAX_INTERACTION_CANDIDATES);
        assertThat(result.get(0).id()).isEqualTo(withdrawnVote.getId());
    }

    @Test
    @DisplayName("상한에 걸리는 최신 N건이 선택지 개수만 2개이고 라벨이 A/B가 아니어도, 더 오래된 진짜 A/B 적격 게시글을 찾는다")
    void findInteractionCandidates_WithRecencyLimitDisabled_FindsOlderTrueAbEligibleVoteBeyondMislabeledCap() {
        // 선택지 "개수"가 2개인지만 SQL에서 확인하면, 라벨이 A+C/A+A처럼 A/B 조합이
        // 아닌 게시글도 상한(LIMIT) 슬롯을 차지해 더 오래된 진짜 A/B 적격 게시글을
        // 밀어낼 수 있다 - 라벨 A 존재·라벨 B 존재까지 SQL에서 함께 확인해야 한다.
        Member creator = saveMember("mislabeled-creator", false);
        for (int i = 0; i < ContentSeedCandidateQueryService.MAX_INTERACTION_CANDIDATES; i++) {
            Vote mislabeled = saveVoteWithLabels(creator, "mislabeled-" + i, VoteCategory.FOOD, VoteLabel.A, VoteLabel.C);
            setVoteCreatedAt(mislabeled.getId(), LocalDateTime.now().minusMinutes(i));
        }
        Vote olderTrueAb = saveVoteWithOptions(creator, "older-true-ab", VoteCategory.FOOD, 2);
        setVoteCreatedAt(olderTrueAb.getId(), LocalDateTime.now().minusDays(1));

        Member bot = saveMember("content-seed-bot-114", true);

        List<CandidatePost> result =
                candidateQueryService.findInteractionCandidates(bot.getId(), Set.of(bot.getId()), false);

        assertThat(result).extracting(CandidatePost::id).containsExactly(olderTrueAb.getId());
    }

    private Vote saveVoteWithoutMember(String title) {
        return inTransaction(() -> {
            Vote vote = Vote.builder()
                    .member(null)
                    .title(title)
                    .content("content")
                    .category(VoteCategory.FOOD)
                    .totalVoteCount(0)
                    .pinType(com.valanse.valanse.domain.enums.PinType.NONE)
                    .build();
            vote.addVoteOption(VoteOption.builder().content("option-A").label(VoteLabel.A).voteCount(0).build());
            vote.addVoteOption(VoteOption.builder().content("option-B").label(VoteLabel.B).voteCount(0).build());
            return voteRepository.saveAndFlush(vote);
        });
    }

    private Vote saveVoteWithLabels(Member member, String title, VoteCategory category, VoteLabel... labels) {
        return inTransaction(() -> {
            Member managedMember = memberRepository.findById(member.getId()).orElseThrow();
            Vote vote = Vote.builder()
                    .member(managedMember)
                    .title(title)
                    .content("content")
                    .category(category)
                    .totalVoteCount(0)
                    .pinType(com.valanse.valanse.domain.enums.PinType.NONE)
                    .build();
            for (VoteLabel label : labels) {
                vote.addVoteOption(VoteOption.builder()
                        .content("option-" + label)
                        .label(label)
                        .voteCount(0)
                        .build());
            }
            return voteRepository.saveAndFlush(vote);
        });
    }

    private Long voteCountLastId(int voteCount) {
        return voteRepository.findAll().stream()
                .filter(v -> ("cap-vote-" + (voteCount - 1)).equals(v.getTitle()))
                .findFirst()
                .orElseThrow()
                .getId();
    }

    @Test
    @DisplayName("봇 자신이 작성한 게시글은 후보에서 제외한다")
    void findInteractionCandidates_ExcludesSelfAuthoredVote() {
        Member bot = saveMember("content-seed-bot-102", true);
        Vote ownVote = saveVoteWithOptions(bot, "own-vote", VoteCategory.FOOD, 2);
        setVoteCreatedAt(ownVote.getId(), LocalDateTime.now().minusDays(1));

        Member other = saveMember("other-creator", false);
        Vote othersVote = saveVoteWithOptions(other, "others-vote", VoteCategory.FOOD, 2);
        setVoteCreatedAt(othersVote.getId(), LocalDateTime.now().minusDays(1));

        List<CandidatePost> result = candidateQueryService.findInteractionCandidates(bot.getId(), Set.of(bot.getId()));

        assertThat(result).extracting(CandidatePost::id).containsExactly(othersVote.getId());
    }

    @Test
    @DisplayName("봇이 이미 투표한 게시글은 후보에서 제외한다")
    void findInteractionCandidates_ExcludesAlreadyVotedVote() {
        Member creator = saveMember("already-voted-creator", false);
        Vote vote = saveVoteWithOptions(creator, "already-voted", VoteCategory.FOOD, 2);
        setVoteCreatedAt(vote.getId(), LocalDateTime.now().minusDays(1));

        Member bot = saveMember("content-seed-bot-103", true);
        saveMemberVoteOption(bot, vote, vote.getVoteOptions().get(0));

        List<CandidatePost> result = candidateQueryService.findInteractionCandidates(bot.getId(), Set.of(bot.getId()));

        assertThat(result).isEmpty();
    }

    @Test
    @DisplayName("봇이 이미 댓글을 남긴 게시글은 후보에서 제외한다")
    void findInteractionCandidates_ExcludesAlreadyCommentedVote() {
        Member creator = saveMember("already-commented-creator", false);
        Vote vote = saveVoteWithOptions(creator, "already-commented", VoteCategory.FOOD, 2);
        setVoteCreatedAt(vote.getId(), LocalDateTime.now().minusDays(1));
        CommentGroup group = saveCommentGroup(vote);

        Member bot = saveMember("content-seed-bot-104", true);
        saveTopLevelComment(vote, group, bot, "이미 남긴 댓글");

        List<CandidatePost> result = candidateQueryService.findInteractionCandidates(bot.getId(), Set.of(bot.getId()));

        assertThat(result).isEmpty();
    }

    @Test
    @DisplayName("봇 댓글이 maxCommentsPerVote만큼 이미 달린 게시글은 후보에서 제외한다")
    void findInteractionCandidates_ExcludesVoteAtBotCommentLimit() {
        Member creator = saveMember("comment-limit-creator", false);
        Vote vote = saveVoteWithOptions(creator, "comment-limit", VoteCategory.FOOD, 2);
        setVoteCreatedAt(vote.getId(), LocalDateTime.now().minusDays(1));
        CommentGroup group = saveCommentGroup(vote);

        for (int i = 0; i < properties.getMaxCommentsPerVote(); i++) {
            Member otherBot = saveMember("content-seed-bot-limit-" + i, true);
            saveTopLevelComment(vote, group, otherBot, "봇 댓글 " + i);
        }

        Member bot = saveMember("content-seed-bot-105", true);

        List<CandidatePost> result = candidateQueryService.findInteractionCandidates(bot.getId(), Set.of(bot.getId()));

        assertThat(result).isEmpty();
    }

    @Test
    @DisplayName("선택지가 2개(A, B)가 아닌 게시글은 후보에서 제외한다")
    void findInteractionCandidates_ExcludesVotesWithoutExactlyTwoOptions() {
        Member creator = saveMember("option-count-creator", false);
        Vote threeOptionVote = saveVoteWithOptions(creator, "three-options", VoteCategory.FOOD, 3);
        setVoteCreatedAt(threeOptionVote.getId(), LocalDateTime.now().minusDays(1));

        Vote twoOptionVote = saveVoteWithOptions(creator, "two-options", VoteCategory.FOOD, 2);
        setVoteCreatedAt(twoOptionVote.getId(), LocalDateTime.now().minusDays(1));

        Member bot = saveMember("content-seed-bot-106", true);

        List<CandidatePost> result = candidateQueryService.findInteractionCandidates(bot.getId(), Set.of(bot.getId()));

        assertThat(result).extracting(CandidatePost::id).containsExactly(twoOptionVote.getId());
    }

    @Test
    @DisplayName("우선순위는 실제 사용자 글 -> 이번 실행 봇 글 -> 기존 봇 글 순이다")
    void findInteractionCandidates_OrdersByAuthorPriority() {
        Member human = saveMember("priority-human", false);
        Vote humanVote = saveVoteWithOptions(human, "human-vote", VoteCategory.FOOD, 2);
        setVoteCreatedAt(humanVote.getId(), LocalDateTime.now().minusDays(3));

        Member thisRunBot = saveMember("content-seed-bot-this-run", true);
        Vote thisRunBotVote = saveVoteWithOptions(thisRunBot, "this-run-bot-vote", VoteCategory.FOOD, 2);
        setVoteCreatedAt(thisRunBotVote.getId(), LocalDateTime.now().minusDays(2));

        Member otherBot = saveMember("content-seed-bot-other-run", true);
        Vote otherBotVote = saveVoteWithOptions(otherBot, "other-bot-vote", VoteCategory.FOOD, 2);
        setVoteCreatedAt(otherBotVote.getId(), LocalDateTime.now().minusDays(1));

        Member readerBot = saveMember("content-seed-bot-reader", true);

        List<CandidatePost> result = candidateQueryService.findInteractionCandidates(
                readerBot.getId(), Set.of(thisRunBot.getId(), readerBot.getId()));

        assertThat(result).extracting(CandidatePost::id)
                .containsExactly(humanVote.getId(), thisRunBotVote.getId(), otherBotVote.getId());
    }

    @Test
    @DisplayName("최근 최상위 댓글을 commentContextLimit개까지 마스킹해서 붙인다")
    void findInteractionCandidates_AttachesMaskedRecentTopLevelComments() {
        Member creator = saveMember("comment-context-creator", false);
        Vote vote = saveVoteWithOptions(creator, "comment-context", VoteCategory.FOOD, 2);
        setVoteCreatedAt(vote.getId(), LocalDateTime.now().minusDays(1));
        CommentGroup group = saveCommentGroup(vote);

        int extra = 2;
        int total = properties.getCommentContextLimit() + extra;
        Comment lastTopLevelComment = null;
        for (int i = 0; i < total; i++) {
            Member commenter = saveMember("comment-context-commenter-" + i, false);
            String content = i == total - 1 ? "연락처는 010-1234-5678 입니다" : "댓글 " + i;
            Comment comment = saveTopLevelComment(vote, group, commenter, content);
            setCommentCreatedAt(comment.getId(), LocalDateTime.now().minusMinutes(total - i));
            lastTopLevelComment = comment;
        }
        // 대댓글은 최상위 댓글 목록에 포함되지 않아야 한다.
        saveReplyComment(vote, group, creator, lastTopLevelComment, "대댓글");

        Member bot = saveMember("content-seed-bot-107", true);

        List<CandidatePost> result = candidateQueryService.findInteractionCandidates(bot.getId(), Set.of(bot.getId()));

        List<String> recentComments = result.get(0).recentTopComments();
        assertThat(recentComments).hasSize(properties.getCommentContextLimit());
        assertThat(recentComments.get(0)).isEqualTo("연락처는 [masked-phone] 입니다");
        assertThat(recentComments).doesNotContain("대댓글");
    }

    private Member saveMember(String socialId, boolean isBot) {
        return inTransaction(() -> memberRepository.save(Member.builder()
                .socialId(socialId)
                .email(socialId + "@example.com")
                .name(socialId)
                .nickname(socialId)
                .role(Role.USER)
                .socialType(SocialType.KAKAO)
                .isBot(isBot)
                .build()));
    }

    private Vote saveVoteWithOptions(Member member, String title, VoteCategory category, int optionCount) {
        return inTransaction(() -> {
            Member managedMember = memberRepository.findById(member.getId()).orElseThrow();
            Vote vote = Vote.builder()
                    .member(managedMember)
                    .title(title)
                    .content("content")
                    .category(category)
                    .totalVoteCount(0)
                    .pinType(com.valanse.valanse.domain.enums.PinType.NONE)
                    .build();
            VoteLabel[] labels = VoteLabel.values();
            for (int i = 0; i < optionCount; i++) {
                vote.addVoteOption(VoteOption.builder()
                        .content("option-" + labels[i])
                        .label(labels[i])
                        .voteCount(0)
                        .build());
            }
            return voteRepository.saveAndFlush(vote);
        });
    }

    private void saveMemberVoteOption(Member member, Vote vote, VoteOption voteOption) {
        inTransaction(() -> memberVoteOptionRepository.saveAndFlush(MemberVoteOption.builder()
                .member(memberRepository.findById(member.getId()).orElseThrow())
                .vote(voteRepository.findById(vote.getId()).orElseThrow())
                .voteOption(voteOptionRepository.findById(voteOption.getId()).orElseThrow())
                .build()));
    }

    private CommentGroup saveCommentGroup(Vote vote) {
        return inTransaction(() -> {
            Vote managedVote = voteRepository.findById(vote.getId()).orElseThrow();
            return commentGroupRepository.saveAndFlush(CommentGroup.builder()
                    .vote(managedVote)
                    .totalCommentCount(0)
                    .build());
        });
    }

    private Comment saveTopLevelComment(Vote vote, CommentGroup group, Member member, String content) {
        return inTransaction(() -> commentRepository.saveAndFlush(Comment.builder()
                .content(content)
                .member(memberRepository.findById(member.getId()).orElseThrow())
                .commentGroup(commentGroupRepository.findById(group.getId()).orElseThrow())
                .likeCount(0)
                .replyCount(0)
                .build()));
    }

    private Comment saveReplyComment(Vote vote, CommentGroup group, Member member, Comment parent, String content) {
        return inTransaction(() -> commentRepository.saveAndFlush(Comment.builder()
                .content(content)
                .member(memberRepository.findById(member.getId()).orElseThrow())
                .commentGroup(commentGroupRepository.findById(group.getId()).orElseThrow())
                .parent(commentRepository.findById(parent.getId()).orElseThrow())
                .likeCount(0)
                .replyCount(0)
                .build()));
    }

    private void setVoteCreatedAt(Long voteId, LocalDateTime createdAt) {
        jdbcTemplate.update("update vote set created_at = ? where id = ?", createdAt, voteId);
    }

    private void setCommentCreatedAt(Long commentId, LocalDateTime createdAt) {
        jdbcTemplate.update("update comment set created_at = ? where id = ?", createdAt, commentId);
    }

    private void cleanUp() {
        inTransaction(() -> {
            memberVoteOptionRepository.deleteAllInBatch();
            commentRepository.deleteAllInBatch();
            commentGroupRepository.deleteAllInBatch();
            voteOptionRepository.deleteAllInBatch();
            voteRepository.deleteAllInBatch();
            memberProfileRepository.deleteAllInBatch();
            memberRepository.deleteAllInBatch();
            return null;
        });
    }

    private <T> T inTransaction(Supplier<T> supplier) {
        return new TransactionTemplate(transactionManager).execute(status -> supplier.get());
    }
}
