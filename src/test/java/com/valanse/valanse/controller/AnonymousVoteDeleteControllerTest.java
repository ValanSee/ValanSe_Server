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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 비회원 글 삭제 DELETE /votes/{voteId}/anonymous 를 검증합니다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class AnonymousVoteDeleteControllerTest {

    private static final String UUID_A = "11111111-1111-4111-8111-111111111111";
    private static final String UUID_B = "22222222-2222-4222-8222-222222222222";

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

    @BeforeEach
    void setUp() {
        commentRepository.deleteAll();
        memberVoteOptionRepository.deleteAll();
        commentGroupRepository.deleteAll();
        voteOptionRepository.deleteAll();
        voteRepository.deleteAll();
        memberProfileRepository.deleteAll();
        memberRepository.deleteAll();
        author = memberRepository.save(Member.builder()
                .socialId("author").email("author@example.com").name("author").nickname("author").isBot(false).build());
    }

    @Test
    @DisplayName("본인 anon id 로 삭제하면 200, 소프트 삭제되어 조회 불가")
    void ownerDeletes_200_softDeleted() throws Exception {
        Vote vote = saveVote(null, UUID_A, PinType.NONE);
        flushAndClear();

        mockMvc.perform(delete("/votes/{id}/anonymous", vote.getId()).header("X-Anon-Id", UUID_A))
                .andExpect(status().isOk());
        flushAndClear();

        assertThat(voteRepository.findById(vote.getId())).isEmpty();
        mockMvc.perform(get("/votes/{id}", vote.getId())).andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("다른 anon id 는 403, 글 유지")
    void otherAnonId_403() throws Exception {
        Vote vote = saveVote(null, UUID_A, PinType.NONE);
        flushAndClear();

        mockMvc.perform(delete("/votes/{id}/anonymous", vote.getId()).header("X-Anon-Id", UUID_B))
                .andExpect(status().isForbidden());
        flushAndClear();

        assertThat(voteRepository.findById(vote.getId())).isPresent();
    }

    @Test
    @DisplayName("X-Anon-Id 없으면 400")
    void missingAnonId_400() throws Exception {
        Vote vote = saveVote(null, UUID_A, PinType.NONE);
        flushAndClear();

        mockMvc.perform(delete("/votes/{id}/anonymous", vote.getId()))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("claim 된 글(회원 채워짐)은 원래 uuid 로도 403")
    void claimedVote_403() throws Exception {
        Vote vote = saveVote(author, UUID_A, PinType.NONE);
        flushAndClear();

        mockMvc.perform(delete("/votes/{id}/anonymous", vote.getId()).header("X-Anon-Id", UUID_A))
                .andExpect(status().isForbidden());
        flushAndClear();

        assertThat(voteRepository.findById(vote.getId())).isPresent();
    }

    @Test
    @DisplayName("회원 글은 403")
    void memberVote_403() throws Exception {
        Vote vote = saveVote(author, null, PinType.NONE);
        flushAndClear();

        mockMvc.perform(delete("/votes/{id}/anonymous", vote.getId()).header("X-Anon-Id", UUID_A))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("없는 글은 404")
    void notFound_404() throws Exception {
        mockMvc.perform(delete("/votes/{id}/anonymous", 999999L).header("X-Anon-Id", UUID_A))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("고정된 비회원 글을 삭제하면 핀이 풀려 다른 글을 바로 고정할 수 있다")
    void pinnedAnonymousVoteIsUnpinnedOnDelete() throws Exception {
        Vote pinned = saveVote(null, UUID_A, PinType.TRENDING);
        flushAndClear();

        mockMvc.perform(delete("/votes/{id}/anonymous", pinned.getId()).header("X-Anon-Id", UUID_A))
                .andExpect(status().isOk());
        flushAndClear();

        saveVote(author, null, PinType.TRENDING);
        entityManager.flush();
    }

    private void flushAndClear() {
        entityManager.flush();
        entityManager.clear();
    }

    private Vote saveVote(Member member, String anonymousId, PinType pinType) {
        Vote vote = voteRepository.save(Vote.builder()
                .member(member).anonymousId(anonymousId).title("title").content("content")
                .category(VoteCategory.FOOD).totalVoteCount(0).pinType(pinType).build());
        vote.getVoteOptions().add(voteOptionRepository.save(VoteOption.builder()
                .vote(vote).content("A").label(VoteLabel.A).voteCount(0).build()));
        vote.getVoteOptions().add(voteOptionRepository.save(VoteOption.builder()
                .vote(vote).content("B").label(VoteLabel.B).voteCount(0).build()));
        return vote;
    }
}
