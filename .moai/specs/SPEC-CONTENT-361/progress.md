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

### M2 — 선점 · 트랜잭션 경계 · 디스패처 (D3, D4, D5, D9)

| 항목 | Status | 검증 명령 | 관측 출력 |
|------|--------|-----------|-----------|
| AC-006 — 재선점 후 옛 토큰 완료 거부 (쿼리) | PASS | `./gradlew test --tests '...ContentSeedExecutionGuardRepositoryTest'` | `[PASS] 재선점으로 토큰이 바뀐 뒤 옛 토큰으로 완료를 시도하면 영향 행이 0이다 (AC-006) (0.003s)` |
| AC-006 — 늦게 돌아온 작업자 결과 폐기 (트랜잭션) | PASS | `./gradlew test --tests '...ContentSeedAutomaticPersistenceTest'` | `[PASS] 재선점으로 토큰이 바뀐 뒤 늦게 돌아온 작업자의 결과는 버려진다 (AC-006) (0.007s)` |
| AC-007 — 취소 행 되살림 거부 (상태 가드·토큰 가드 각각 단독) | PASS | `...ContentSeedExecutionGuardRepositoryTest` | `[PASS] 취소된 행은 옛 토큰으로도 새 토큰으로도 완료 전이가 거부된다 (AC-007) (0.003s)` |
| AC-007 — 취소 행 콘텐츠 미저장 (트랜잭션) | PASS | `...ContentSeedAutomaticPersistenceTest` | `[PASS] 취소된 행은 옛 토큰으로 되살아나지 않고 콘텐츠도 저장되지 않는다 (AC-007) (0.006s)` |
| AC-008 (a) — 완료 전이 거부 시 콘텐츠 미영속 | PASS | `...ContentSeedAutomaticPersistenceTest` | 위 AC-006/AC-007 트랜잭션 케이스가 `voteRepository.findAll()` 공집합으로 단정 |
| AC-008 (b) — 콘텐츠 저장 실패 시 COMPLETED 미전이 | PASS | `...ContentSeedAutomaticPersistenceTest` | `[PASS] 콘텐츠 저장이 실패하면 실행 행이 COMPLETED 로 전이되지 않는다 (AC-008 역방향) (0.007s)` |
| AC-008 — 정상 경로 원자 커밋 (저장 + 완료 전이) | PASS | `...ContentSeedAutomaticPersistenceTest` | `[PASS] 토큰과 RUNNING 상태가 맞으면 게시글 저장과 완료 전이가 함께 커밋된다 (0.006s)` |
| AC-009 (a) — 한 틱 1건 | PASS | `./gradlew test --tests '...ContentSeedDispatcherTest'` | `[PASS] 한 틱에 PENDING 1건만 선점해 처리하고 재선점 조회는 하지 않는다 (AC-009 a) (0.0s)` |
| AC-009 (b) — 타임아웃 RUNNING 새 토큰 재선점 | PASS | `...ContentSeedDispatcherTest` | `[PASS] PENDING 후보가 없으면 타임아웃된 RUNNING 행을 새 토큰으로 재선점한다 (AC-009 b) (0.0s)` |
| AC-009 (c) — 만료 주차 행 취소 + 토큰 재발급 | PASS | `...ContentSeedDispatcherTest` | `[PASS] 만료 주차 행은 처리하지 않고 취소하면서 토큰을 재발급한다 (AC-009 c) (0.0s)` |
| AC-009 (d) — `next_attempt_at` 미래 행 건너뛰기 | PASS | `...ContentSeedExecutionGuardRepositoryTest` | `[PASS] 신규 선점 후보는 예약 시각이 지나고 재시도 대기가 끝난 PENDING 행 중 가장 오래된 1건이다 (0.014s)` |
| AC-009 (e) — 선점 경쟁 시 한 쪽만 성공 (단위) | PASS | `...ContentSeedDispatcherTest` | `[PASS] 다른 인스턴스가 먼저 선점했으면(영향 행 0) 그 틱에서는 처리하지 않는다 (AC-009 e) (0.058s)` |
| AC-009 — 락 이름 분리 (`contentSeedDispatch` ≠ `contentSeedRun`, PT5M) | PASS | `...ContentSeedDispatcherTest` | `[PASS] [HARD] 디스패처는 수동 실행 락과 다른 전용 락 이름과 PT5M 타임아웃을 쓴다 (AC-009 락 분리) (0.001s)` |
| AC-010 — 대기 없이 재시도 예약 | PASS | `...ContentSeedDispatcherTest` | `[PASS] 처리 실패 시 대기 없이 재시도만 예약한다 (AC-010) (0.002s)` |
| AC-010 — 3회 예산 소진 시 FAILED | PASS | `...ContentSeedDispatcherTest` | `[PASS] 3회 시도를 소진하면 FAILED 로 종료한다 (AC-010) (0.002s)` |
| AC-010 — 재시도 예약이 PENDING 복귀 + 토큰 무효화 | PASS | `...ContentSeedExecutionGuardRepositoryTest` | `[PASS] 재시도 예약은 상태를 PENDING 으로 되돌리고 토큰을 무효화한다 (AC-010) (0.002s)` |
| D4 [HARD] — 추출된 내부 메서드에 `@Transactional` 없음 | PASS | `...ContentSeedAutomaticPersistenceTest` + `grep -n -A1 "@Transactional" ContentSeedPersistenceService.java` | `[PASS] [HARD] 추출된 내부 저장 메서드에는 @Transactional 이 없다 … (0.001s)`; grep 결과 애노테이션은 55/61/67/75행(공개 래퍼 4곳)에만, 내부 메서드 103/126행에는 없음 |
| AC-015 비회귀 — 수동 배치 `REQUIRES_NEW` 실패 격리 불변 | PASS | `./gradlew test --tests '...ContentSeedPersistenceServiceTest'` | `tests=4 failures=0 errors=0` (`뒤 항목 저장이 실패해도 앞서 저장된 항목은 그대로 남는다` 포함) |
| D4 [HARD] — #351 트랜잭션 내 첫 Vote 읽기가 행 잠금 | PASS | `grep -n "findByIdForUpdate\|voteRepository.findById" ContentSeedPersistenceService.java` | `persistBotInteraction` 130행 `voteRepository.findByIdForUpdate(...)` 가 첫 Vote 읽기, 148행 `findByVoteIdAndLabelForUpdate`. 106행 `findById` 는 게시글 경로에서 **방금 생성한** Vote 를 집는 것으로 기존 행 경합 대상이 아님 |
| 전체 스위트 비회귀 | PASS | `./gradlew test` | `BUILD SUCCESSFUL in 5m 23s` — `suites=111 tests=647 failures+errors=0 skipped=0` (M1 시점 625 → 647, 신규 22건) |

- RED 증거 (구현 전, 각 GREEN 직전 캡처):
  - M2-A: `cannot find symbol: method completeClaimed(Long,String,long) / cancel(Long,String) / scheduleRetry(Long,LocalDateTime) / markFailed(Long)` (12 compile errors)
  - M2-A 2차 RED(컴파일 통과 후): `8 tests completed, 7 failed` — `TransactionRequiredException at ContentSeedExecutionGuardRepositoryTest.java:125`
  - M2-B: `cannot find symbol: class ContentSeedExecutionClaim / class ContentSeedClaimRejectedException` (7 compile errors)
  - M2-C: `cannot find symbol: class ContentSeedDispatcher / class ContentSeedSingleItemRunner` (7 compile errors)
- 설계 메모 — 완료 전이 UPDATE 의 실행 순서: D3 의 UPDATE 가 `result_entity_id` 를 함께 기록하므로 콘텐츠 저장 **뒤**에 수행한다(저장 전에는 결과 id 가 존재하지 않음). plan.md D4 §3 의 "(a) 완료 전이 → (b) 저장" 서술과 순서가 반대이지만, 두 작업이 한 트랜잭션에 있으므로 D3 가 요구한 양방향 원자성(전이 거부 → 콘텐츠 미영속 / 저장 실패 → 전이 미반영)은 그대로 성립하며 AC-008 양방향으로 검증했다. 대안(전이를 먼저 하고 `result_entity_id` 를 두 번째 UPDATE 로 기록)은 D3 의 단일 UPDATE 를 두 문장으로 쪼개므로 택하지 않았다.
- 범위 메모 — `content_seed_execution_id` 새기기: 자동 단건 경로가 저장한 `Vote`/`Comment` 에 실행 건 id 를 새긴다(`Vote.markContentSeedExecution` / `Comment.markContentSeedExecution` 신설). M2 불릿에는 없지만 이 경로가 D2 "최후 방어선"(M1 의 UNIQUE 제약)이 실제로 작동하는 유일한 지점이므로 함께 넣었다 — 새기지 않으면 M1 제약이 봇 콘텐츠에 대해 영구히 비활성 상태가 된다. 수동 배치 경로는 `null` 을 넘겨 기존대로 NULL 로 남는다.
- 미검증(Gap):
  - AC-008/AC-009 의 **통합 범위**(실 AI 호출 경로, 다중 인스턴스 실제 경합, 밀린 건 순차 처리) — M6 범위. AC-009 (e) 는 "영향 행 0이면 건너뛴다"는 단위 수준까지만 검증했고, 실제 두 인스턴스 동시 UPDATE 경합은 측정하지 않았다.
  - AC-016 (#351 Lost Update 비회귀 경합 테스트) — M6 범위. 본 M2 에서는 "첫 읽기가 잠금 읽기임"을 코드 수준(grep + 호출 순서)으로만 확인했고, 동시 투표 2건 경합으로 카운트 2 증가를 측정하지는 않았다.
  - 단건 생성 경로(`ContentSeedSingleItemRunner`)는 이음부와 자리 표시 구현체까지만 두었다 — 실제 생성 로직은 M4. 자리 표시 구현체는 `UnsupportedOperationException` 을 던져, 생성 경로 없이 디스패처가 켜진 상태가 재시도 예산과 FAILED 전이로 드러나게 했다(`content-seed.enabled` 기본값 false 이므로 현재 틱은 아무 행도 집지 않는다).
  - `@Scheduled` 1분 cron 과 ShedLock 어노테이션의 **런타임** 동작(실제 1분 간격 발화, 수동 실행 락 점유 중 디스패처 틱 수행)은 어노테이션 값 단정까지만 검증했다 — 실제 동시 점유 상황 측정은 M6.

## §E.3 Run-phase Audit-Ready Signal

_<pending run-phase>_

## §E.4 Sync-phase Audit-Ready Signal

_<pending sync-phase>_
