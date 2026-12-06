-- 주간 포인트 랭킹 정산 결과와 정산 완료 표시.
-- weekly_ranking_result: 주(월요일 날짜)별 1~3위 스냅샷. 회원이 삭제돼도 기록은 남도록 member_id 는 SET NULL.
-- weekly_ranking_settlement: 주 단위 정산 완료 표시(주 시작일이 PK 라 같은 주 중복 정산 방지).
CREATE TABLE weekly_ranking_result (
    id BIGINT NOT NULL AUTO_INCREMENT,
    week_start DATE NOT NULL,
    ranking INT NOT NULL,
    member_id BIGINT DEFAULT NULL,
    nickname_snapshot VARCHAR(50) NOT NULL,
    points BIGINT NOT NULL,
    reward_point INT NOT NULL,
    title_id BIGINT DEFAULT NULL,
    created_at DATETIME(6) DEFAULT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_weekly_ranking_result_week_ranking (week_start, ranking),
    CONSTRAINT fk_weekly_ranking_result_member FOREIGN KEY (member_id) REFERENCES member (id) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE weekly_ranking_settlement (
    week_start DATE NOT NULL,
    settled_at DATETIME(6) NOT NULL,
    PRIMARY KEY (week_start)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- 주간 집계(기간 내 적립을 회원별로 합산)용 인덱스
CREATE INDEX idx_point_history_created_member ON point_history (created_at, member_id);

-- 주간 랭킹 칭호 3개 (멱등: code 가 이미 있으면 건너뜀)
INSERT INTO title (code, name, description, price, tier, acquisition_type, requirement_text, active, display_order)
SELECT 'WEEKLY_RANK_1', '주간 1위', '주간 포인트 랭킹 1위를 차지했어요.', 0, 'BASIC', 'ACHIEVEMENT', '주간 포인트 랭킹 1위', TRUE, 0
WHERE NOT EXISTS (SELECT 1 FROM title WHERE code = 'WEEKLY_RANK_1');

INSERT INTO title (code, name, description, price, tier, acquisition_type, requirement_text, active, display_order)
SELECT 'WEEKLY_RANK_2', '주간 2위', '주간 포인트 랭킹 2위를 차지했어요.', 0, 'BASIC', 'ACHIEVEMENT', '주간 포인트 랭킹 2위', TRUE, 0
WHERE NOT EXISTS (SELECT 1 FROM title WHERE code = 'WEEKLY_RANK_2');

INSERT INTO title (code, name, description, price, tier, acquisition_type, requirement_text, active, display_order)
SELECT 'WEEKLY_RANK_3', '주간 3위', '주간 포인트 랭킹 3위를 차지했어요.', 0, 'BASIC', 'ACHIEVEMENT', '주간 포인트 랭킹 3위', TRUE, 0
WHERE NOT EXISTS (SELECT 1 FROM title WHERE code = 'WEEKLY_RANK_3');
