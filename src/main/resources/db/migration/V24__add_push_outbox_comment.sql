-- 댓글·답글 알림 대기 행(push_outbox)에 묶인 댓글 id 를 기록합니다.
-- 발송 직전에 묶인 댓글 중 유효한(삭제되지 않았고 작성자가 차단되지 않은) 댓글이 하나라도 남았는지 확인하는 데 씁니다.
-- comment_id 에는 외래 키를 걸지 않습니다. 댓글이 퍼지로 지워져도 "무효가 된 댓글"이라는 기록은 남아야 하기 때문입니다.
-- 이 표가 생기기 전에 쌓인 push_outbox 행에는 기록이 없을 수 있으며, 서버는 그런 행을 dedupe_key 의 원 댓글 id 로 확인합니다.
CREATE TABLE push_outbox_comment (
    id BIGINT NOT NULL AUTO_INCREMENT,
    outbox_id BIGINT NOT NULL,
    comment_id BIGINT NOT NULL,
    created_at DATETIME(6) DEFAULT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_push_outbox_comment_outbox_comment (outbox_id, comment_id),
    CONSTRAINT fk_push_outbox_comment_outbox FOREIGN KEY (outbox_id) REFERENCES push_outbox (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
