package com.valanse.valanse.controller;

import com.valanse.valanse.domain.Comment;
import com.valanse.valanse.domain.CommentGroup;
import com.valanse.valanse.domain.Member;
import com.valanse.valanse.domain.MemberProfile;
import com.valanse.valanse.domain.Vote;
import com.valanse.valanse.domain.VoteOption;
import com.valanse.valanse.domain.enums.Age;
import com.valanse.valanse.domain.enums.Gender;
import com.valanse.valanse.domain.enums.PinType;
import com.valanse.valanse.domain.enums.VoteCategory;
import com.valanse.valanse.domain.enums.VoteLabel;
import com.valanse.valanse.repository.CommentGroupRepository;
import com.valanse.valanse.repository.CommentRepository;
import com.valanse.valanse.repository.MemberProfileRepository;
import com.valanse.valanse.repository.MemberRepository;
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

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * GET /comments/mine 이 투표 작성자의 탈퇴·퍼지 여부와 무관하게 내 댓글을 모두 반환하고,
 * 탈퇴 직후·퍼지 후 모두 작성자를 "탈퇴한 사용자"로 익명화하는지 검증하는 통합 테스트입니다(이슈 #359).
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class MyCommentsAnonymizationIntegrationTest {

    private static final String WITHDRAWN = "탈퇴한 사용자";

    @Autowired private MockMvc mockMvc;
    @Autowired private EntityManager entityManager;
    @Autowired private MemberRepository memberRepository;
    @Autowired private MemberProfileRepository memberProfileRepository;
    @Autowired private VoteRepository voteRepository;
    @Autowired private VoteOptionRepository voteOptionRepository;
    @Autowired private CommentGroupRepository commentGroupRepository;
    @Autowired private CommentRepository commentRepository;

    private Member me;

    @BeforeEach
    void setUp() {
        commentRepository.deleteAll();
        commentGroupRepository.deleteAll();
        voteOptionRepository.deleteAll();
        voteRepository.deleteAll();
        memberProfileRepository.deleteAll();
        memberRepository.deleteAll();

        me = saveMember("me", "내계정");
    }

    @Test
    @DisplayName("GET /comments/mine - 투표 작성자가 활동 중/탈퇴 직후/퍼지 후여도 내 댓글이 모두 포함되고 작성자 정보가 올바르게 익명화된다")
    void getMyComments_IncludesCommentsRegardlessOfVoteOwnerState() throws Exception {
        Member activeOwner = saveMember("active-owner", "활동작성자");
        Member withdrawnOwner = saveMember("withdrawn-owner", "탈퇴예정작성자");

        Comment onActiveVote = saveCommentOnNewVote(activeOwner, "활동 작성자 투표에 쓴 내 댓글");
        Comment onWithdrawnVote = saveCommentOnNewVote(withdrawnOwner, "탈퇴 작성자 투표에 쓴 내 댓글");
        Comment onPurgedVote = saveCommentOnNewVote(null, "퍼지된 투표에 쓴 내 댓글");

        // MemberServiceImpl.deleteMemberById()와 동일하게 Member/MemberProfile을 soft delete 한다.
        withdrawnOwner.softDelete();
        memberProfileRepository.findByMemberId(withdrawnOwner.getId()).orElseThrow().softDelete();
        flushAndClear();

        mockMvc.perform(get("/comments/mine").with(user(me.getId().toString())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.comments.length()").value(3))
                .andExpect(jsonPath("$.comments[?(@.id == %d)].voteOwnerId", onActiveVote.getId())
                        .value(activeOwner.getId().intValue()))
                .andExpect(jsonPath("$.comments[?(@.id == %d)].voteOwnerNickname", onActiveVote.getId())
                        .value("활동작성자"))
                .andExpect(jsonPath("$.comments[?(@.id == %d)].voteOwnerId", onWithdrawnVote.getId())
                        .value(contains(nullValue())))
                .andExpect(jsonPath("$.comments[?(@.id == %d)].voteOwnerNickname", onWithdrawnVote.getId())
                        .value(WITHDRAWN))
                .andExpect(jsonPath("$.comments[?(@.id == %d)].voteOwnerId", onPurgedVote.getId())
                        .value(contains(nullValue())))
                .andExpect(jsonPath("$.comments[?(@.id == %d)].voteOwnerNickname", onPurgedVote.getId())
                        .value(WITHDRAWN));
    }

    @Test
    @DisplayName("GET /comments/mine - 비회원 글은 voteOwnerNickname 익명(voteOwnerAnonymous true), 탈퇴 회원 글은 탈퇴한 사용자 유지, anonymous_id 비노출")
    void getMyComments_AnonymousVoteOwnerShownAsAnonymous() throws Exception {
        String anonId = "33333333-3333-4333-8333-333333333333";
        Member withdrawnOwner = saveMember("withdrawn-owner2", "탈퇴예정작성자2");
        Comment onAnonVote = saveCommentOnNewVote(null, anonId, "비회원 글에 쓴 내 댓글");
        Comment onWithdrawnVote = saveCommentOnNewVote(withdrawnOwner, null, "탈퇴 작성자 글에 쓴 내 댓글");
        Comment onPurgedVote = saveCommentOnNewVote(null, null, "퍼지된 글에 쓴 내 댓글");
        withdrawnOwner.softDelete();
        memberProfileRepository.findByMemberId(withdrawnOwner.getId()).orElseThrow().softDelete();
        flushAndClear();

        String body = mockMvc.perform(get("/comments/mine").with(user(me.getId().toString())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.comments.length()").value(3))
                .andExpect(jsonPath("$.comments[?(@.id == %d)].voteOwnerNickname", onAnonVote.getId()).value("익명"))
                .andExpect(jsonPath("$.comments[?(@.id == %d)].voteOwnerAnonymous", onAnonVote.getId()).value(true))
                .andExpect(jsonPath("$.comments[?(@.id == %d)].voteOwnerId", onAnonVote.getId()).value(contains(nullValue())))
                .andExpect(jsonPath("$.comments[?(@.id == %d)].voteOwnerNickname", onWithdrawnVote.getId()).value(WITHDRAWN))
                .andExpect(jsonPath("$.comments[?(@.id == %d)].voteOwnerAnonymous", onWithdrawnVote.getId()).value(false))
                .andExpect(jsonPath("$.comments[?(@.id == %d)].voteOwnerNickname", onPurgedVote.getId()).value(WITHDRAWN))
                .andExpect(jsonPath("$.comments[?(@.id == %d)].voteOwnerAnonymous", onPurgedVote.getId()).value(false))
                .andReturn().getResponse().getContentAsString();
        org.assertj.core.api.Assertions.assertThat(body).doesNotContain(anonId);
    }

    private void flushAndClear() {
        entityManager.flush();
        entityManager.clear();
    }

    private Member saveMember(String socialId, String nickname) {
        Member member = memberRepository.save(Member.builder()
                .socialId(socialId).email(socialId + "@example.com").name(socialId)
                .nickname(nickname).isBot(false).build());
        memberProfileRepository.save(MemberProfile.builder()
                .member(member).nickname(nickname).gender(Gender.MALE).age(Age.TWENTY).mbti("ENFP").build());
        return member;
    }

    private Comment saveCommentOnNewVote(Member voteOwner, String content) {
        return saveCommentOnNewVote(voteOwner, null, content);
    }

    private Comment saveCommentOnNewVote(Member voteOwner, String anonymousId, String content) {
        Vote vote = voteRepository.save(Vote.builder()
                .member(voteOwner).anonymousId(anonymousId).title("투표").content("content")
                .category(VoteCategory.FOOD).totalVoteCount(0).pinType(PinType.NONE)
                .build());
        voteOptionRepository.save(VoteOption.builder()
                .vote(vote).content("A").label(VoteLabel.A).voteCount(0).build());
        CommentGroup group = commentGroupRepository.save(CommentGroup.builder().vote(vote).totalCommentCount(0).build());
        return commentRepository.save(Comment.builder()
                .content(content).member(me).commentGroup(group)
                .likeCount(0).replyCount(0).build());
    }
}
