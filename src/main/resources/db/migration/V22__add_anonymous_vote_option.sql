-- 비회원(익명) 투표 기록. anon_id 는 클라이언트가 발급한 UUID, ip_hash 는 IP 해시(SHA-256 hex)로 남용 방지용.
-- 같은 anon_id 는 투표당 한 번만 투표할 수 있다.
CREATE TABLE anonymous_vote_option (
    id BIGINT NOT NULL AUTO_INCREMENT,
    anon_id CHAR(36) NOT NULL,
    vote_id BIGINT NOT NULL,
    vote_option_id BIGINT NOT NULL,
    ip_hash CHAR(64) NOT NULL,
    created_at DATETIME(6) DEFAULT NULL,
    updated_at DATETIME(6) DEFAULT NULL,
    deleted_at DATETIME(6) DEFAULT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_anonymous_vote_option_anon_vote (anon_id, vote_id),
    KEY idx_anonymous_vote_option_ip (vote_id, ip_hash, created_at),
    KEY idx_anonymous_vote_option_anon (anon_id),
    CONSTRAINT fk_anonymous_vote_option_vote FOREIGN KEY (vote_id) REFERENCES vote (id) ON DELETE CASCADE,
    CONSTRAINT fk_anonymous_vote_option_vote_option FOREIGN KEY (vote_option_id) REFERENCES vote_option (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
