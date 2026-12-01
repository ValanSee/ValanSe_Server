# Progress — SPEC-CONTENT-361

## §E.1 Plan-phase Audit-Ready Signal

plan_status: audit-ready
plan_complete_at: 2026-11-30
tier: M
artifacts: spec.md, plan.md, acceptance.md, progress.md
requirements_count: 16 (REQ-001 ~ REQ-016; Tier M 상한 16과 동일)
acceptance_criteria_count: 16 (AC-001 ~ AC-016; Tier M 상한 16과 동일)
milestones_count: 6 (M1 ~ M6)
open_decisions: 0
resolved_decisions:
  - D11 (2026-11-30 사용자 확정 — 의미상 중복 AI 체크 포함, 설정 플래그 + fail-open 완화책 채택)
  - D4 (2026-11-30 plan-audit iter1 반영 — 트랜잭션 경계 확정: 저장 본문을 애노테이션 없는 내부 메서드로 추출 + REQUIRES_NEW 래퍼(수동)/신규 REQUIRED 상위 메서드(자동) 2진입점, 내부 메서드 @Transactional 금지)
plan_audit_verdict: iteration 1 = FAIL (0.58, Tier M 임계 0.80) → 수정 완료, iteration 2 대기
plan_audit_iter1_fixes: critical 5 (취소 행 토큰 되살림 가드 / #351 Lost Update 명문화 / D4 확정 / 디스패처 전용 락 분리 / #323 상태 사실 정정) + major 2 (취소 소유자 이원화·재선점 쿼리 / 문서 레이어 보수) + optional 4

## §E.2 Run-phase Evidence

### M1 — 스키마와 엔티티 (D1, D2)

| 항목 | Status | 검증 명령 | 관측 출력 |
|------|--------|-----------|-----------|
| AC-005 — vote UNIQUE 최후 방어선 | PASS | `./gradlew test --tests '...ContentSeedExecutionMigrationTest'` | `[PASS] vote에_같은_실행_id를_두_번_쓰면_제약_위반이고_NULL은_여러_개_공존한다() (10.657s)` |
| AC-005 — comment UNIQUE 최후 방어선 | PASS | 위와 같음 | `[PASS] comment에_같은_실행_id를_두_번_쓰면_제약_위반이고_NULL은_여러_개_공존한다() (9.162s)` |
| 마이그레이션 안전성 — 기존 행 불변 | PASS | 위와 같음 | `[PASS] 마이그레이션_후_기존_vote_comment_행의_값은_보존되고_실행_id는_NULL이다() (9.627s)` |
| D1 인덱스 — (status, scheduled_at) / (week_start, execution_type) | PASS | 위와 같음 | `[PASS] content_seed_execution_테이블은_디스패처_인덱스와_주차_인덱스를_가진다() (12.333s)` |
| 리포지토리 — 주차·유형 조회 + 멱등 판정 | PASS | `./gradlew test --tests '...ContentSeedExecutionRepositoryTest'` | `tests=4 failures=0 errors=0` |
| 리포지토리 — 조건부 선점 / 타임아웃 재선점 | PASS | 위와 같음 | `[PASS] 신규_선점은_한_번만_성공하고_두_번째_시도는_영향_행이_0이다()`, `[PASS] 타임아웃된_RUNNING_행만_새_토큰으로_재선점된다()` |
| Hibernate ↔ V19 스키마 정합 (ddl-auto=validate) | PASS | `./gradlew test --tests '...DailyVoteMySqlSchemaValidationTest'` | `tests=1 failures=0 errors=0` |
| 전체 스위트 비회귀 | PASS | `./gradlew test` | `classes=108 tests=625 failures=0 errors=0 skipped=0` |

- RED 증거 (구현 전): `Unknown column 'content_seed_execution_id' in 'field list'` ×3 + 인덱스 단정 `AssertionFailedError` ×1 (4 tests, 4 failed)
- 미검증(Gap): AC-006~AC-016 은 M2 이후 범위. 선점 쿼리는 리포지토리 수준까지만 검증했고 디스패처 동시성(다중 인스턴스 경합)은 M2/M6 범위.

## §E.3 Run-phase Audit-Ready Signal

_<pending run-phase>_

## §E.4 Sync-phase Audit-Ready Signal

_<pending sync-phase>_
