package com.valanse.valanse.dto.Vote;

/**
 * 익명 투표를 회원 표로 이전한 결과입니다. claimed 는 회원 표로 옮긴 수, merged 는 회원 표가 이미 있어 익명 표를 지운 수,
 * dropped 는 투표가 삭제되어 익명 행만 지운 수,
 * votesClaimed 는 회원 글로 옮긴 비회원 글 수입니다.
 */
public record AnonymousClaimResult(int claimed, int merged, int dropped, int votesClaimed) {
}
