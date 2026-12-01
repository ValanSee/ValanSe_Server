package com.valanse.valanse.service.ContentSeedService;

/**
 * 최종 저장의 완료 전이가 거부되었음을 알리는 예외입니다.
 * 토큰이 재선점으로 무효가 되었거나 행이 이미 취소·완료된 경우에 발생하며,
 * 저장 트랜잭션 전체를 롤백시켜 늦게 돌아온 작업자의 콘텐츠가 영속되지 않게 합니다.
 * 토큰 원문은 로그에 남기지 않습니다.
 */
public class ContentSeedClaimRejectedException extends RuntimeException {

    public ContentSeedClaimRejectedException(Long executionId) {
        super("실행 행 " + executionId + " 의 완료 전이가 거부되었습니다(토큰 불일치 또는 RUNNING 아님).");
    }
}
