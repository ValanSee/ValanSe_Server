package com.valanse.valanse.repository;

import com.valanse.valanse.domain.Member;
import com.valanse.valanse.domain.Vote;
import com.valanse.valanse.domain.VoteOption;
import com.valanse.valanse.domain.enums.PinType;
import com.valanse.valanse.domain.enums.VoteCategory;
import com.valanse.valanse.domain.enums.VoteLabel;
import com.valanse.valanse.domain.mapping.MemberVoteOption;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * SPEC-MEMBER-387 M3 (검증 전용, 신규 프로덕션 코드 없음) — AC-387-007이 요구하는
 * "한 회원이 한 게임에 두 개 이상의 투표 기록을 가질 수 없다"는 보장이 이미
 * {@code uk_member_vote_option_member_vote} DB 유니크 제약으로 성립하는지 확인하는
 * 캐릭터라이제이션 테스트입니다. 이 제약이 있으므로 votedVoteCount의
 * {@code SELECT COUNT(DISTINCT v)}가 선택 변경과 무관하게 게임당 1건만 세는 것이
 * 애플리케이션 레벨의 추가 방어 로직 없이도 보장됩니다.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class MemberVoteOptionDedupCharacterizationTest {

    @Autowired private EntityManager entityManager;
    @Autowired private MemberRepository memberRepository;
    @Autowired private VoteRepository voteRepository;
    @Autowired private VoteOptionRepository voteOptionRepository;
    @Autowired private MemberVoteOptionRepository memberVoteOptionRepository;

    private Member member;
    private Vote vote;
    private VoteOption optionA;
    private VoteOption optionB;

    @BeforeEach
    void setUp() {
        memberVoteOptionRepository.deleteAll();
        voteOptionRepository.deleteAll();
        voteRepository.deleteAll();
        memberRepository.deleteAll();

        member = memberRepository.save(Member.builder()
                .socialId("dedup-member").email("dedup@example.com").name("dedup").isBot(false).build());
        vote = voteRepository.save(Vote.builder()
                .title("덕업투표").content("content").category(VoteCategory.FOOD)
                .totalVoteCount(0).pinType(PinType.NONE).build());
        optionA = voteOptionRepository.save(VoteOption.builder()
                .vote(vote).content("A").label(VoteLabel.A).voteCount(0).build());
        optionB = voteOptionRepository.save(VoteOption.builder()
                .vote(vote).content("B").label(VoteLabel.B).voteCount(0).build());
    }

    @Test
    @DisplayName("동일 (member_id, vote_id)로 두 번째 행을 직접 insert하면 유니크 제약 위반으로 거부된다")
    void insertingSecondRowForSameMemberAndVote_ViolatesUniqueConstraint() {
        memberVoteOptionRepository.saveAndFlush(MemberVoteOption.builder()
                .member(member).vote(vote).voteOption(optionA).build());

        assertThatThrownBy(() -> {
            memberVoteOptionRepository.saveAndFlush(MemberVoteOption.builder()
                    .member(member).vote(vote).voteOption(optionB).build());
        }).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @DisplayName("선택 변경은 기존 행의 update로만 반영되어 (member_id, vote_id) 당 정확히 1행만 존재한다")
    void changingSelection_UpdatesExistingRow_ExactlyOneRowRemains() {
        MemberVoteOption mvo = memberVoteOptionRepository.saveAndFlush(MemberVoteOption.builder()
                .member(member).vote(vote).voteOption(optionA).build());

        mvo.changeVoteOption(optionB);
        memberVoteOptionRepository.saveAndFlush(mvo);
        entityManager.flush();
        entityManager.clear();

        long count = memberVoteOptionRepository.findAll().stream()
                .filter(row -> row.getMember().getId().equals(member.getId())
                        && row.getVote().getId().equals(vote.getId()))
                .count();
        assertThat(count).isEqualTo(1);

        MemberVoteOption reloaded = memberVoteOptionRepository.findByMemberIdAndVoteId(member.getId(), vote.getId())
                .orElseThrow();
        assertThat(reloaded.getVoteOption().getId()).isEqualTo(optionB.getId());
    }
}
