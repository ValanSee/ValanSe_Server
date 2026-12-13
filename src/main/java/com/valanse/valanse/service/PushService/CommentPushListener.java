package com.valanse.valanse.service.PushService;

import com.valanse.valanse.common.push.CommentCreatedEvent;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * 댓글 저장이 커밋된 뒤 알림 대기열을 쌓습니다. 푸시 처리 실패가 댓글 작성에 영향을 주지 않도록 예외는 로그로만 남깁니다.
 * 새 트랜잭션(REQUIRES_NEW)은 PushOutboxWriter 가 엽니다.
 */
@Component
@RequiredArgsConstructor
public class CommentPushListener {

    private static final Logger log = LoggerFactory.getLogger(CommentPushListener.class);

    private final PushOutboxWriter writer;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onCommentCreated(CommentCreatedEvent event) {
        try {
            writer.enqueueComment(event);
        } catch (Exception exception) {
            log.warn("Failed to enqueue comment push. commentId={}, failureType={}",
                    event.commentId(), exception.getClass().getSimpleName(), exception);
        }
    }
}
