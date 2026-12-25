package com.valanse.valanse.controller;

import com.valanse.valanse.domain.Member;
import com.valanse.valanse.domain.Vote;
import com.valanse.valanse.domain.VoteOption;
import com.valanse.valanse.domain.enums.PinType;
import com.valanse.valanse.domain.enums.VoteCategory;
import com.valanse.valanse.domain.enums.VoteLabel;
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
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 비회원 글의 작성자 "익명" 표시, anonymous 플래그, isMine 규칙, anonymous_id 비노출을 검증합니다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class AnonymousVoteDisplayIntegrationTest {

    private static final String UUID_A = "11111111-1111-4111-8111-111111111111";

    @Autowired private MockMvc mockMvc;
    @Autowired private EntityManager entityManager;
    @Autowired private MemberRepository memberRepository;
    @Autowired private MemberProfileRepository memberProfileRepository;
    @Autowired private MemberVoteOptionRepository memberVoteOptionRepository;
    @Autowired private VoteRepository voteRepository;
    @Autowired private VoteOptionRepository voteOptionRepository;
    @Autowired private CommentGroupRepository commentGroupRepository;
    @Autowired private CommentRepository commentRepository;

    private Member author;
    private Member other;
    private Vote anonVote;
    private Vote memberVote;
    private Vote purgedVote;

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
        other = saveMember("other");
        anonVote = saveVote(null, UUID_A, "비회원 글");
        memberVote = saveVote(author, null, "회원 글");
        purgedVote = saveVote(null, null, "퍼지된 글");
        entityManager.flush();
        entityManager.clear();
    }

    @Test
    @DisplayName("상세 - 비회원 글은 익명 표시, anonymous true, isMine false, anonymous_id 비노출")
    void detailOfAnonymousVote_showsAnonymousNickname() throws Exception {
        String body = mockMvc.perform(get("/votes/{id}", anonVote.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.creatorNickname").value("익명"))
                .andExpect(jsonPath("$.authorId").value(nullValue()))
                .andExpect(jsonPath("$.creatorTitle").value(nullValue()))
                .andExpect(jsonPath("$.isBot").value(false))
                .andExpect(jsonPath("$.anonymous").value(true))
                .andExpect(jsonPath("$.isMine").value(false))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain(UUID_A);
    }

    @Test
    @DisplayName("상세 - X-Anon-Id 가 글의 anonymous_id 와 같으면 isMine true")
    void detailIsMineByAnonHeader() throws Exception {
        mockMvc.perform(get("/votes/{id}", anonVote.getId()).header("X-Anon-Id", UUID_A))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.isMine").value(true));
    }

    @Test
    @DisplayName("상세 - 다른 비회원 id 는 isMine false")
    void detailOtherAnonIsNotMine() throws Exception {
        mockMvc.perform(get("/votes/{id}", anonVote.getId())
                        .header("X-Anon-Id", "22222222-2222-4222-8222-222222222222"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.isMine").value(false));
    }

    @Test
    @DisplayName("상세 - 형식이 틀린 X-Anon-Id 는 무시(200, isMine false)")
    void detailMalformedAnonIdIsNotMine() throws Exception {
        mockMvc.perform(get("/votes/{id}", anonVote.getId()).header("X-Anon-Id", "nope"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.isMine").value(false));
    }

    @Test
    @DisplayName("상세 - 로그인 상태면 X-Anon-Id 를 무시한다")
    void detailIsMineIgnoresAnonHeaderWhenLoggedIn() throws Exception {
        mockMvc.perform(get("/votes/{id}", anonVote.getId())
                        .with(user(other.getId().toString()))
                        .header("X-Anon-Id", UUID_A))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.isMine").value(false));
    }

    @Test
    @DisplayName("상세 - 회원 글 작성자 본인은 isMine true, anonymous false")
    void detailIsMineForMemberAuthor() throws Exception {
        mockMvc.perform(get("/votes/{id}", memberVote.getId()).with(user(author.getId().toString())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.isMine").value(true))
                .andExpect(jsonPath("$.anonymous").value(false))
                .andExpect(jsonPath("$.creatorNickname").value("author"));
        mockMvc.perform(get("/votes/{id}", memberVote.getId()).with(user(other.getId().toString())))
                .andExpect(jsonPath("$.isMine").value(false));
        mockMvc.perform(get("/votes/{id}", memberVote.getId()).header("X-Anon-Id", UUID_A))
                .andExpect(jsonPath("$.isMine").value(false));
    }

    @Test
    @DisplayName("상세 - 퍼지된 작성자는 탈퇴한 사용자, anonymous false")
    void purgedAuthorStaysWithdrawnNotAnonymous() throws Exception {
        mockMvc.perform(get("/votes/{id}", purgedVote.getId()).header("X-Anon-Id", UUID_A))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.creatorNickname").value("탈퇴한 사용자"))
                .andExpect(jsonPath("$.anonymous").value(false))
                .andExpect(jsonPath("$.isMine").value(false));
    }

    @Test
    @DisplayName("목록 - 비회원 글 항목은 닉네임 익명, anonymous true, authorId null, anonymous_id 비노출")
    void listShowsAnonymousFlagAndNickname() throws Exception {
        String body = mockMvc.perform(get("/votes").param("size", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.votes.length()").value(3))
                .andExpect(jsonPath("$.votes[?(@.id == %d)].nickname", anonVote.getId()).value("익명"))
                .andExpect(jsonPath("$.votes[?(@.id == %d)].anonymous", anonVote.getId()).value(true))
                .andExpect(jsonPath("$.votes[?(@.id == %d)].authorId", anonVote.getId()).value(contains(nullValue())))
                .andExpect(jsonPath("$.votes[?(@.id == %d)].member_id", anonVote.getId()).value(contains(nullValue())))
                .andExpect(jsonPath("$.votes[?(@.id == %d)].isBot", anonVote.getId()).value(false))
                .andExpect(jsonPath("$.votes[?(@.id == %d)].canDelete", anonVote.getId()).value(false))
                .andExpect(jsonPath("$.votes[?(@.id == %d)].anonymous", memberVote.getId()).value(false))
                .andExpect(jsonPath("$.votes[?(@.id == %d)].nickname", purgedVote.getId()).value("탈퇴한 사용자"))
                .andExpect(jsonPath("$.votes[?(@.id == %d)].anonymous", purgedVote.getId()).value(false))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain(UUID_A);
    }

    @Test
    @DisplayName("트렌딩 - 비회원 글은 createdBy 익명, anonymous true, authorId null")
    void trendingShowsAnonymousNickname() throws Exception {
        String body = mockMvc.perform(get("/votes/trending").param("days", "7"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.votes[?(@.voteId == %d)].createdBy", anonVote.getId()).value("익명"))
                .andExpect(jsonPath("$.votes[?(@.voteId == %d)].anonymous", anonVote.getId()).value(true))
                .andExpect(jsonPath("$.votes[?(@.voteId == %d)].authorId", anonVote.getId()).value(contains(nullValue())))
                .andExpect(jsonPath("$.votes[?(@.voteId == %d)].isBot", anonVote.getId()).value(false))
                .andExpect(jsonPath("$.votes[?(@.voteId == %d)].anonymous", memberVote.getId()).value(false))
                .andExpect(jsonPath("$.votes[?(@.voteId == %d)].createdBy", purgedVote.getId()).value("탈퇴한 사용자"))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain(UUID_A);
    }

    private Member saveMember(String name) {
        Member member = memberRepository.save(Member.builder()
                .socialId(name).email(name + "@example.com").name(name).nickname(name).isBot(false).build());
        memberProfileRepository.save(com.valanse.valanse.domain.MemberProfile.builder()
                .member(member).nickname(name)
                .gender(com.valanse.valanse.domain.enums.Gender.MALE)
                .age(com.valanse.valanse.domain.enums.Age.TWENTY).mbti("ENFP").build());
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
