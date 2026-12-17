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
import com.valanse.valanse.domain.mapping.MemberBlock;
import com.valanse.valanse.domain.mapping.MemberVoteOption;
import com.valanse.valanse.repository.CommentGroupRepository;
import com.valanse.valanse.repository.CommentRepository;
import com.valanse.valanse.repository.MemberBlockRepository;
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

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * SPEC-MEMBER-387 — GET /member/me/summary 의 세 집계 값이 기존 mine/created,
 * mine/voted, comments/mine 목록 조회와 동일한 필터 기준으로 일치하는지,
 * 인증 여부와 읽기 전용 여부를 검증하는 통합 테스트입니다 (이슈 #387).
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class MemberActivitySummaryIntegrationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private EntityManager entityManager;
    @Autowired private MemberRepository memberRepository;
    @Autowired private MemberProfileRepository memberProfileRepository;
    @Autowired private MemberBlockRepository memberBlockRepository;
    @Autowired private VoteRepository voteRepository;
    @Autowired private VoteOptionRepository voteOptionRepository;
    @Autowired private MemberVoteOptionRepository memberVoteOptionRepository;
    @Autowired private CommentGroupRepository commentGroupRepository;
    @Autowired private CommentRepository commentRepository;

    private Member me;

    @BeforeEach
    void setUp() {
        memberVoteOptionRepository.deleteAll();
        commentRepository.deleteAll();
        commentGroupRepository.deleteAll();
        voteOptionRepository.deleteAll();
        voteRepository.deleteAll();
        memberBlockRepository.deleteAll();
        memberProfileRepository.deleteAll();
        memberRepository.deleteAll();

        me = saveMember("me", "내계정");
    }

    @Test
    @DisplayName("AC-387-001: 활동이 전혀 없으면 세 값 모두 0을 반환한다")
    void getSummary_NoActivity_ReturnsAllZero() throws Exception {
        mockMvc.perform(get("/member/me/summary").with(user(me.getId().toString())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.createdVoteCount").value(0))
                .andExpect(jsonPath("$.votedVoteCount").value(0))
                .andExpect(jsonPath("$.commentCount").value(0));
    }

    @Test
    @DisplayName("AC-387-002: 인증되지 않은 요청은 다른 /member/** 와 동일하게 거부된다")
    void getSummary_Unauthenticated_IsRejected() throws Exception {
        mockMvc.perform(get("/member/me/summary"))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("AC-387-003: createdVoteCount는 소프트 삭제된 투표를 제외하고 mine/created?category=ALL과 일치한다")
    void createdVoteCount_ExcludesSoftDeletedVote() throws Exception {
        for (int i = 0; i < 6; i++) {
            saveVote(me, "내 투표 " + i);
        }
        Vote deleted = saveVote(me, "삭제된 내 투표");
        deleted.softDelete();
        voteRepository.save(deleted);
        flushAndClear();

        mockMvc.perform(get("/member/me/summary").with(user(me.getId().toString())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.createdVoteCount").value(6));

        mockMvc.perform(get("/votes/mine/created").param("category", "ALL").with(user(me.getId().toString())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.votes.length()").value(6));
    }

    @Test
    @DisplayName("AC-387-004: votedVoteCount는 소프트 삭제된 투표한 게임을 제외하고 mine/voted?category=ALL과 일치한다")
    void votedVoteCount_ExcludesSoftDeletedVotedVote() throws Exception {
        Member otherAuthor = saveMember("other-387-004", "다른작성자");
        Vote toDelete = null;
        for (int i = 0; i < 5; i++) {
            Vote vote = saveVoteWithOption(otherAuthor, "투표대상" + i);
            voteFor(me, vote);
            if (i == 0) {
                toDelete = vote;
            }
        }
        toDelete.softDelete();
        voteRepository.save(toDelete);
        flushAndClear();

        mockMvc.perform(get("/member/me/summary").with(user(me.getId().toString())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.votedVoteCount").value(4));

        mockMvc.perform(get("/votes/mine/voted").param("category", "ALL").with(user(me.getId().toString())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.votes.length()").value(4));
    }

    @Test
    @DisplayName("AC-387-005: votedVoteCount는 차단한 작성자의 투표를 제외하고 mine/voted?category=ALL과 일치한다")
    void votedVoteCount_ExcludesBlockedAuthorVote() throws Exception {
        Member blockedAuthor = saveMember("blocked-387-005", "차단될작성자");
        Member okAuthor1 = saveMember("ok1-387-005", "정상작성자1");
        Member okAuthor2 = saveMember("ok2-387-005", "정상작성자2");

        voteFor(me, saveVoteWithOption(blockedAuthor, "차단작성자투표"));
        voteFor(me, saveVoteWithOption(okAuthor1, "정상투표1"));
        voteFor(me, saveVoteWithOption(okAuthor2, "정상투표2"));

        memberBlockRepository.save(MemberBlock.builder().blocker(me).blocked(blockedAuthor).build());
        flushAndClear();

        mockMvc.perform(get("/member/me/summary").with(user(me.getId().toString())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.votedVoteCount").value(2));

        mockMvc.perform(get("/votes/mine/voted").param("category", "ALL").with(user(me.getId().toString())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.votes.length()").value(2));
    }

    @Test
    @DisplayName("AC-387-006: votedVoteCount는 작성자가 탈퇴·퍼지되어도 투표 자체가 살아있으면 계속 포함한다")
    void votedVoteCount_StillCountsWithdrawnOrPurgedAuthorVote() throws Exception {
        Member withdrawnAuthor = saveMember("withdrawn-387-006", "탈퇴할작성자");
        Vote withdrawnAuthorVote = saveVoteWithOption(withdrawnAuthor, "탈퇴작성자투표");
        voteFor(me, withdrawnAuthorVote);

        Vote purgedAuthorVote = saveVoteWithOption(null, "퍼지작성자투표");
        voteFor(me, purgedAuthorVote);

        withdrawnAuthor.softDelete();
        memberProfileRepository.findByMemberId(withdrawnAuthor.getId()).orElseThrow().softDelete();
        flushAndClear();

        mockMvc.perform(get("/member/me/summary").with(user(me.getId().toString())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.votedVoteCount").value(2));

        mockMvc.perform(get("/votes/mine/voted").param("category", "ALL").with(user(me.getId().toString())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.votes.length()").value(2));
    }

    @Test
    @DisplayName("AC-387-007: 같은 게임에 선택을 바꿔도(member_id, vote_id) 유니크 제약으로 게임당 1건만 집계된다")
    void votedVoteCount_CountsOneGameOnceRegardlessOfReselection() throws Exception {
        Member otherAuthor = saveMember("other-387-007", "다른작성자");
        Vote vote = saveVoteWithOption(otherAuthor, "재선택투표");
        VoteOption optionA = vote.getVoteOptions().get(0);
        VoteOption optionB = voteOptionRepository.save(VoteOption.builder()
                .vote(vote).content("B").label(VoteLabel.B).voteCount(0).build());

        MemberVoteOption mvo = memberVoteOptionRepository.save(MemberVoteOption.builder()
                .member(me).vote(vote).voteOption(optionA).build());
        // 선택 변경: delete 후 insert 대신 기존 행을 update (VoteServiceImpl.processVote와 동일한 패턴)
        mvo.changeVoteOption(optionB);
        memberVoteOptionRepository.save(mvo);
        flushAndClear();

        mockMvc.perform(get("/member/me/summary").with(user(me.getId().toString())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.votedVoteCount").value(1));
    }

    @Test
    @DisplayName("AC-387-008: commentCount는 대댓글을 포함하고 삭제된 댓글/삭제된 투표의 댓글을 제외해 comments/mine과 일치한다")
    void commentCount_IncludesRepliesAndExcludesDeleted() throws Exception {
        // 내가 쓴 4개의 부모 댓글(이 중 1개는 소프트 삭제) + 2개의 대댓글(이 중 1개는 소프트 삭제된
        // 투표에 달려 제외) = 총 6건 작성, 남는 것은 3개 부모 + 1개 대댓글 = 4건 (AC-387-008 시나리오).
        Vote activeVote = saveVote(null, "댓글용투표");
        Comment parent1 = saveComment(me, activeVote, null, "부모댓글1");
        saveComment(me, activeVote, null, "부모댓글2");
        saveComment(me, activeVote, null, "부모댓글3");
        Comment deletedParent = saveComment(me, activeVote, null, "삭제될부모댓글4");
        saveComment(me, activeVote, parent1, "대댓글1");

        Member otherAuthor = saveMember("other-387-008", "다른작성자387008");
        Vote voteToDelete = saveVote(null, "삭제될투표");
        Comment parentOnDeletedVote = saveComment(otherAuthor, voteToDelete, null, "다른사람부모댓글");
        saveComment(me, voteToDelete, parentOnDeletedVote, "삭제될투표의대댓글");

        deletedParent.markDeleted();
        commentRepository.save(deletedParent);
        voteToDelete.softDelete();
        voteRepository.save(voteToDelete);
        flushAndClear();

        mockMvc.perform(get("/member/me/summary").with(user(me.getId().toString())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.commentCount").value(4));

        mockMvc.perform(get("/comments/mine").with(user(me.getId().toString())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.comments.length()").value(4));
    }

    @Test
    @DisplayName("AC-387-012: GET /member/me/summary를 여러 번 호출해도 Vote/Comment/Member 행 수가 전혀 바뀌지 않는다")
    void getSummary_IsReadOnly_NoRowCountChanges() throws Exception {
        Member otherAuthor = saveMember("other-387-012", "다른작성자");
        Vote myVote = saveVote(me, "내투표-012");
        Vote votedVote = saveVoteWithOption(otherAuthor, "투표한게임-012");
        voteFor(me, votedVote);
        saveComment(me, myVote, null, "내댓글-012");
        flushAndClear();

        long voteCountBefore = voteRepository.count();
        long commentCountBefore = commentRepository.count();
        long memberCountBefore = memberRepository.count();

        for (int i = 0; i < 3; i++) {
            mockMvc.perform(get("/member/me/summary").with(user(me.getId().toString())))
                    .andExpect(status().isOk());
        }
        flushAndClear();

        assertThat(voteRepository.count()).isEqualTo(voteCountBefore);
        assertThat(commentRepository.count()).isEqualTo(commentCountBefore);
        assertThat(memberRepository.count()).isEqualTo(memberCountBefore);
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

    private Vote saveVote(Member author, String title) {
        return voteRepository.save(Vote.builder()
                .member(author).title(title).content("content")
                .category(VoteCategory.FOOD).totalVoteCount(0).pinType(PinType.NONE)
                .build());
    }

    private Vote saveVoteWithOption(Member author, String title) {
        Vote vote = saveVote(author, title);
        VoteOption optionA = voteOptionRepository.save(VoteOption.builder()
                .vote(vote).content("A").label(VoteLabel.A).voteCount(0).build());
        vote.getVoteOptions().add(optionA);
        return vote;
    }

    private void voteFor(Member voter, Vote vote) {
        VoteOption option = vote.getVoteOptions().isEmpty()
                ? voteOptionRepository.save(VoteOption.builder()
                        .vote(vote).content("A").label(VoteLabel.A).voteCount(0).build())
                : vote.getVoteOptions().get(0);
        memberVoteOptionRepository.save(MemberVoteOption.builder()
                .member(voter).vote(vote).voteOption(option).build());
    }

    private Comment saveComment(Member author, Vote vote, Comment parent, String content) {
        CommentGroup group = commentGroupRepository.findAll().stream()
                .filter(g -> g.getVote().getId().equals(vote.getId()))
                .findFirst()
                .orElseGet(() -> commentGroupRepository.save(
                        CommentGroup.builder().vote(vote).totalCommentCount(0).build()));
        return commentRepository.save(Comment.builder()
                .content(content).member(author).commentGroup(group).parent(parent)
                .likeCount(0).replyCount(0).build());
    }
}
