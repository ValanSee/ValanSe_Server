package com.valanse.valanse.controller;

import com.valanse.valanse.domain.Vote;
import com.valanse.valanse.domain.VoteOption;
import com.valanse.valanse.domain.enums.VoteCategory;
import com.valanse.valanse.domain.enums.VoteLabel;
import com.valanse.valanse.domain.mapping.AnonymousVoteOption;
import com.valanse.valanse.repository.AnonymousVoteOptionRepository;
import com.valanse.valanse.repository.VoteOptionRepository;
import com.valanse.valanse.repository.VoteRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class AnonymousVoteControllerTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private VoteRepository voteRepository;
    @Autowired private VoteOptionRepository voteOptionRepository;
    @Autowired private AnonymousVoteOptionRepository anonymousVoteOptionRepository;

    private Vote vote;
    private VoteOption optionA;

    @BeforeEach
    void setUp() {
        vote = voteRepository.saveAndFlush(Vote.builder()
                .category(VoteCategory.ETC).title("익명투표").content("본문").totalVoteCount(0).build());
        optionA = voteOptionRepository.saveAndFlush(VoteOption.builder()
                .vote(vote).content("A").label(VoteLabel.A).voteCount(0).build());
    }

    private String url() {
        return "/votes/" + vote.getId() + "/vote-options/" + optionA.getId() + "/anonymous";
    }

    @Test
    @DisplayName("토큰 없이 헤더 UUID 만으로 투표하면 200")
    void anonymousVote_withoutLogin_200() throws Exception {
        mockMvc.perform(post(url()).header("X-Anon-Id", UUID.randomUUID().toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.voted").value(true))
                .andExpect(jsonPath("$.totalVoteCount").value(1));
    }

    @Test
    @DisplayName("X-Anon-Id 헤더가 없으면 400")
    void missingHeader_400() throws Exception {
        mockMvc.perform(post(url())).andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("X-Anon-Id 가 UUID 형식이 아니면 400")
    void invalidUuid_400() throws Exception {
        mockMvc.perform(post(url()).header("X-Anon-Id", "not-a-uuid"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("회원 투표 엔드포인트는 여전히 인증이 필요하다(403)")
    void memberEndpoint_stillRequiresAuth() throws Exception {
        mockMvc.perform(post("/votes/" + vote.getId() + "/vote-options/" + optionA.getId()))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("X-Forwarded-For 마지막 값으로 IP 가 묶여 6번째에 429")
    void xForwardedFor_lastIpUsed() throws Exception {
        for (int i = 0; i < 5; i++) {
            mockMvc.perform(post(url())
                            .header("X-Anon-Id", UUID.randomUUID().toString())
                            .header("X-Forwarded-For", "9.9.9." + i + ", 1.1.1.1"))
                    .andExpect(status().isOk());
        }
        mockMvc.perform(post(url())
                        .header("X-Anon-Id", UUID.randomUUID().toString())
                        .header("X-Forwarded-For", "9.9.9.99, 1.1.1.1"))
                .andExpect(status().isTooManyRequests());
    }

    @Test
    @DisplayName("첫 값이 같아도 마지막 값이 다르면 제한되지 않는다")
    void xForwardedFor_differentLast_notLimited() throws Exception {
        for (int i = 0; i < 6; i++) {
            mockMvc.perform(post(url())
                            .header("X-Anon-Id", UUID.randomUUID().toString())
                            .header("X-Forwarded-For", "9.9.9.9, 1.1.1." + i))
                    .andExpect(status().isOk());
        }
    }

    @Test
    @DisplayName("저장되는 ipHash 는 64자 해시이며 원본 IP 를 포함하지 않는다")
    void ipHash_notRawIp() throws Exception {
        mockMvc.perform(post(url())
                        .header("X-Anon-Id", UUID.randomUUID().toString())
                        .header("X-Forwarded-For", "2.2.2.2, 1.1.1.1"))
                .andExpect(status().isOk());

        List<AnonymousVoteOption> rows = anonymousVoteOptionRepository.findAll();
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).getIpHash()).hasSize(64).matches("[0-9a-f]{64}").doesNotContain("1.1.1.1");
    }
}
