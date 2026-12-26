package com.valanse.valanse.service.MemberActivitySummaryService;

import com.valanse.valanse.common.api.ApiException;
import com.valanse.valanse.common.message.MemberErrorMessage;
import com.valanse.valanse.domain.Member;
import com.valanse.valanse.dto.Member.MemberActivitySummaryResponse;
import com.valanse.valanse.repository.CommentRepository;
import com.valanse.valanse.repository.MemberRepository;
import com.valanse.valanse.repository.VoteRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
/**
 * 마이 화면 활동 개수(내가 만든 게임 / 투표한 게임 / 작성한 댓글) 집계를 처리하는 서비스 코드입니다.
 * 세 집계 모두 기존 mine/created, mine/voted, comments/mine 목록 조회가 사용하는 것과
 * 동일한 필터 조건을 재사용한 COUNT 쿼리이며, 읽기 전용 트랜잭션으로만 동작한다 (REQ-008, REQ-009).
 */
public class MemberActivitySummaryServiceImpl implements MemberActivitySummaryService {

    private final MemberRepository memberRepository;
    private final VoteRepository voteRepository;
    private final CommentRepository commentRepository;

    /**
     * 로그인 회원의 활동 개수 세 가지(createdVoteCount, votedVoteCount, commentCount)를 집계하는 메서드입니다.
     */
    @Override
    public MemberActivitySummaryResponse getSummary(Long memberId) {
        Member member = memberRepository.findByIdAndDeletedAtIsNull(memberId)
                .orElseThrow(() -> new ApiException(MemberErrorMessage.MEMBER_NOT_FOUND.message(), HttpStatus.NOT_FOUND));

        int createdVoteCount = (int) voteRepository.countByMember(member);
        int votedVoteCount = (int) voteRepository.countDistinctByMemberVoted(member);
        int commentCount = (int) commentRepository.countMyComments(memberId);

        return new MemberActivitySummaryResponse(createdVoteCount, votedVoteCount, commentCount);
    }
}
