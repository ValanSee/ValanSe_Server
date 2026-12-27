-- 비회원 글쓰기. anonymous_id 는 작성한 클라이언트의 X-Anon-Id(소문자 UUID), anonymous_ip_hash 는 IP 해시(SHA-256 hex).
-- hidden_at 은 신고 누적 자동 숨김 시각이다(NULL 이면 노출).
ALTER TABLE vote
    ADD COLUMN anonymous_id VARCHAR(100) NULL,
    ADD COLUMN anonymous_ip_hash CHAR(64) NULL,
    ADD COLUMN hidden_at DATETIME(6) NULL,
    ADD KEY idx_vote_anonymous_id_created (anonymous_id, created_at),
    ADD KEY idx_vote_anonymous_ip_created (anonymous_ip_hash, created_at);

-- 자동 숨김은 배포 이후 들어온 신고만 센다: 기존 행은 FALSE(소급 없음), 이후 새 행의 기본값은 TRUE.
ALTER TABLE report ADD COLUMN counts_toward_auto_hide BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE report ALTER counts_toward_auto_hide SET DEFAULT TRUE;
ALTER TABLE report ADD KEY idx_report_type_target_auto_hide (report_type, target_id, counts_toward_auto_hide);

-- 회원이 비회원 작성자를 차단한 기록. 같은 회원이 같은 anonymous_id 를 두 번 차단할 수 없다.
CREATE TABLE member_anonymous_block (
    id BIGINT NOT NULL AUTO_INCREMENT,
    blocker_id BIGINT NOT NULL,
    blocked_anonymous_id VARCHAR(100) NOT NULL,
    created_at DATETIME(6) DEFAULT NULL,
    updated_at DATETIME(6) DEFAULT NULL,
    deleted_at DATETIME(6) DEFAULT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_member_anonymous_block (blocker_id, blocked_anonymous_id),
    CONSTRAINT fk_member_anonymous_block_blocker FOREIGN KEY (blocker_id) REFERENCES member (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
