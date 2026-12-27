package com.valanse.valanse.service.VoteService;

import com.valanse.valanse.common.api.ApiException;
import com.valanse.valanse.domain.Member;
import com.valanse.valanse.domain.MemberProfile;
import com.valanse.valanse.domain.Vote;
import com.valanse.valanse.domain.VoteOption;
import com.valanse.valanse.domain.enums.Age;
import com.valanse.valanse.domain.enums.Gender;
import com.valanse.valanse.domain.enums.PinType;
import com.valanse.valanse.domain.enums.VoteCategory;
import com.valanse.valanse.domain.enums.VoteLabel;
import com.valanse.valanse.domain.mapping.MemberVoteOption;
import com.valanse.valanse.dto.Vote.TrendingVoteItemResponse;
import com.valanse.valanse.dto.Vote.VoteListResponse;
import com.valanse.valanse.repository.CommentGroupRepository;
import com.valanse.valanse.repository.CommentRepository;
import com.valanse.valanse.repository.MemberProfileRepository;
import com.valanse.valanse.repository.MemberRepository;
import com.valanse.valanse.repository.MemberVoteOptionRepository;
import com.valanse.valanse.repository.VoteOptionRepository;
import com.valanse.valanse.repository.VoteRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 숨긴 글(hidden_at)이 공개 조회(목록·상세·트렌딩·내 글·오늘의 밸런스 후보)에서 빠지는지 검증합니다.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class HiddenVoteVisibilityIntegrationTest {

    @Autowired private VoteService voteService;
    @Autowired private EntityManager entityManager;
    @Autowired private MemberRepository memberRepository;
    @Autowired private MemberProfileRepository memberProfileRepository;
    @Autowired private MemberVoteOptionRepository memberVoteOptionRepository;
    @Autowired private VoteRepository voteRepository;
    @Autowired private VoteOptionRepository voteOptionRepository;
    @Autowired private CommentGroupRepository commentGroupRepository;
    @Autowired private CommentRepository commentRepository;

    private Member author;
    private Member voter;
    private Vote visible;
    private Vote hidden;

    @BeforeEach
    void setUp() {
        commentRepository.deleteAll();
        memberVoteOptionRepository.deleteAll();
        commentGroupRepository.deleteAll();
        voteOptionRepository.deleteAll();
        voteRepository.deleteAll();
        memberProfileRepository.deleteAll();
        memberRepository.deleteAll();
        author = saveMember("author");
        voter = saveMember("voter");
        visible = saveVote(author, "보이는 글");
        hidden = saveVote(author, "숨긴 글");
        hidden.hide(LocalDateTime.now());
        voteRepository.saveAndFlush(hidden);
        entityManager.clear();
    }

    @Test
    @DisplayName("목록 - 숨긴 글은 빠지고 일반 글은 남는다")
    void hiddenVoteExcludedFromList() {
        assertThat(listIds()).contains(visible.getId()).doesNotContain(hidden.getId());
    }

    @Test
    @DisplayName("상세 - 숨긴 글은 404")
    void hiddenVoteDetail404() {
        assertThatThrownBy(() -> voteService.getVoteDetailById(hidden.getId(), null))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.NOT_FOUND));
        assertThat(voteService.getVoteDetailById(visible.getId(), null).getVoteId()).isEqualTo(visible.getId());
    }

    @Test
    @DisplayName("트렌딩(기간) - 반응이 많아도 숨긴 글은 빠진다")
    void hiddenVoteExcludedFromTrending() {
        react(hidden, 3);
        react(visible, 1);

        assertThat(trendingIds(7)).contains(visible.getId()).doesNotContain(hidden.getId());
    }

    @Test
    @DisplayName("트렌딩(전체 기간 fallback) - 숨긴 글만 반응이 있어도 빠진다")
    void hiddenVoteExcludedFromAllTimeFallback() {
        react(hidden, 3);
        entityManager.createNativeQuery("update member_vote_option set created_at = '2020-01-01 00:00:00'").executeUpdate();
        entityManager.clear();

        var response = voteService.getTrendingVotes(7);

        assertThat(response.isFallbackApplied()).isTrue();
        assertThat(response.getVotes().stream().map(TrendingVoteItemResponse::getVoteId))
                .doesNotContain(hidden.getId());
    }

    @Test
    @DisplayName("트렌딩 - 숨긴 글을 고정해도 노출되지 않는다")
    void hiddenPinnedVoteNotShown() {
        Vote pinned = voteRepository.findById(hidden.getId()).orElseThrow();
        pinned.pin(PinType.TRENDING);
        voteRepository.saveAndFlush(pinned);
        react(visible, 1);

        List<TrendingVoteItemResponse> votes = voteService.getTrendingVotes(7).getVotes();

        assertThat(votes).isNotEmpty();
        assertThat(votes.get(0).getVoteId()).isEqualTo(visible.getId());
        assertThat(votes.stream().map(TrendingVoteItemResponse::getVoteId)).doesNotContain(hidden.getId());
    }

    @Test
    @DisplayName("내 글·내가 투표한 글 - 숨긴 글은 빠진다")
    void hiddenVoteExcludedFromMyLists() {
        react(hidden, 1);
        react(visible, 1);

        List<Long> created = voteService.getMyCreatedVotes(author.getId(), "latest", VoteCategory.ALL, PageRequest.of(0, 20))
                .getVotes().stream().map(v -> v.getVoteId()).toList();
        List<Long> createdByCategory = voteService.getMyCreatedVotes(author.getId(), "latest", VoteCategory.FOOD, PageRequest.of(0, 20))
                .getVotes().stream().map(v -> v.getVoteId()).toList();
        List<Long> voted = voteService.getMyVotedVotes(voter.getId(), "latest", VoteCategory.ALL, PageRequest.of(0, 20))
                .getVotes().stream().map(v -> v.getVoteId()).toList();
        List<Long> votedByCategory = voteService.getMyVotedVotes(voter.getId(), "oldest", VoteCategory.FOOD, PageRequest.of(0, 20))
                .getVotes().stream().map(v -> v.getVoteId()).toList();

        for (List<Long> ids : List.of(created, createdByCategory, voted, votedByCategory)) {
            assertThat(ids).contains(visible.getId()).doesNotContain(hidden.getId());
        }
    }

    @Test
    @DisplayName("오늘의 밸런스 후보 - 숨긴 글·비회원 글은 빠지고 일반 글은 남는다")
    void hiddenAndAnonymousVotesAreNotDailyCandidates() {
        Vote anonymous = voteRepository.save(Vote.builder()
                .anonymousId("11111111-1111-4111-8111-111111111111").title("비회원 글").content("c")
                .category(VoteCategory.FOOD).totalVoteCount(0).pinType(PinType.NONE).build());
        addOptions(anonymous);
        entityManager.flush();
        entityManager.clear();

        LocalDateTime since = LocalDateTime.now().minusDays(1);
        List<Long> recent = voteRepository.findDailyCandidatesRecent(since, PageRequest.of(0, 50))
                .stream().map(Vote::getId).toList();
        List<Long> byReactivity = voteRepository.findDailyCandidatesByReactivity(PageRequest.of(0, 50))
                .stream().map(Vote::getId).toList();

        for (List<Long> ids : List.of(recent, byReactivity)) {
            assertThat(ids).contains(visible.getId()).doesNotContain(hidden.getId(), anonymous.getId());
        }
    }

    @Test
    @DisplayName("숨김 해제 후 목록에 다시 나온다")
    void unhiddenVoteVisibleAgain() {
        Vote reloaded = voteRepository.findById(hidden.getId()).orElseThrow();
        reloaded.unhide();
        voteRepository.saveAndFlush(reloaded);
        entityManager.clear();

        assertThat(listIds()).contains(hidden.getId());
    }

    private List<Long> listIds() {
        VoteListResponse response = voteService.getVotesByCategoryAndSort(null, "ALL", "latest", null, 50, null);
        return response.getVotes().stream().map(VoteListResponse.VoteDto::getId).toList();
    }

    private List<Long> trendingIds(int days) {
        return voteService.getTrendingVotes(days).getVotes().stream().map(TrendingVoteItemResponse::getVoteId).toList();
    }

    /** 투표 반응을 count 건 만든다(첫 건은 voter, 나머지는 새 회원(회원·글당 1건 제약)). */
    private void react(Vote vote, int count) {
        entityManager.flush();
        Vote managed = voteRepository.findById(vote.getId()).orElseThrow();
        VoteOption option = managed.getVoteOptions().iterator().next();
        for (int i = 0; i < count; i++) {
            Member reactor = i == 0 ? voter : saveMember("voter" + managed.getId() + "_" + i);
            memberVoteOptionRepository.save(MemberVoteOption.builder()
                    .member(reactor).vote(managed).voteOption(option).build());
        }
        entityManager.flush();
        entityManager.clear();
    }

    private Member saveMember(String name) {
        Member member = memberRepository.save(Member.builder()
                .socialId(name).email(name + "@example.com").name(name).nickname(name).isBot(false).build());
        memberProfileRepository.save(MemberProfile.builder()
                .member(member).nickname(name).gender(Gender.MALE).age(Age.TWENTY).mbti("ENFP").build());
        return member;
    }

    private Vote saveVote(Member owner, String title) {
        Vote vote = voteRepository.save(Vote.builder()
                .member(owner).title(title).content("content")
                .category(VoteCategory.FOOD).totalVoteCount(0).pinType(PinType.NONE).build());
        addOptions(vote);
        return vote;
    }

    private void addOptions(Vote vote) {
        vote.getVoteOptions().add(voteOptionRepository.save(VoteOption.builder()
                .vote(vote).content("A").label(VoteLabel.A).voteCount(0).build()));
        vote.getVoteOptions().add(voteOptionRepository.save(VoteOption.builder()
                .vote(vote).content("B").label(VoteLabel.B).voteCount(0).build()));
    }
}
