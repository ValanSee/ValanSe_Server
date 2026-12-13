-- 푸시 알림: 기기 토큰, 회원 알림 설정, 발송 대기열.
-- push_device: FCM 토큰. 회원이 삭제돼도 기기는 남도록 member_id 는 SET NULL(비회원 기기로 전환).
-- member_push_setting: 회원별 알림 설정. 회원 삭제 시 함께 삭제.
-- push_outbox: 보낼 알림 대기열. dedupe_key 는 NULL 없는 유니크 키라 중복 적재를 막는다.
--   회원/기기가 삭제되면 대기 행은 의미가 없어 CASCADE 로 함께 삭제.
CREATE TABLE push_device (
    id BIGINT NOT NULL AUTO_INCREMENT,
    token VARCHAR(255) NOT NULL,
    platform VARCHAR(10) NOT NULL,
    member_id BIGINT DEFAULT NULL,
    daily_enabled BOOLEAN NOT NULL DEFAULT FALSE,
    daily_consented_at DATETIME(6) DEFAULT NULL,
    daily_withdrawn_at DATETIME(6) DEFAULT NULL,
    app_version INT DEFAULT NULL,
    last_seen_at DATETIME(6) DEFAULT NULL,
    created_at DATETIME(6) DEFAULT NULL,
    updated_at DATETIME(6) DEFAULT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_push_device_token (token),
    KEY idx_push_device_member (member_id),
    CONSTRAINT fk_push_device_member FOREIGN KEY (member_id) REFERENCES member (id) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE member_push_setting (
    member_id BIGINT NOT NULL,
    daily_enabled BOOLEAN NOT NULL DEFAULT FALSE,
    daily_consented_at DATETIME(6) DEFAULT NULL,
    daily_withdrawn_at DATETIME(6) DEFAULT NULL,
    comment_enabled BOOLEAN NOT NULL DEFAULT TRUE,
    reply_enabled BOOLEAN NOT NULL DEFAULT TRUE,
    updated_at DATETIME(6) DEFAULT NULL,
    PRIMARY KEY (member_id),
    CONSTRAINT fk_member_push_setting_member FOREIGN KEY (member_id) REFERENCES member (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE push_outbox (
    id BIGINT NOT NULL AUTO_INCREMENT,
    type VARCHAR(20) NOT NULL,
    member_id BIGINT DEFAULT NULL,
    device_id BIGINT DEFAULT NULL,
    group_key VARCHAR(100) NOT NULL,
    title VARCHAR(100) NOT NULL,
    body VARCHAR(255) NOT NULL,
    link VARCHAR(255) NOT NULL,
    send_after DATETIME(6) NOT NULL,
    status VARCHAR(10) NOT NULL,
    attempts INT NOT NULL DEFAULT 0,
    sent_at DATETIME(6) DEFAULT NULL,
    comment_snippet VARCHAR(30) DEFAULT NULL,
    bundle_count INT NOT NULL DEFAULT 1,
    dedupe_key VARCHAR(100) NOT NULL,
    created_at DATETIME(6) DEFAULT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_push_outbox_dedupe_key (dedupe_key),
    KEY idx_push_outbox_status_send_after (status, send_after),
    KEY idx_push_outbox_group_status (group_key, status),
    CONSTRAINT fk_push_outbox_member FOREIGN KEY (member_id) REFERENCES member (id) ON DELETE CASCADE,
    CONSTRAINT fk_push_outbox_device FOREIGN KEY (device_id) REFERENCES push_device (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
