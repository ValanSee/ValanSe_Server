package com.valanse.valanse.common.push;

/**
 * 댓글·답글이 저장되었음을 푸시 대기열 계층에 알리는 이벤트입니다. parentId 가 null 이면 최상위 댓글입니다.
 */
public record CommentCreatedEvent(Long commentId, Long voteId, Long writerId, Long parentId, String content) {
}
