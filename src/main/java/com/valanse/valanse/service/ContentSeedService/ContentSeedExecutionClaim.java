package com.valanse.valanse.service.ContentSeedService;

/**
 * 디스패처가 실행 행 1건을 선점했을 때 발급되는 선점 증서입니다.
 * 최종 저장은 이 증서의 토큰이 행에 기록된 토큰과 일치하고 상태가 RUNNING 일 때만 완료 전이에 성공합니다.
 *
 * @param executionId 선점한 실행 행 id
 * @param claimToken  이번 선점에서 발급된 fencing token
 * @param botMemberId 이 실행 건을 담당하는 봇 회원 id
 */
public record ContentSeedExecutionClaim(Long executionId, String claimToken, Long botMemberId) {
}
