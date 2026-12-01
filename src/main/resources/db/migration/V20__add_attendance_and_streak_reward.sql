-- 출석 체크와 오늘의 밸런스 연속 참여 보상 기록.
-- attendance: 회원당 하루 한 번(KST 기준 날짜) 출석. streak_reward: 연속 출석·참여 보너스 지급 이력(같은 날 같은 보상 중복 방지).
CREATE TABLE attendance (
    id BIGINT NOT NULL AUTO_INCREMENT,
    member_id BIGINT NOT NULL,
    attend_date DATE NOT NULL,
    point INT NOT NULL DEFAULT 0,
    created_at DATETIME(6) DEFAULT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_attendance_member_date (member_id, attend_date),
    CONSTRAINT fk_attendance_member FOREIGN KEY (member_id) REFERENCES member (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE streak_reward (
    id BIGINT NOT NULL AUTO_INCREMENT,
    member_id BIGINT NOT NULL,
    kind VARCHAR(30) NOT NULL,
    achieved_date DATE NOT NULL,
    point INT NOT NULL DEFAULT 0,
    title_id BIGINT DEFAULT NULL,
    created_at DATETIME(6) DEFAULT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_streak_reward_member_kind_date (member_id, kind, achieved_date),
    CONSTRAINT fk_streak_reward_member FOREIGN KEY (member_id) REFERENCES member (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- 연속 참여 칭호 2개 (멱등: code 가 이미 있으면 건너뜀)
INSERT INTO title (code, name, description, price, tier, acquisition_type, requirement_text, active, display_order)
SELECT 'STREAK_DAILY_VOTE_7', '꾸준한 밸런서', '오늘의 밸런스에 7일 연속 참여했어요.', 0, 'BASIC', 'ACHIEVEMENT', '오늘의 밸런스 7일 연속 참여', TRUE, 0
WHERE NOT EXISTS (SELECT 1 FROM title WHERE code = 'STREAK_DAILY_VOTE_7');

INSERT INTO title (code, name, description, price, tier, acquisition_type, requirement_text, active, display_order)
SELECT 'STREAK_DAILY_VOTE_30', '밸런스 개근상', '오늘의 밸런스에 30일 연속 참여했어요.', 0, 'BASIC', 'ACHIEVEMENT', '오늘의 밸런스 30일 연속 참여', TRUE, 0
WHERE NOT EXISTS (SELECT 1 FROM title WHERE code = 'STREAK_DAILY_VOTE_30');
