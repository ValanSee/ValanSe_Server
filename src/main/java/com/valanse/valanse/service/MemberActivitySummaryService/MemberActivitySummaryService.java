package com.valanse.valanse.service.MemberActivitySummaryService;

import com.valanse.valanse.dto.Member.MemberActivitySummaryResponse;

/**
 * 마이 화면 상단에 노출할 내 게임 / 투표한 게임 / 작성한 댓글 개수를
 * 단일 요청으로 집계하는 서비스 계약을 정의하는 인터페이스 코드입니다.
 */
public interface MemberActivitySummaryService {

    // 로그인 회원의 활동 개수 세 가지를 읽기 전용으로 집계해 반환한다.
    MemberActivitySummaryResponse getSummary(Long memberId);
}
