-- 주간 콘텐츠 시드 실행 계획 테이블과, 중복 저장 최후 방어선(vote/comment UNIQUE)을 추가한다.
-- 주당 20행(게시글 5 + 댓글 15)을 미리 만들어 두고 디스패처가 한 틱에 1건씩 선점해 처리한다.
CREATE TABLE content_seed_execution (
    id BIGINT NOT NULL AUTO_INCREMENT,
    week_start DATE NOT NULL,
    execution_type VARCHAR(16) NOT NULL,
    scheduled_at DATETIME(6) NOT NULL,
    bot_member_id BIGINT NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    claim_token VARCHAR(36) DEFAULT NULL,
    claimed_at DATETIME(6) DEFAULT NULL,
    attempt_count INT NOT NULL DEFAULT 0,
    next_attempt_at DATETIME(6) DEFAULT NULL,
    is_trend_attempt BOOLEAN NOT NULL DEFAULT FALSE,
    is_controversial_post BOOLEAN NOT NULL DEFAULT FALSE,
    result_entity_id BIGINT DEFAULT NULL,
    created_at DATETIME(6) DEFAULT NULL,
    updated_at DATETIME(6) DEFAULT NULL,
    PRIMARY KEY (id),
    KEY idx_content_seed_execution_dispatch (status, scheduled_at),
    KEY idx_content_seed_execution_week (week_start, execution_type)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- 중복 저장 최후 방어선. 1차 방어는 애플리케이션의 선점 토큰 조건부 갱신이고,
-- 어떤 경로로든 같은 실행 건이 두 번 저장되려 하면 여기서 제약 위반으로 실패한다.
-- nullable 이므로 기존 행(사용자 작성 글·댓글, 관리자 수동 실행 결과)은 전부 NULL 로 남아
-- MySQL 의 "UNIQUE 는 NULL 을 여러 개 허용한다" 동작에 따라 제약을 받지 않는다 — V18 의 uq_vote_pin_type 과 같은 방식이다.
ALTER TABLE `vote`
    ADD COLUMN `content_seed_execution_id` BIGINT DEFAULT NULL,
    ADD UNIQUE INDEX `uq_vote_content_seed_execution_id` (`content_seed_execution_id`);

ALTER TABLE `comment`
    ADD COLUMN `content_seed_execution_id` BIGINT DEFAULT NULL,
    ADD UNIQUE INDEX `uq_comment_content_seed_execution_id` (`content_seed_execution_id`);
