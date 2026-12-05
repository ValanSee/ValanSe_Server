package com.valanse.valanse.service.AnonymousVoteService;

import com.valanse.valanse.dto.Vote.AnonymousClaimResult;
import com.valanse.valanse.dto.Vote.VoteCancleResponseDto;

/**
 * 비회원(익명) 투표의 선택, 취소, 재선택을 처리하는 서비스 인터페이스 코드입니다.
 */
public interface AnonymousVoteService {

    /**
     * 익명 식별자 기준으로 투표를 처리합니다. 응답의 daily 는 항상 null 입니다.
     */
    VoteCancleResponseDto processAnonymousVote(String anonId, String ipHash, Long voteId, Long voteOptionId);

    /**
     * 로그인한 회원에게 이 브라우저(anonId)의 익명 투표를 이전합니다. 포인트·오늘의 밸런스 참여는 소급하지 않습니다.
     */
    AnonymousClaimResult claim(Long memberId, String anonId);
}
