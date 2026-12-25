package com.valanse.valanse.service.MemberBlockService;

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
import com.valanse.valanse.repository.CommentGroupRepository;
import com.valanse.valanse.repository.CommentRepository;
import com.valanse.valanse.repository.MemberAnonymousBlockRepository;
import com.valanse.valanse.repository.MemberProfileRepository;
import com.valanse.valanse.repository.MemberRepository;
import com.valanse.valanse.repository.MemberVoteOptionRepository;
import com.valanse.valanse.repository.VoteOptionRepository;
import com.valanse.valanse.repository.VoteRepository;
import com.valanse.valanse.service.AnonymousVoteService.AnonymousVoteService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.hamcrest.Matchers.notNullValue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 비회원 작성자 차단(voteId 로 차단, 목록·상세·트렌딩 제외, 차단 목록 kind·blockId)을 검증합니다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class AnonymousAuthorBlockIntegrationTest {

    private static final String UUID_A = "11111111-1111-4111-8111-111111111111";
    private static final String UUID_B = "22222222-2222-4222-8222-222222222222";

    @Autowired private MockMvc mockMvc;
    @Autowired private EntityManager entityManager;
    @Autowired private MemberRepository memberRepository;
    @Autowired private MemberProfileRepository memberProfileRepository;
    @Autowired private MemberVoteOptionRepository memberVoteOptionRepository;
    @Autowired private MemberAnonymousBlockRepository anonymousBlockRepository;
    @Autowired private VoteRepository voteRepository;
    @Autowired private VoteOptionRepository voteOptionRepository;
    @Autowired private CommentGroupRepository commentGroupRepository;
    @Autowired private CommentRepository commentRepository;
    @Autowired private AnonymousVoteService anonymousVoteService;

    private Member blocker;
    private Member other;
    private Member memberAuthor;
    private Vote a1;
    private Vote a2;
    private Vote b1;
    private Vote memberVote;

    @BeforeEach
    void setUp() {
        commentRepository.deleteAll();
        memberVoteOptionRepository.deleteAll();
        commentGroupRepository.deleteAll();
        anonymousBlockRepository.deleteAll();
        voteOptionRepository.deleteAll();
        voteRepository.deleteAll();
        memberProfileRepository.deleteAll();
        memberRepository.deleteAll();

        blocker = saveMember("blocker");
        other = saveMember("other");
        memberAuthor = saveMember("memberauthor");
        a1 = saveVote(null, UUID_A, "A글1");
        a2 = saveVote(null, UUID_A, "A글2");
        b1 = saveVote(null, UUID_B, "B글1");
        memberVote = saveVote(memberAuthor, null, "회원글");
        entityManager.flush();
        entityManager.clear();
    }

    @Test
    @DisplayName("글 하나로 차단하면 그 비회원의 모든 글이 목록에서 사라지고 다른 비회원 글은 남는다")
    void blockAnonymousAuthorHidesAllTheirVotesFromList() throws Exception {
        blockVote(a1).andExpect(status().isOk()).andExpect(jsonPath("$.blocked").value(true));

        mockMvc.perform(get("/votes").with(user(blocker.getId().toString())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.votes[*].id", not(hasItem(a1.getId().intValue()))))
                .andExpect(jsonPath("$.votes[*].id", not(hasItem(a2.getId().intValue()))))
                .andExpect(jsonPath("$.votes[*].id", hasItem(b1.getId().intValue())))
                .andExpect(jsonPath("$.votes[*].id", hasItem(memberVote.getId().intValue())));
        mockMvc.perform(get("/votes").with(user(other.getId().toString())))
                .andExpect(jsonPath("$.votes[*].id", hasItem(a2.getId().intValue())));
    }

    @Test
    @DisplayName("차단한 비회원 글 상세는 차단자에게 404, 비로그인·다른 회원에게는 200")
    void blockedAnonymousVoteDetail404ForBlocker() throws Exception {
        blockVote(a1).andExpect(status().isOk());

        mockMvc.perform(get("/votes/{id}", a1.getId()).with(user(blocker.getId().toString())))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/votes/{id}", a2.getId()).with(user(blocker.getId().toString())))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/votes/{id}", a1.getId()))
                .andExpect(status().isOk());
        mockMvc.perform(get("/votes/{id}", a1.getId()).with(user(other.getId().toString())))
                .andExpect(status().isOk());
        mockMvc.perform(get("/votes/{id}", b1.getId()).with(user(blocker.getId().toString())))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("차단한 비회원 글은 트렌딩에서 제외된다")
    void blockedAnonymousExcludedFromTrending() throws Exception {
        for (Vote v : new Vote[]{a1, b1}) {
            VoteOption option = voteOptionRepository.findAll().stream()
                    .filter(o -> o.getVote().getId().equals(v.getId())).findFirst().orElseThrow();
            memberVoteOptionRepository.saveAndFlush(MemberVoteOption.builder()
                    .member(other).vote(voteRepository.getReferenceById(v.getId())).voteOption(option).build());
        }
        entityManager.flush();
        entityManager.clear();

        mockMvc.perform(get("/votes/trending").param("days", "7").with(user(blocker.getId().toString())))
                .andExpect(jsonPath("$.votes[*].voteId", hasItem(a1.getId().intValue())));
        blockVote(a1).andExpect(status().isOk());
        mockMvc.perform(get("/votes/trending").param("days", "7").with(user(blocker.getId().toString())))
                .andExpect(jsonPath("$.votes[*].voteId", not(hasItem(a1.getId().intValue()))))
                .andExpect(jsonPath("$.votes[*].voteId", hasItem(b1.getId().intValue())));
    }

    @Test
    @DisplayName("차단한 비회원 글은 내가 투표한 글에서도 제외된다")
    void blockedAnonymousExcludedFromMyVoted() throws Exception {
        for (Vote v : new Vote[]{a1, b1}) {
            VoteOption option = voteOptionRepository.findAll().stream()
                    .filter(o -> o.getVote().getId().equals(v.getId())).findFirst().orElseThrow();
            memberVoteOptionRepository.saveAndFlush(MemberVoteOption.builder()
                    .member(blocker).vote(voteRepository.getReferenceById(v.getId())).voteOption(option).build());
        }
        entityManager.flush();
        entityManager.clear();

        mockMvc.perform(get("/votes/mine/voted").param("category", "ALL").with(user(blocker.getId().toString())))
                .andExpect(jsonPath("$.votes[*].voteId", hasItem(a1.getId().intValue())));
        blockVote(a1).andExpect(status().isOk());
        mockMvc.perform(get("/votes/mine/voted").param("category", "ALL").with(user(blocker.getId().toString())))
                .andExpect(jsonPath("$.votes[*].voteId", not(hasItem(a1.getId().intValue()))))
                .andExpect(jsonPath("$.votes[*].voteId", hasItem(b1.getId().intValue())));
    }

    @Test
    @DisplayName("회원 글을 voteId 로 차단하면 400")
    void blockMemberVoteByVoteId_400() throws Exception {
        blockVote(memberVote)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("익명 글이 아니에요. 회원 차단을 이용해 주세요."));
        mockMvc.perform(post("/member/blocks/votes/{id}", Long.MAX_VALUE).with(user(blocker.getId().toString())))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("같은 글을 두 번 차단해도 200 이고 행은 하나")
    void blockIsIdempotent() throws Exception {
        blockVote(a1).andExpect(status().isOk());
        blockVote(a2).andExpect(status().isOk());
        assertThat(anonymousBlockRepository.findAllByBlockerIdOrderByCreatedAtDescIdDesc(blocker.getId())).hasSize(1);
    }

    @Test
    @DisplayName("차단 목록은 모든 항목에 kind·blockId 를 담고, 비회원 항목은 익명 사용자·memberId null, anonymous_id 비노출")
    void blockListShowsAnonymousItem() throws Exception {
        mockMvc.perform(post("/member/blocks/{id}", memberAuthor.getId()).with(user(blocker.getId().toString())))
                .andExpect(status().isOk());
        blockVote(a1).andExpect(status().isOk());

        String body = mockMvc.perform(get("/member/blocks").with(user(blocker.getId().toString())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.blocks.length()").value(2))
                .andExpect(jsonPath("$.blocks[0].kind").value("ANONYMOUS"))
                .andExpect(jsonPath("$.blocks[0].nickname").value("익명 사용자"))
                .andExpect(jsonPath("$.blocks[0].memberId").value(nullValue()))
                .andExpect(jsonPath("$.blocks[0].blockId").value(notNullValue()))
                .andExpect(jsonPath("$.blocks[0].blockedAt").value(notNullValue()))
                .andExpect(jsonPath("$.blocks[1].kind").value("MEMBER"))
                .andExpect(jsonPath("$.blocks[1].memberId").value(memberAuthor.getId()))
                .andExpect(jsonPath("$.blocks[1].blockId").value(notNullValue()))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain(UUID_A);
    }

    @Test
    @DisplayName("비회원 차단 해제 후 목록에 다시 보인다")
    void unblockAnonymous() throws Exception {
        blockVote(a1).andExpect(status().isOk());
        Long blockId = anonymousBlockRepository.findAllByBlockerIdOrderByCreatedAtDescIdDesc(blocker.getId())
                .get(0).getId();

        mockMvc.perform(delete("/member/blocks/anonymous/{id}", blockId).with(user(blocker.getId().toString())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.blocked").value(false));

        mockMvc.perform(get("/votes").with(user(blocker.getId().toString())))
                .andExpect(jsonPath("$.votes[*].id", hasItem(a1.getId().intValue())));
        mockMvc.perform(get("/member/blocks").with(user(blocker.getId().toString())))
                .andExpect(jsonPath("$.blocks.length()").value(0));
    }

    @Test
    @DisplayName("남의 비회원 차단 행은 해제할 수 없다(404)")
    void cannotUnblockOthersBlock_404() throws Exception {
        blockVote(a1).andExpect(status().isOk());
        Long blockId = anonymousBlockRepository.findAllByBlockerIdOrderByCreatedAtDescIdDesc(blocker.getId())
                .get(0).getId();

        mockMvc.perform(delete("/member/blocks/anonymous/{id}", blockId).with(user(other.getId().toString())))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("차단 내역을 찾을 수 없어요."));
        assertThat(anonymousBlockRepository.existsById(blockId)).isTrue();
    }

    @Test
    @DisplayName("인증 없이는 차단·해제 불가")
    void requiresAuthentication() throws Exception {
        mockMvc.perform(post("/member/blocks/votes/{id}", a1.getId())).andExpect(status().is4xxClientError());
        mockMvc.perform(delete("/member/blocks/anonymous/{id}", 1L)).andExpect(status().is4xxClientError());
    }

    @Test
    @DisplayName("차단 후 그 비회원이 claim 해도 그 글은 차단자 목록에서 계속 제외된다")
    void blockSurvivesClaim() throws Exception {
        blockVote(a1).andExpect(status().isOk());
        anonymousVoteService.claim(other.getId(), UUID_A);
        entityManager.flush();
        entityManager.clear();

        mockMvc.perform(get("/votes").with(user(blocker.getId().toString())))
                .andExpect(jsonPath("$.votes[*].id", not(hasItem(a1.getId().intValue()))))
                .andExpect(jsonPath("$.votes[*].id", not(hasItem(a2.getId().intValue()))))
                .andExpect(jsonPath("$.votes[*].id", hasItem(b1.getId().intValue())));
    }

    private org.springframework.test.web.servlet.ResultActions blockVote(Vote vote) throws Exception {
        return mockMvc.perform(post("/member/blocks/votes/{id}", vote.getId()).with(user(blocker.getId().toString())));
    }

    private Member saveMember(String name) {
        Member member = memberRepository.save(Member.builder()
                .socialId(name).email(name + "@example.com").name(name).nickname(name).isBot(false).build());
        memberProfileRepository.save(MemberProfile.builder()
                .member(member).nickname(name).gender(Gender.MALE).age(Age.TWENTY).mbti("ENFP").build());
        return member;
    }

    private Vote saveVote(Member member, String anonymousId, String title) {
        Vote vote = voteRepository.save(Vote.builder()
                .member(member).anonymousId(anonymousId).title(title).content("content")
                .category(VoteCategory.FOOD).totalVoteCount(0).pinType(PinType.NONE).build());
        vote.getVoteOptions().add(voteOptionRepository.save(VoteOption.builder()
                .vote(vote).content("A").label(VoteLabel.A).voteCount(0).build()));
        vote.getVoteOptions().add(voteOptionRepository.save(VoteOption.builder()
                .vote(vote).content("B").label(VoteLabel.B).voteCount(0).build()));
        return vote;
    }
}
