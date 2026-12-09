-- ============================================================================
-- #386 조회용 스크립트 (읽기 전용) — 제보된 운영/개발 서버 사례의 실제
-- 선정·생성 이력을 확인합니다. 모두 SELECT 뿐이며, 어떤 값도 바꾸지 않습니다.
--
-- 사용법: 운영/개발 DB에 연결한 상태에서 섹션별로 실행하세요. 날짜는 제보
-- 내용 기준(운영: 11/30 생성, 12/01·12/02 선정 / 개발: 11/27, 12/01 선정)
-- 이며, 실제 환경의 타임존(Asia/Seoul 기준으로 저장된 created_at은 UTC)에
-- 맞춰 필요하면 날짜 범위를 조정하세요.
-- ============================================================================


-- ----------------------------------------------------------------------------
-- 1. 운영 사례: 11/30에 "연락 빈도" 주제로 생성된 글 전체
--    - content_seed_execution_id가 NULL이 아니면 자동 생성 경로(디스패처, 본
--      수정으로 재검사가 적용되는 경로)에서 나온 글입니다.
--    - NULL이면 관리자 수동 전체 실행(ContentSeedOrchestrator) 또는 일반
--      사용자 작성 글입니다 - 이번에 추가로 손본 경로입니다.
-- ----------------------------------------------------------------------------
SELECT
    v.id AS vote_id,
    v.title,
    v.category,
    v.member_id,
    v.content_seed_execution_id,
    v.created_at AS created_at_utc,
    v.deleted_at
FROM vote v
WHERE v.created_at >= '2026-11-29 15:00:00'  -- 11/30 00:00 KST
  AND v.created_at <  '2026-11-30 15:00:00'  -- 12/01 00:00 KST
  AND (v.title LIKE '%연락%' OR v.title LIKE '%빈도%')
ORDER BY v.created_at;


-- ----------------------------------------------------------------------------
-- 2. 위 글들의 A/B 선택지 내용 — 제보된 두 글이 실제로 "표현만 다른 동일
--    질문"인지 선택지까지 눈으로 비교합니다.
-- ----------------------------------------------------------------------------
SELECT
    vo.vote_id,
    v.title,
    vo.label,
    vo.content
FROM vote_option vo
JOIN vote v ON v.id = vo.vote_id
WHERE v.created_at >= '2026-11-29 15:00:00'
  AND v.created_at <  '2026-11-30 15:00:00'
  AND (v.title LIKE '%연락%' OR v.title LIKE '%빈도%')
ORDER BY vo.vote_id, vo.label;


-- ----------------------------------------------------------------------------
-- 3. 위 글을 만든 콘텐츠 시드 실행 행 — 어떤 실행 경로(디스패처 1건씩 vs
--    관리자 수동 배치)로, 언제 생성됐는지 확인합니다. result_entity_id가
--    위 1번 쿼리의 vote_id와 일치하는 행을 찾습니다.
-- ----------------------------------------------------------------------------
SELECT
    cse.id AS execution_id,
    cse.week_start,
    cse.execution_type,
    cse.scheduled_at,
    cse.bot_member_id,
    cse.status,
    cse.attempt_count,
    cse.is_controversial_post,
    cse.result_entity_id,
    cse.created_at,
    cse.updated_at
FROM content_seed_execution cse
WHERE cse.result_entity_id IN (
    SELECT v.id FROM vote v
    WHERE v.created_at >= '2026-11-29 15:00:00'
      AND v.created_at <  '2026-11-30 15:00:00'
      AND (v.title LIKE '%연락%' OR v.title LIKE '%빈도%')
)
ORDER BY cse.scheduled_at;


-- ----------------------------------------------------------------------------
-- 4. 12/01 · 12/02 오늘의 밸런스로 실제 선정된 기록 — 스냅샷(question_snapshot
--    등)으로 어떤 글이 선정됐는지, source가 AUTO/RESERVED/MANUAL 중 무엇인지
--    확인합니다.
-- ----------------------------------------------------------------------------
SELECT
    dv.vote_date,
    dv.vote_id,
    dv.source,
    dv.question_snapshot,
    dv.option_a_snapshot,
    dv.option_b_snapshot,
    dv.created_at
FROM daily_vote dv
WHERE dv.vote_date IN ('2026-12-01', '2026-12-02')
ORDER BY dv.vote_date;


-- ----------------------------------------------------------------------------
-- 5. 개발 서버 사례: "TEST"/"테스트"가 제목에 포함된 글이 오늘의 밸런스로
--    선정된 적이 있는지 (11/27, 12/01 포함, 넉넉히 조회) — 본 수정 이전 데이터라
--    실제로 선정됐었는지 확인합니다.
-- ----------------------------------------------------------------------------
SELECT
    dv.vote_date,
    dv.vote_id,
    dv.source,
    dv.question_snapshot,
    dv.created_at
FROM daily_vote dv
WHERE dv.vote_date BETWEEN '2026-11-20' AND '2026-12-05'
  AND (
        LOWER(REPLACE(dv.question_snapshot, ' ', '')) LIKE '%test%'
     OR dv.question_snapshot LIKE '%테스트%'
  )
ORDER BY dv.vote_date;


-- ----------------------------------------------------------------------------
-- 6. 참고: 11/25 ~ 12/03 사이 오늘의 밸런스 전체 이력 (앞뒤 맥락 확인용)
-- ----------------------------------------------------------------------------
SELECT
    dv.vote_date,
    dv.vote_id,
    dv.source,
    dv.question_snapshot
FROM daily_vote dv
WHERE dv.vote_date BETWEEN '2026-11-25' AND '2026-12-03'
ORDER BY dv.vote_date;
