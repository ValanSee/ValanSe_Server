package com.valanse.valanse.service.MemberActivitySummaryService;

import com.valanse.valanse.common.api.ApiException;
import com.valanse.valanse.common.message.MemberErrorMessage;
import com.valanse.valanse.domain.Member;
import com.valanse.valanse.dto.Member.MemberActivitySummaryResponse;
import com.valanse.valanse.repository.CommentRepository;
import com.valanse.valanse.repository.MemberRepository;
import com.valanse.valanse.repository.VoteRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * SPEC-MEMBER-387 M1/M2 — MemberActivitySummaryServiceImpl의 세 집계 값 계산을 검증하는
 * 단위 테스트입니다 (REQ-002~REQ-006).
 */
@ExtendWith(MockitoExtension.class)
class MemberActivitySummaryServiceImplTest {

    @InjectMocks
    private MemberActivitySummaryServiceImpl memberActivitySummaryService;

    @Mock private MemberRepository memberRepository;
    @Mock private VoteRepository voteRepository;
    @Mock private CommentRepository commentRepository;

    @Test
    @DisplayName("AC-387-001: 활동이 전혀 없는 회원은 세 값이 모두 0으로, null이 아니게 반환된다")
    void getSummary_NoActivity_ReturnsAllZero() {
        Member member = Member.builder().id(1L).build();
        when(memberRepository.findByIdAndDeletedAtIsNull(1L)).thenReturn(Optional.of(member));
        when(voteRepository.countByMember(member)).thenReturn(0L);
        when(voteRepository.countDistinctByMemberVoted(member)).thenReturn(0L);
        when(commentRepository.countMyComments(1L)).thenReturn(0L);

        MemberActivitySummaryResponse response = memberActivitySummaryService.getSummary(1L);

        assertThat(response.createdVoteCount()).isZero();
        assertThat(response.votedVoteCount()).isZero();
        assertThat(response.commentCount()).isZero();
    }

    @Test
    @DisplayName("세 집계 값은 각 리포지토리 count 쿼리의 결과를 그대로 반영한다")
    void getSummary_ReflectsRepositoryCounts() {
        Member member = Member.builder().id(7L).build();
        when(memberRepository.findByIdAndDeletedAtIsNull(7L)).thenReturn(Optional.of(member));
        when(voteRepository.countByMember(member)).thenReturn(6L);
        when(voteRepository.countDistinctByMemberVoted(member)).thenReturn(4L);
        when(commentRepository.countMyComments(7L)).thenReturn(4L);

        MemberActivitySummaryResponse response = memberActivitySummaryService.getSummary(7L);

        assertThat(response.createdVoteCount()).isEqualTo(6);
        assertThat(response.votedVoteCount()).isEqualTo(4);
        assertThat(response.commentCount()).isEqualTo(4);
    }

    @Test
    @DisplayName("존재하지 않거나 탈퇴한 회원이면 MEMBER_NOT_FOUND로 404를 던진다")
    void getSummary_MemberNotFound_ThrowsApiException() {
        when(memberRepository.findByIdAndDeletedAtIsNull(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> memberActivitySummaryService.getSummary(99L))
                .isInstanceOf(ApiException.class)
                .hasMessage(MemberErrorMessage.MEMBER_NOT_FOUND.message());
    }
}
