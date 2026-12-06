package com.valanse.valanse.controller;

import com.valanse.valanse.domain.Member;
import com.valanse.valanse.domain.MemberProfile;
import com.valanse.valanse.domain.enums.Gender;
import com.valanse.valanse.domain.Vote;
import com.valanse.valanse.domain.VoteOption;
import com.valanse.valanse.domain.enums.Role;
import com.valanse.valanse.domain.enums.SocialType;
import com.valanse.valanse.domain.enums.VoteCategory;
import com.valanse.valanse.domain.enums.VoteLabel;
import com.valanse.valanse.domain.mapping.AnonymousVoteOption;
import com.valanse.valanse.repository.AnonymousVoteOptionRepository;
import com.valanse.valanse.repository.MemberProfileRepository;
import com.valanse.valanse.repository.MemberRepository;
import com.valanse.valanse.repository.VoteOptionRepository;
import com.valanse.valanse.repository.VoteRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "server.forward-headers-strategy=framework")
@Transactional
class AnonymousVoteControllerTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private VoteRepository voteRepository;
    @Autowired private VoteOptionRepository voteOptionRepository;
    @Autowired private AnonymousVoteOptionRepository anonymousVoteOptionRepository;
    @Autowired private MemberRepository memberRepository;
    @Autowired private MemberProfileRepository memberProfileRepository;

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

    private String detailUrl() {
        return "/votes/" + vote.getId();
    }

    private void anonVote(String anonId) throws Exception {
        mockMvc.perform(post(url()).header("X-Anon-Id", anonId)).andExpect(status().isOk());
    }

    @Test
    @DisplayName("익명으로 투표한 뒤 같은 헤더로 상세 조회하면 hasVoted true, 선택 라벨 A")
    void detail_anonVoted_hasVotedTrue() throws Exception {
        String anonId = UUID.randomUUID().toString();
        anonVote(anonId);

        mockMvc.perform(get(detailUrl()).header("X-Anon-Id", anonId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hasVoted").value(true))
                .andExpect(jsonPath("$.votedOptionLabel").value("A"));
    }

    @Test
    @DisplayName("다른 익명 ID 로 상세 조회하면 hasVoted false")
    void detail_otherAnon_false() throws Exception {
        anonVote(UUID.randomUUID().toString());

        mockMvc.perform(get(detailUrl()).header("X-Anon-Id", UUID.randomUUID().toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hasVoted").value(false))
                .andExpect(jsonPath("$.votedOptionLabel").doesNotExist());
    }

    @Test
    @DisplayName("헤더 없이 상세 조회하면 hasVoted false")
    void detail_noHeader_false() throws Exception {
        anonVote(UUID.randomUUID().toString());

        mockMvc.perform(get(detailUrl()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hasVoted").value(false));
    }

    @Test
    @DisplayName("형식이 잘못된 헤더는 무시하고 200, hasVoted false")
    void detail_badHeader_200_false() throws Exception {
        mockMvc.perform(get(detailUrl()).header("X-Anon-Id", "not-a-uuid"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hasVoted").value(false));
    }

    @Test
    @DisplayName("로그인 회원은 익명 헤더를 무시한다")
    void detail_loggedIn_ignoresAnonHeader() throws Exception {
        String anonId = UUID.randomUUID().toString();
        anonVote(anonId);
        String sid = "detail-" + System.nanoTime();
        Member member = memberRepository.save(Member.builder().socialId(sid).email(sid + "@example.com")
                .name(sid).nickname(sid).role(Role.USER).socialType(SocialType.KAKAO).build());

        mockMvc.perform(get(detailUrl()).header("X-Anon-Id", anonId).with(user(member.getId().toString())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hasVoted").value(false));
    }

    @Test
    @DisplayName("claim 은 토큰 없이 호출하면 인증 오류(403)")
    void claim_api_requiresAuth() throws Exception {
        mockMvc.perform(post("/votes/anonymous/claim").header("X-Anon-Id", UUID.randomUUID().toString()))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("claim 은 X-Anon-Id 가 없으면 400")
    void claim_missingHeader_400() throws Exception {
        mockMvc.perform(post("/votes/anonymous/claim").with(user("1")))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("claim 뒤에는 성별 통계에 그 회원 표가 잡힌다")
    void claim_statsIncludeAfterClaim() throws Exception {
        String anonId = UUID.randomUUID().toString();
        anonVote(anonId);
        String sid = "claim-" + System.nanoTime();
        Member member = memberRepository.save(Member.builder().socialId(sid).email(sid + "@example.com")
                .name(sid).nickname(sid).role(Role.USER).socialType(SocialType.KAKAO).build());
        memberProfileRepository.save(MemberProfile.builder().member(member).nickname(sid).gender(Gender.FEMALE).build());

        mockMvc.perform(get("/votes/" + vote.getId() + "/gender/female"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalCount").value(0));

        mockMvc.perform(post("/votes/anonymous/claim").header("X-Anon-Id", anonId)
                        .with(user(member.getId().toString())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.claimed").value(1))
                .andExpect(jsonPath("$.merged").value(0))
                .andExpect(jsonPath("$.dropped").value(0));

        mockMvc.perform(get("/votes/" + vote.getId() + "/gender/female"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalCount").value(1));
    }

    @Test
    @DisplayName("성별 통계에는 익명 표가 포함되지 않는다")
    void stats_excludeAnonymous() throws Exception {
        String sid = "stats-" + System.nanoTime();
        Member member = memberRepository.save(Member.builder().socialId(sid).email(sid + "@example.com")
                .name(sid).nickname(sid).role(Role.USER).socialType(SocialType.KAKAO).build());
        memberProfileRepository.save(MemberProfile.builder().member(member).nickname(sid).gender(Gender.MALE).build());

        mockMvc.perform(post("/votes/" + vote.getId() + "/vote-options/" + optionA.getId())
                        .with(user(member.getId().toString())))
                .andExpect(status().isOk());
        for (int i = 0; i < 3; i++) {
            anonVote(UUID.randomUUID().toString());
        }

        mockMvc.perform(get(detailUrl()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalVoteCount").value(4));
        mockMvc.perform(get("/votes/" + vote.getId() + "/gender/male"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalCount").value(1));
    }
}
