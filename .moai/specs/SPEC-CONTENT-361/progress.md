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

### M3 — 주간 계획 생성기와 봇 배정 (D6, D7, D12)

| 항목 | Status | 검증 명령 | 관측 출력 |
|------|--------|-----------|-----------|
| AC-001 — 게시글 5 + 댓글 15 = 독립 실행 행 20개 | PASS | `./gradlew test --tests '...ContentSeedWeeklyPlannerTest'` | `[PASS] 게시글 5건 + 댓글 15건이 각각 독립된 실행 행 20개로 저장된다 (AC-001) (0.009s)` |
| AC-001 — 모든 `scheduled_at` 이 계획 생성 시각보다 미래 (밀린 행 0개) | PASS | 위와 같음 | `[PASS] 20개 행의 예약 시각이 모두 계획 생성 시각보다 미래다 - 태어날 때 이미 밀린 행이 0개 (AC-001) (0.004s)` |
| AC-002 — 게시글 `distinct(date) == 5`, 댓글 `distinct(date) >= 3` | PASS | 위와 같음 | `[PASS] 게시글 5건의 날짜가 서로 모두 다르고 댓글 15건은 서로 다른 날짜 3개 이상에 분산된다 (AC-002) (0.002s)` |
| AC-003 — 재기동 시 재추첨 없음 (`saveAll` 1회만) | PASS | 위와 같음 | `[PASS] 이번 주 계획이 이미 있으면 다시 기동해도 재추첨하지 않는다 (AC-003) (0.003s)` |
| AC-003 — 2회차 기동 뒤 `scheduled_at` · `bot_member_id` 불변 | PASS | 위와 같음 | `[PASS] 재추첨이 없으므로 두 번째 기동 뒤에도 예약 시각·담당 봇이 그대로다 (AC-003) (0.004s)` |
| AC-004 — 봇별 게시글 1건 / 댓글 3건 (계획 생성기 경로) | PASS | 위와 같음 | `[PASS] 활성 봇 5명이면 게시글은 봇별 1건, 댓글은 봇별 3건 배정된다 (AC-004) (0.002s)` |
| AC-004 — K주(K=10) 셔플 임계: 예약 시각 순 봇 ID 수열 상이값 ≥ 2 | PASS | 위와 같음 | `[PASS] K주(K=10) 시뮬레이션에서 예약 시각 순 봇 ID 수열이 2개 이상으로 관측된다 (AC-004) (0.008s)` |
| AC-004 — 봇별 배정 수 (셀렉터 단위: 1건 / 3건) | PASS | `./gradlew test --tests '...BotAccountSelectorTest'` | `[PASS] 배정_수가_봇_수와_같으면_봇별_정확히_1건씩_배정한다() (0.002s)`, `[PASS] 배정_수가_봇_수의_배수면_봇별_같은_건수를_배정한다() (0.005s)` |
| AC-004 — 셀렉터 셔플 임계 (K회 관측 상이값 ≥ 2) | PASS | 위와 같음 | `[PASS] 호출마다_배정_순서가_고정되지_않는다_K회_관측_상이값_2개_이상() (0.005s)` |
| D6 step 1 — 지난주 미완료 행 취소 + 행별 `claim_token` 재발급 | PASS | `...ContentSeedWeeklyPlannerTest` | `[PASS] 지난주 미완료 행을 새 claim_token과 함께 취소한다 (D6 step 1 / D3 보조 방어선) (0.004s)` |
| D6 step 1 — 취소 대상 상태 집합이 `PENDING`·`RUNNING` 뿐 (중복 취소 0행 무해 전제) | PASS | 위와 같음 | `[PASS] 취소 대상을 조회할 때 PENDING·RUNNING 만 대상으로 삼는다 (중복 취소가 0행 무해해지는 전제) (0.002s)` |
| D6 step 3 — 지난 주차 요약 1회 발행 | PASS | 위와 같음 | `[PASS] 지난 주차 요약 이벤트를 한 번 발행한다 - 재시도 없는 쏘고 끝 (D6 step 3) (0.001s)`, `[PASS] 이미 계획된 주차에는 요약을 다시 발행하지 않는다 - 재기동 시 중복 알림 방지 (0.002s)` |
| D6 step 3 — 발송 실패가 전파되지 않음 (fire-and-forget) | PASS | `./gradlew test --tests '...ContentSeedWeeklySummaryEventListenerTest'` | `[PASS] Discord 전송 실패가 이벤트 처리 밖으로 전파되지 않는다 (0.666s)`, `[PASS] 주간 요약 이벤트를 Discord 클라이언트에 전달한다 (0.007s)` |
| D6 — 예약 시각이 그 주(월~일) 범위를 벗어나지 않음 | PASS | `...ContentSeedWeeklyPlannerTest` | `[PASS] 예약 시각이 그 주(월~일) 범위를 벗어나지 않는다 (0.003s)` |
| D1 — 게시글 5건 중 정확히 1건만 `is_controversial_post` | PASS | 위와 같음 | `[PASS] 게시글 5건 중 정확히 1건만 논쟁적 주제 플래그를 갖는다 (0.002s)` |
| D6 — cron 자리 교체: 스케줄러가 계획 생성기를 호출 | PASS | `./gradlew test --tests '...ContentSeedSchedulerTest'` | `[PASS] enabled이면_그_주의_실행_계획을_생성한다() (0.135s)`, `[PASS] 계획_생성_시각은_스케줄러의_Clock에서_읽는다() (0.002s)`, `[PASS] disabled이면_아무것도_실행하지_않는다() (0.001s)` |
| D6 — 락 `contentSeedRun` 유지 (수동 실행과 상호 배제) | PASS | `./gradlew test --tests '...ContentSeedSchedulerLockIntegrationTest' --tests '...ContentSeedAdminSchedulerLockIntegrationTest'` | `[PASS] 두_인스턴스가_같은_락을_두고_경쟁하면_한_번만_실행된다() (0.009s)`, `[PASS] 자동_스케줄이_실행_중이면_관리자_수동_실행은_409를_반환한다() (0.011s)`, `[PASS] 자동_스케줄이_실행_중이면_관리자_댓글_전용_수동_실행은_409를_반환한다() (0.083s)` |
| AC-015 비회귀 — `BotAccountSelector` 기존 메서드 보존 | PASS | `git diff c62a979 -- BotAccountSelector.java \| grep -c '^-[^-]'` + `...BotAccountSelectorTest` | 삭제 라인 `0` (순수 추가), 기존 테스트 7건 전부 PASS (`같은_주_안에서는…`, `다음_주_선택_조합…`, `최소_52주_시뮬레이션…`, `botsPerRun이_봇_수_이상…`, `활성_봇이_없으면_빈_목록…`, `한_주의_선택_안에서는…`, `연말_연초_경계…`) |
| AC-015 비회귀 — `runAndNotify` / `orchestrator.run()` 무변경 | PASS | `git diff --numstat c62a979 -- ContentSeedRunner.java ContentSeedOrchestrator.java` | 출력 없음 (두 파일 모두 변경 0) — 관리자 수동 전체 실행 경로는 그대로 두 메서드를 직접 호출한다 |
| 전체 스위트 비회귀 | PASS (단, 아래 플래키 관측 참조) | `./gradlew test` (2회 실측) | 2회차: `BUILD SUCCESSFUL in 5m 27s` — `tests=670 failures=0 errors=0 skipped=0` (M2 시점 647 → 670, 신규 23건). **1회차에서는 같은 트리로 `670 tests completed, 40 failed` 를 관측했다** — 기존 공유 H2 테스트 격리 취약성(아래 Gap 참조), M3 로직과 무관 |

- RED 증거 (구현 전, 스텁 상태에서 캡처): `27 tests completed, 17 failed`
  - `ContentSeedWeeklyPlannerTest` 13건 전부 실패 — `org.mockito.exceptions.verification.WantedButNotInvoked` (`saveAll` / `cancel` / `findByWeekStartLessThanAndStatusIn` / `publishEvent` 미호출)
  - `BotAccountSelectorTest` 신규 4건 실패 — `java.lang.AssertionError at BotAccountSelectorTest.java:198` 등 (`assignBotsEvenly` 스텁이 빈 목록 반환)
- 설계 메모 — 후보 구간의 시작: `candidateDates` / `slotLowerBound` 가 후보 구간을 `[계획 생성 시각 + 1분, 그 주 일요일 23:59]` 로 잡는다. "그 주 월요일 00:00" 으로 잡으면 월 04:00 계획 생성 시 00:00~04:00 슬롯이 태어나는 순간 과거가 되어 디스패처 첫 틱에 전부 집혀 가고, 주중 분산이라는 목적 자체가 깨진다(REQ-003 / plan.md §D).
- 설계 메모 — 멱등 판정의 조기 반환 위치: `existsByWeekStart` 가 true 면 취소·저장·요약 발송을 모두 건너뛴다. 그 주의 첫 기동에서 이미 지난주 취소가 끝났으므로 재기동 시 취소를 다시 시도할 이유가 없고, 조기 반환이 요약 알림의 주당 1회 성질까지 함께 보장한다.
- 설계 메모 — 취소를 행별로 호출하는 이유: 일괄 UPDATE 로 한 토큰을 공유시키면 여러 행이 같은 `claim_token` 을 갖게 되어 fencing 의미가 사라진다. 주당 20행 이하이므로 행별 `cancel(id, newToken)` 호출 비용은 무시할 수 있다.
- 범위 메모 — `is_trend_attempt`: M3 계획 생성에서는 전부 `false` 로 둔다. 트렌드 시도 행의 무작위 지정은 주간 상한 설정(`ContentSeedProperties`)과 같은 커밋에서 켜야 상한이 실제로 걸리므로 M4 범위다. `is_controversial_post` 는 엔티티가 non-null 이고 "5건 중 1건" 이 계획 시점 결정이므로 M3 에서 지정했다(프롬프트 분기는 M4).
- 범위 메모 — 기존 스케줄러 테스트 2종 갱신: `ContentSeedSchedulerTest` 와 `ContentSeedSchedulerLockIntegrationTest` 의 검증 대상 협력자를 오케스트레이터에서 계획 생성기로 바꿨다. D6 가 이 cron 자리의 작업 내용을 "배치 전체 생성" → "주간 계획 생성" 으로 바꾸도록 명시했으므로, 옛 기대값(`runner.runAndNotify("SCHEDULED")`)은 더 이상 유효한 행동 계약이 아니다. `ContentSeedAdminSchedulerLockIntegrationTest` 도 같은 이유로 락을 점유한 채 붙잡아 둘 대상만 바꿨고, 검증 대상(두 락 획득 메커니즘의 상호 배제)은 그대로다.
- 미검증(Gap):
  - 실제 콘텐츠 생성은 이 계획 생성기의 책임이 아니다 — 계획 행만 저장하며, 단건 생성 경로는 M4 범위다(현재 `ContentSeedSingleItemRunnerPlaceholder`).
  - AC-003 을 **DB 왕복으로** 측정하지 않았다. 멱등은 `existsByWeekStart` 분기와 `saveAll` 호출 횟수(단위 수준)로 단정했고, 실제 재기동 시나리오(컨텍스트 재시작 후 행 보존)는 M6 범위다.
  - 지난주 취소의 **실제 DB 영향 행 수**를 측정하지 않았다. 취소 호출과 토큰 재발급은 목으로 단정했고, 조건부 UPDATE 의 실제 0행/1행 동작은 M2 의 `ContentSeedExecutionGuardRepositoryTest` 가 이미 리포지토리 수준에서 검증했다. 계획 생성기 ↔ 디스패처 이중 취소의 통합 검증은 M6 범위.
  - 봇 수가 5명이 아닐 때의 분배는 "건수 차이 ≤ 1"(셀렉터 단위)까지만 검증했다 — 최적 공정성은 AC 대상이 아니다(spec.md §4 Out of Scope).
  - `@Scheduled` cron 의 **런타임** 발화(실제 월 04:00 Asia/Seoul 트리거)는 어노테이션 값 유지까지만 확인했다 — 실제 시각 발화 측정은 범위 밖.
  - 주간 요약의 Discord **임베드 렌더 결과**(payload 모양)는 단정하지 않았다. 리스너가 클라이언트에 이벤트를 넘기는 것과 실패 비전파까지만 검증했다.
  - **전체 스위트의 간헐 실패(기존 취약성, M3 범위 밖 — M6 후보)**: 같은 트리에서 `./gradlew test` 를 2회 돌려 1회는 `670 tests completed, 40 failed`, 1회는 `failures=0` 을 관측했다. 실패한 5개 클래스(`ConcurrencyIntegrityTest` 10, `ContentSeedCandidateQueryServiceTest` 17, `ContentSeedAutomaticPersistenceTest` 6, `ContentSeedPersistenceServiceTest` 4, `AnalyticsServiceImplTest` 3)는 **전부 M3 가 손대지 않은 기존 클래스**이며, 실패 메시지도 전부 `delete from member` 의 FK 위반(`MEMBER_PROFILE` / `DAILY_VOTE_PARTICIPATION` / `POINT_HISTORY`)과 `MemberProfile#83` 낙관적 락 충돌 — 즉 **member 정리(cleanup) 경로**이고, M3 가 쓰는 행은 `content_seed_execution` 뿐이라 로직 교차점이 없다. 구조적 원인은 `application-test.yml` 의 `jdbc:h2:mem:testdb;DB_CLOSE_DELAY=-1` 로 **JVM 전체가 H2 인스턴스 1개를 모든 Spring 컨텍스트와 공유**하는데 정리는 클래스별 `deleteAllInBatch()` 순서에 의존하는 점이다. 이 취약성은 선행 사례가 있다 — 커밋 `5a9582f`("전체 테스트 스위트 회귀 2건 수정", 539개 중 3개 플래키로 실측)가 같은 `ConcurrencyIntegrityTest` 에서 같은 성질의 플래키를 이미 한 번 완화했다. 다만 M3 가 통합 테스트 2종의 `@MockBean` 구성을 바꿨고(오케스트레이터 → 계획 생성기) 이는 Spring **컨텍스트 캐시 키**를 바꿔 컨텍스트 생성 순서에 영향을 주므로, 잠재 결함을 **드러낼** 수는 있다(원인 제공은 아님). 근본 수정(테스트별 DB 격리 또는 정리 순서 보강)은 범위·리스크상 M3 에서 손대지 않았다 — 통합·회귀 밀스톤 M6 후보로 남긴다.

### M6 — 통합 · 복구 · 회귀 테스트

> 이 밀스톤은 **생산 코드를 추가하지 않는 것이 기본값**이었다. 다만 첫 실행에서 디스패처 경로의 실제 결함 1건이 드러나 최소 수정을 했다(아래 "발견된 결함" 참조) — 테스트를 완화해 통과시키지 않았다.

| 항목 | Status | 검증 명령 | 관측 출력 |
|------|--------|-----------|-----------|
| AC-003 통합 — 재기동 시 재추첨 없음 (DB 왕복) | PASS | `./gradlew test --tests '...ContentSeedWeekLifecycleIntegrationTest'` | `tests=4 failures=0 errors=0` — `plan_OnRestart_DoesNotRedrawExistingWeek` 가 20행의 `(id → scheduled_at\|bot_member_id)` 지문을 재기동 전후로 비교해 동일, `count()==20` |
| AC-009 (a) 통합 — 밀린 20건이 한 틱에 1건씩 | PASS | 위와 같음 | `dispatcher_ProcessesOverdueRowsOneAtATimeAcrossSuccessiveTicks` — 3틱 → 집힌 id 3건(중복 없음), `RUNNING=3` / `PENDING=17` |
| AC-007 통합 — 주 전환 취소 + 토큰 재발급 | PASS | 위와 같음 | `plan_OnWeekRollover_CancelsLastWeekIncompleteRowsWithReissuedToken` — PENDING·RUNNING 두 행 모두 `CANCELLED` + 토큰이 원본과 상이, COMPLETED 행은 불변 |
| AC-007 통합 — 취소 후 옛 토큰 저장 거부 | PASS | 위와 같음 | `completeBotPost_AfterWeekRolloverCancel_RejectsOldTokenAndPersistsNothing` — `ContentSeedClaimRejectedException`, `voteRepository.findAll()` 비어 있음 |
| AC-009 (e) 통합 — 동시 선점 시 정확히 1건 성공 | PASS | `./gradlew test --tests '...ContentSeedMultiInstanceIntegrationTest'` | `tests=3 failures=0 errors=0` — 두 스레드의 `claimPending` 영향 행이 `(1, 0)`, `attempt_count==1`(패자는 예산을 쓰지 않음) |
| AC-005 + AC-009 (e) 통합 — 같은 토큰 동시 저장에도 콘텐츠 1건 | PASS | 위와 같음 | `completeBotPost_ConcurrentCompletionsOnSameExecution_PersistsContentExactlyOnce` — 성공 1 / 실패 1, `voteRepository.findAll()` 1건, 실행 행 `COMPLETED` + `result_entity_id`가 승자 id |
| AC-005 통합 — vote UNIQUE 최후 방어선 (H2) | PASS | 위와 같음 | `voteUniqueConstraint_RejectsSecondStampOfSameExecutionId` — 두 번째 각인에 `DataIntegrityViolationException` |
| AC-016 — #351 Lost Update 비회귀 (자동 단건 경로) | PASS | `./gradlew test --tests '...ContentSeedLostUpdateNonRegressionTest'` | `tests=2 failures=0 errors=0` — 봇 투표 2건 경합 후 `totalVoteCount==2`, `optionA.voteCount==2`, `MemberVoteOption` 2행, 두 실행 행 모두 `COMPLETED` |
| AC-016 — 저장 트랜잭션의 첫 읽기가 잠금 조회 | PASS | 위와 같음 | `completeBotInteraction_FirstVoteReadInsideTransactionIsTheLockingRead` — spy 호출 순서에서 Vote 첫 조회 = `findByIdForUpdate`, VoteOption 첫 조회 = `findByVoteIdAndLabelForUpdate` |
| AC-009 락 분리 — 수동 실행 락 점유 중 디스패처 틱 수행 | PASS | `./gradlew test --tests '...ContentSeedLockSeparationIntegrationTest'` | `tests=1 failures=0 errors=0` — `contentSeedRun` 점유(동일 이름 재획득은 `Optional.empty`) 상태에서 `dispatcher.dispatch()` 가 행을 `RUNNING` 으로 선점, `shedlock` 테이블에 `contentSeedRun`·`contentSeedDispatch` 두 행이 함께 존재 |
| AC-015 (b) — 수동 REQUIRES_NEW / 자동 REQUIRED 경계 유지 | PASS | `./gradlew test --tests '...ContentSeedManualRunCompatibilityTest'` | `tests=3 failures=0 errors=0` — `saveBotPost`·`saveBotInteraction` = `REQUIRES_NEW`, `completeBotPost`·`completeBotInteraction` = `REQUIRED` |
| AC-015 (c) — `BotAccountSelector` 에폭 메서드 시그니처·동작 불변 | PASS | 위와 같음 | 두 오버로드 모두 존재(`List` 반환), 같은 주의 월/목 조회 결과 동일, 크기 `min(botsPerRun, 5)` |
| AC-005 + AC-015 — 수동 실행 결과는 실행 건 id 가 NULL | PASS | 위와 같음 | 수동 저장 3건 모두 `contentSeedExecutionId == null`, `executionRepository.count() == 0`(수동 실행이 계획 행을 만들지 않음 — #368 범위 밖) |
| AC-015 (a) — 503 / 409 / 202 응답 | PASS (기존 테스트 재실행) | `./gradlew test` | `ContentSeedAdminControllerTest` 8건 + `ContentSeedAdminSchedulerLockIntegrationTest` 2건 전부 PASS — M6 는 이 표면을 중복 단정하지 않고 재실행으로 확인했다 |
| 전체 스위트 비회귀 (2회 실측) | PASS | `./gradlew test` → `./gradlew cleanTest test` | 1회차 `BUILD SUCCESSFUL in 5m 20s` — `classes=120 tests=723 failures=0 errors=0 skipped=0`; 2회차(`cleanTest` 로 캐시 무효화) `BUILD SUCCESSFUL in 5m 23s` — `classes=120 tests=723 failures=0 errors=0 skipped=0` (M5 기준선 710 → 723, 신규 13건) |

- **발견된 결함 (생산 코드 1건, 최소 수정)** — `ContentSeedExecutionRepository` 의 `@Modifying` 상태 전이 6건에 트랜잭션 경계가 없었다. 디스패처는 자신에게 `@Transactional` 을 두지 않으므로(두면 AI 생성 시간 동안 트랜잭션이 열린 채 남는다 — D4 [HARD]) 호출 시점에 열린 트랜잭션이 없고, 첫 조건부 UPDATE 가 그대로 실패한다. 즉 **예약 건이 하나라도 있는 모든 디스패처 틱이 실패**하는 상태였다 — 자동 디스패치 경로 전체가 동작하지 않았다. M2 의 `ContentSeedDispatcherTest` 는 리포지토리를 목으로 대체하므로 이 결함을 볼 수 없었다.
  - RED (수정 전, 실제 리포지토리로 교체한 첫 실행):
    ```
    13 tests completed, 3 failed
    ContentSeedLockSeparationIntegrationTest > 수동 실행 락을 점유한 동안에도 디스패처 틱이 돌아 밀린 건을 처리한다 (AC-009 락 분리) FAILED
        org.springframework.dao.InvalidDataAccessApiUsageException: No EntityManager with actual transaction available
        for current thread - cannot reliably process 'flush' call
        at jdk.proxy3.$Proxy238.claimPending(Unknown Source)
        at ContentSeedDispatcher.claimNext(ContentSeedDispatcher.java:99)
        at ContentSeedDispatcher.dispatchOnce(ContentSeedDispatcher.java:71)
        Caused by: jakarta.persistence.TransactionRequiredException
    ContentSeedWeekLifecycleIntegrationTest > 밀린 건이 20건이어도 디스패처는 한 틱에 1건씩만 집는다 (AC-009 a 통합) FAILED
        (동일 예외, ContentSeedDispatcher.claimNext:99)
    ContentSeedManualRunCompatibilityTest > [HARD] 수동 배치 진입점은 REQUIRES_NEW … FAILED
        java.lang.AssertionError: ContentSeedPersistenceService 에 saveBotPost 메서드가 없습니다.
        (테스트 측 리플렉션 버그 — getDeclaredMethod 를 인자 타입 없이 호출)
    ```
  - 수정: 6개 전이 메서드에 `@Transactional`(기본 REQUIRED)을 붙였다. 전이 1건이 한 문장 너비의 트랜잭션으로 그 자리에서 열리고 닫히므로 **선점이 생성 시작 전에 커밋되어** 다른 인스턴스에게 보이고, 호출자가 이미 트랜잭션을 들고 있으면(계획 생성기의 취소, 저장 트랜잭션의 `completeClaimed`) 그 트랜잭션에 참여해 원자성이 유지된다. `dispatchOnce` 에 경계를 두는 쪽은 D4 [HARD] 위반이라 택하지 않았고, `completeClaimed` 를 `REQUIRES_NEW` 로 바꾸면 AC-008 양방향 원자성이 깨지므로 REQUIRED 를 유지했다.
  - GREEN (수정 후): 신규 5개 클래스 13건 전부 PASS (`4 / 3 / 2 / 1 / 3`), 전체 스위트 `723 tests failures=0`.
- 설계 메모 — 두 방어선의 역할 분담: 선점 토큰 가드(M2)는 "토큰이 달라진" 경합(재선점·취소)을 거르고, **같은 토큰을 든 두 작업자**는 토큰으로 구별할 수 없으므로 그 중복 저장을 막는 것은 DB UNIQUE 제약(M1)이다. `completeBotPost_ConcurrentCompletionsOnSameExecution…` 의 패자는 스레드 순서에 따라 UNIQUE 위반 또는 완료 전이 가드 중 어느 쪽에 먼저 닿을지 달라지므로 두 예외를 모두 허용하되, "콘텐츠 1건" 불변식은 단정한다.
- 설계 메모 — 잠금 조회 순서를 구조로 못 박은 이유: 잠금 없는 선행 조회가 끼어들면 옛 카운트가 영속성 컨텍스트에 캐시되어 이후 `findByIdForUpdate` 가 DB 락만 잡은 채 캐시된 엔티티를 돌려주고, 락을 기다린 뒤에도 Lost Update 가 남는다. 이 결함은 스레드 타이밍에 따라 카운트 단정에서 **간헐적으로만** 드러나므로 호출 순서로 따로 단정했다.
- 미검증(Gap):
  - **테스트 서버 수동 확인 1건 (acceptance.md Definition of Done 마지막 항목)** — "주간 계획 생성 → 디스패처 1건 처리 → 중복 방지"를 실제 Claude API 키가 있는 스테이징에서 1회 이상 사람이 확인하는 항목이다. 자동화 대상이 아니며(실 서버·실 API 호출 필요) 머지 후 운영자 작업으로 남는다. **특히 위에서 수정한 디스패처 트랜잭션 결함은 이 수동 확인이 반드시 통과해야 하는 지점이다** — 통합 테스트는 H2 위에서 통과했지만 MySQL 운영 환경의 동작은 측정하지 않았다.
  - 실 Claude API 호출은 어떤 M6 테스트도 하지 않는다 — 생성 단계는 전부 스텁·목으로 대체했다. 검증 대상은 선점·트랜잭션·락 회계다.
  - `@Scheduled` cron 의 실제 시각 발화(월 04:00 / 1분 간격)는 측정하지 않았다. 락 분리 테스트는 cron 을 먼 미래로 바꿔 자동 발화를 끄고 `dispatch()` 를 직접 호출했다.
  - 다중 인스턴스 경합은 **같은 JVM 의 두 스레드**로 재현했다 — 실제 복수 프로세스/복수 노드 경합은 측정하지 않았다. 조건부 UPDATE 의 영향 행 수 판정은 DB 수준 성질이므로 스레드 재현으로 충분하다고 보았으나, 프로세스 간 ShedLock 동작까지 포함한 검증은 범위 밖이다.
  - **M4·M5 의 §E.2 실행 증거가 비어 있다** — 커밋 `cfe5550`(M4)·`da645a4`(M5)는 §E.2 에 증거 표를 남기지 않았다. M6 이 그 증거를 대신 작성하면 관측하지 않은 실행을 귀속하는 것이 되므로 채우지 않았다. sync 단계에서 해당 밀스톤 담당이 보완하거나, 비어 있는 상태를 명시적 Gap 으로 받아들일지 결정이 필요하다.
  - M3 가 §E.2 에 남긴 **전체 스위트 간헐 실패**(공유 H2 인스턴스 + 클래스별 `deleteAllInBatch()` 정리 순서 의존)는 M6 에서도 근본 수정하지 않았다 — 테스트 DB 격리 구조를 바꾸는 작업이고, M6 의 통합·회귀 범위를 넘는다. **M6 의 2회 실측에서는 그 간헐 실패가 재현되지 않았다**(1회차·2회차 모두 `723 tests failures=0`). M3 가 지목한 5개 클래스(`ConcurrencyIntegrityTest`, `ContentSeedCandidateQueryServiceTest`, `ContentSeedAutomaticPersistenceTest`, `ContentSeedPersistenceServiceTest`, `AnalyticsServiceImplTest`) 모두 두 번 다 그린이었다. 다만 **2회 그린이 취약성의 부재를 증명하지는 않는다** — 실패가 간헐적이라는 성질 자체가 성공 관측으로 반박되지 않으므로, 이 항목은 "재현되지 않음"으로만 기록하고 해소로 보지 않는다.

## §E.3 Run-phase Audit-Ready Signal

```yaml
run_complete_at: 2026-12-01
run_status: audit-ready          # "감사 받을 준비가 됐다"는 선언이며 "감사를 통과했다"가 아니다. 미검증 항목은 아래 run_gaps 에 전부 열거한다
run_commit_sha: a695e5c          # run-phase 최종 커밋(M6)
run_branch: feat/#361-weekly-random-post-bot-author-diversity
run_pushed: false                # 로컬 커밋만 — 푸시는 PR 단계(manager-git) 몫

m1_to_mN_commit_strategy: 밀스톤당 커밋 1개 이상, Conventional Commits. M3 만 구현 커밋 + §E.2 증거 기록 커밋 2개
run_phase_commits:
  M1: 50f69ea  # feat — 실행 계획 스키마와 중복 저장 최후 방어선
  M2: c62a979  # feat — 선점 토큰 가드와 디스패처
  M3: 8d4e71c  # feat — 주간 계획 생성기와 봇 배정
  M3_docs: b608e8b  # docs — §E.2 실행 증거 기록 + 전체 스위트 간헐 실패 관측 정정
  M4: cfe5550  # feat — 단건 생성 경로와 논쟁적 플래그, 트렌드 상한
  M5: da645a4  # feat — 중복 방지 보강
  M6: a695e5c  # fix — 디스패처 상태 전이 트랜잭션 경계 + 통합·복구·회귀 테스트
total_run_phase_files: 50        # `git diff --name-only 50f69ea^..HEAD -- src` → 50 (4809 insertions, 64 deletions)

test_suite:
  command: "./gradlew test" (1회차) → "./gradlew cleanTest test" (2회차, 캐시 무효화)
  result: classes=120 tests=723 failures=0 errors=0 skipped=0  # 2회 독립 실행 모두 동일
  baseline_delta: M5 기준선 710 → 723 (M6 신규 13건)

ac_total: 16
ac_fail_count: 0
ac_pass_count: 16
ac_pass_attributed: 12           # §E.2 에 검증 명령 + 관측 출력이 기록된 AC — AC-001~AC-010, AC-015, AC-016
ac_pass_suite_green_only: 4      # AC-011·AC-012·AC-013·AC-014 — 담당 테스트 클래스는 그린(아래 측정)이나 §E.2 의 AC↔테스트 귀속 표가 없다
m4_m5_class_measurement:         # 귀속 표 공백을 메우기 위해 M6 가 직접 재실행한 결과(클래스 수준, AC 매핑은 아님)
  ContentSeedSingleItemGeneratorTest: tests=18 failures=0
  ClaudeContentGeneratorTest: tests=19 failures=0
  ContentQualityGateTest: tests=24 failures=0
  SemanticDuplicateGuardTest: tests=5 failures=0
  ContentSeedPropertiesTest: tests=8 failures=0

preserve_list_post_run_count: 0 위반
  # plan.md §A D4/D7 의 PRESERVE 대상이 모두 보존됐다: `saveBotPost`/`saveBotInteraction` 의 REQUIRES_NEW
  # (M6 `ContentSeedManualRunCompatibilityTest` 가 리플렉션으로 단정), `BotAccountSelector` 기존 에폭 메서드 2종
  # (동일 테스트 + M3 §E.2 의 `git diff` 삭제 라인 0), `ContentSeedRunner`/`ContentSeedOrchestrator.run()`
  # (M3 §E.2 의 `git diff --numstat` 변경 0). M6 은 이 중 어느 것도 수정하지 않았다

l44_pre_commit_fetch: NOT PERFORMED   # M6 커밋 전에 `git fetch origin main` 을 돌리지 않았다 — 절차 누락으로 기록한다
l44_post_commit_fetch: "git fetch origin main && git rev-list --count --left-right origin/main...HEAD" → `0  10`
  # 로컬이 10 커밋 앞서고 뒤처진 커밋 0 — 병행 세션 경합 없음. 사후 확인이므로 커밋 시점의 상태는 아니다

new_warnings_or_lints_introduced: 1건 관측 (테스트 전용, 기준선 대비는 미측정)
  observed: "Note: .../ContentSeedLostUpdateNonRegressionTest.java uses unchecked or unsafe operations."
  caveat: 증분 컴파일(신규 테스트 5개 파일만 재컴파일)에서 이 파일이 지목됐다. 전체 재컴파일(`--rerun-tasks`)은
    "Some input files use unchecked or unsafe operations." 로 집계만 남기므로, **M6 이전 기준선의 unchecked 경고
    건수를 측정하지 않았다** — 따라서 "0 → 1 증가"라고 단정하지 않는다. 컴파일 오류 0, 테스트 실패 0
cross_platform_build: N/A — Java 17 / Gradle 단일 JVM 타깃 프로젝트로, GOOS 류 교차 컴파일 개념이 없다
coverage_measured: NO — 본 저장소에 jacoco 등 커버리지 플러그인이 설정돼 있지 않다(`build.gradle` 확인). 85% 임계는 측정 불가
lint_measured: NO — checkstyle/spotless/pmd/sonar 모두 미설정. 커밋 시 ast-grep pre-commit 훅은
  `sg` CLI 부재로 스킵됐다("ast-grep scan skipped: the sg CLI was not found, so no rules ran")
```

- **run-phase 중 발견·수정한 생산 결함 1건 (감사자 주목 지점)**: M6 첫 실행에서 `ContentSeedExecutionRepository` 의 `@Modifying` 상태 전이 6건에 트랜잭션 경계가 없어 **예약 건이 하나라도 있는 모든 디스패처 틱이 `TransactionRequiredException` 으로 실패**하는 상태가 드러났다 — 자동 디스패치 경로 전체가 동작하지 않았다. M2~M5 는 이 결함을 안고 "통과" 상태였고(단위 테스트가 리포지토리를 목으로 대체), M6 의 실제 DB 통합 테스트가 처음 드러냈다. 수정 내용과 RED 증거는 §E.2 M6 섹션 참조. **감사 시 이 결함이 왜 M2 단위 검증을 통과했는지(목 대체의 사각)가 가장 들여다볼 만한 지점이다.**
- **run_gaps (감사 전 알려 두는 미검증 항목)**:
  1. **테스트 서버 수동 확인 1건** — acceptance.md Definition of Done 마지막 항목. 실 서버 + 실 Claude API 키 필요로 자동화 범위 밖이며 머지 후 운영자 작업이다. 위 디스패처 결함 수정 때문에 중요도가 올라갔다 — 통합 테스트는 H2 에서 통과했고 **MySQL 운영 환경 동작은 측정하지 않았다**.
  2. **M4·M5 의 §E.2 실행 증거 표 부재** — 커밋 `cfe5550`·`da645a4` 가 증거 표를 남기지 않았다. M6 이 클래스 수준 재실행으로 그린임은 확인했으나(위 `m4_m5_class_measurement`), AC-011~AC-014 ↔ 테스트 귀속은 그 밀스톤 담당의 관측이므로 M6 이 대신 작성하지 않았다 — 관측하지 않은 실행을 귀속하는 것이 되기 때문이다.
  3. **커버리지·린트 미측정** — 도구 자체가 미설정이라 TRUST 5 의 Tested(85%) / Unified 게이트를 수치로 단정할 수 없다. 이 저장소의 구조적 공백이며 본 SPEC 범위 밖이다.
  4. **전체 스위트 간헐 실패(M3 관측)** — M6 2회 실측에서는 재현되지 않았으나, 간헐적이라는 성질상 2회 그린이 부재의 증거는 아니다. 근본 원인(공유 H2 인스턴스 + 클래스별 `deleteAllInBatch()` 순서 의존)은 손대지 않았다.
  5. **실 Claude API 호출 0건** — run-phase 전 구간에서 생성 단계는 스텁·목으로 대체했다.
  6. **다중 인스턴스 경합은 같은 JVM 두 스레드로 재현** — 복수 프로세스/노드 경합과 프로세스 간 ShedLock 동작은 측정하지 않았다.
- **절차 관측 — 이 신호가 sync 종결보다 늦게 기입됐다**: `§E.4` 의 sync 종결(`65cf6ad`, `implemented → completed` 3-phase close)과 SHA 백필(`97e7911`)이 이 `§E.3` 선언보다 **먼저** 커밋됐다. 즉 sync-audit 은 run-phase audit-ready 신호가 비어 있는 상태에서 돌았다. 소유권 경계(§E.3 = run 단계, §E.4 = sync 단계) 자체는 지켜졌으나 순서가 역전됐으므로, 감사자는 이 신호를 **사후 기입**으로 읽어야 한다 — 위 수치는 모두 기입 시점(2026-12-01)에 실측했고 run-phase 커밋 트리(`a695e5c`)는 그대로다.

## §E.4 Sync-phase Audit-Ready Signal

```yaml
sync_complete_at: 2026-12-01
sync_commit_sha: 65cf6ad
sync_status: complete
b12_self_test_a_changelog_duplicate_grep: N/A — CHANGELOG.md 부재(아래 CHANGELOG 결정 참조). 방출 대상이 없어 중복 검사 자체가 성립하지 않음
b12_self_test_b_ac_count_match: PASS — acceptance.md 16건, 두 패턴 교차 검증 일치
  pattern_a: "grep -c '^\\*\\*AC-' acceptance.md" → 16
  pattern_b: "grep -oE 'AC-([A-Z0-9]+-)*[0-9]+' acceptance.md | sort -u | wc -l" → 16
  tokens: AC-001 ~ AC-016 (결번·중복 없음)
b12_self_test_c_file_path_verification: PASS — 동기화 문서가 지목한 구현 파일 11개 전부 `ls` 실존 확인
changelog_entry_position: none — 본 저장소에 CHANGELOG 관례가 없어 생성하지 않음
frontmatter_status_transitions:
  spec_md: "in-progress → completed (updated: 2026-11-30 → 2026-12-01)"
  plan_md: n/a — frontmatter 없음(본문 문서)
  acceptance_md: n/a — frontmatter 없음(본문 문서)
  progress_md: n/a — frontmatter 없음(섹션 문서)
  note: 단일 sync 커밋이 `implemented → completed` 종결 전이를 함께 싣는다(3-phase close). 별도 Mx chore 커밋 없음
mx_tag_validation: 후보 식별 완료, 적용 보류 — 아래 "MX 태그" 참조
```

### CHANGELOG 결정 — 생성하지 않음

본 저장소에는 CHANGELOG 관례가 **존재하지 않는다**. 관측 근거 네 가지:

| 확인 항목 | 명령 | 관측 결과 |
|-----------|------|-----------|
| 루트 CHANGELOG 파일 | `find . -maxdepth 3 -iname '*changelog*' -not -path './.git/*'` | `./.moai/evolution/changelog.md` 1건뿐 — MoAI 하네스 내부 파일이며 추적 대상도 아님 |
| 릴리스 태그 | `git tag \| wc -l` | `0` — 버전 태그 기반 릴리스 관례 없음 |
| 릴리스 노트·PR 템플릿 | `git ls-files .github` | 워크플로 3건만(`deploy-dev.yml` / `deploy-prod.yml` / `deploy.yml.backup`) — 릴리스 노트나 PR 템플릿 없음 |
| 추적 중인 문서 전체 | `git ls-files '*.md'` | `README.md` + SPEC 산출물 + `docs/superpowers/*` 단발 설계 문서 2건. 변경 이력 문서는 없음 |

선행 SPEC(`SPEC-CONTENT-323`)도 CHANGELOG를 만들지 않았다. 따라서 본 SPEC만을 위해 새 관례를 발명하지 않는다 — 변경 이력은 Conventional Commits 커밋 메시지와 본 SPEC 산출물이 담당한다. 관례를 도입할지는 저장소 차원의 결정이므로 sync 단계에서 단독으로 정할 사안이 아니다.

### README 갱신 — 변경함

`README.md` 의 "🤖 콘텐츠 자동 생성(봇 시드) 운영 가이드" 섹션을 확장했다(구조·톤 유지, 재구성 없음). 운영자가 알아야 바뀌는 사실이 실제로 생겼기 때문이다:

- 자동 실행이 "월요일 04:00 일괄 생성"에서 **"계획 생성 + 1분 간격 디스패처 1건씩"** 2단계로 바뀌었다 — 운영자가 보는 동작 자체가 달라진다.
- 신규 설정 4건이 생겼다: `content-seed.dispatch-cron`, `content-seed.dispatch-lock-at-most-for`, `content-seed.trend-posts-per-week`, `content-seed.semantic-duplicate-check-enabled`. 뒤 두 건은 비용·품질 트레이드오프를 운영자가 조절하는 손잡이다.
- 락이 두 개로 분리됐다(`contentSeedRun` / `contentSeedDispatch`) — 장애 대응 시 알아야 하는 사실이다.
- `bots-per-run` / `posts-per-bot` / `interactions-per-bot` 의 의미가 **관리자 수동 실행 전용**으로 좁아졌다. plan.md §D "설정값 정리" 가 명시적으로 요구한 문서화다.
- 운영 상태 조회용 `content_seed_execution` 테이블 쿼리를 추가했다.

### M4·M5 §E.2 실행 증거 공백 — 문서화 공백으로 수용

M6 이 §E.2 Gap 에서 결정을 요청한 항목("sync 단계에서 보완하거나 명시적 Gap 으로 수용할지")에 대한 결정을 여기 기록한다.

**결정: 명시적 문서화 공백으로 수용하고, §E.2 증거 표를 소급 작성하지 않는다.**

- `cfe5550`(M4)·`da645a4`(M5) 두 커밋은 §E.2 에 자신의 증거 표를 남기지 않았다. M4·M5 의 §E.2 하위 섹션은 **아예 존재하지 않는다**(비어 있는 것이 아니라 부재).
- sync 단계가 그 표를 대신 작성하면 **관측하지 않은 실행을 해당 밀스톤 커밋에 귀속**하는 것이 되므로 작성하지 않는다. 당시 오케스트레이터가 M4·M5 의 핵심 주장을 독립 검증(git diff·grep)했으나 그 검증은 본 세션의 오케스트레이션 이력에만 있고 progress.md §E.2 구조로 전사되지 않았다.
- **정확성 공백이 아니라 문서화 공백이다**: M4(단건 생성 경로·논쟁적 플래그·트렌드 상한)와 M5(선택지 조합 비교·의미상 중복 가드)의 동작은 M6 의 통합 테스트가 독립적으로 재검증했고, 그 증거는 §E.2 M6 표에 기록되어 있다. 전체 스위트 723건 그린(2회 실측)도 M4·M5 산출물을 포함한다.
- 해소 경로: M4·M5 의 §E.2 증거가 필요하면 해당 밀스톤을 담당한 주체가 실행을 재측정해 작성해야 한다 — sync 단계의 소급 작성은 귀속 위반이다.

### §E.3 Run-phase Audit-Ready Signal — 사후 기입으로 해소

`§E.3` 은 manager-develop 이 커밋 `5764bcb` 로 채웠다. sync 단계는 이 섹션의 소유자가 아니므로(§E.3 = run 단계) 직접 채우지 않고 잔여 항목으로 보고했고, 그 보고를 받아 소유자가 기입했다.

**순서 역전이 있었음을 함께 명시한다**: `§E.4` 의 sync 종결(`65cf6ad`, `implemented → completed` 3-phase close)과 SHA 백필(`97e7911`)이 `§E.3` 기입(`5764bcb`)보다 **먼저** 커밋됐다. 즉 sync 종결 시점에 run-phase audit-ready 신호는 비어 있었다. 소유권 경계 자체는 양쪽 모두 지켜졌으나 순서가 역전됐으므로, 감사자는 `§E.3` 을 **사후 기입**으로 읽어야 한다. 같은 관측이 `§E.3` 본문 말미("절차 관측 — 이 신호가 sync 종결보다 늦게 기입됐다")에도 소유자 손으로 기록되어 있다.

### MX 태그 — 후보 식별 완료, 적용 보류

본 저장소의 `@MX:` 태그 사용 현황은 **전체 `src/` 중 1개 파일**(`ContentSeedOrchestrator.java` 의 선행 `@MX:DEBT` 1건 + 하위 라인)뿐이다. 즉 MX 태그는 이 저장소에서 광범위하게 채택된 관례가 아니다.

sync 단계는 `src/` 파일을 수정하지 않는다는 위임 제약에 따라 태그를 **적용하지 않고 후보만 식별**했다. 적용 여부는 오케스트레이터 결정 사항이다.

| 후보 | 위치 | 근거 |
|------|------|------|
| `@MX:ANCHOR` | `ContentSeedPersistenceService.completeBotPost` / `completeBotInteraction` | 선점 토큰 + `status='RUNNING'` 가드와 콘텐츠 저장의 양방향 원자성이 불변식(AC-006·AC-007·AC-008). 이 경계가 깨지면 중복 게시·취소 행 되살림이 조용히 발생 |
| `@MX:ANCHOR` | `ContentSeedPersistenceService` 의 추출된 내부 저장 메서드 | plan.md D4 [HARD] — 이 메서드에 `@Transactional` 을 붙이면 자기호출이 프록시를 우회해 애노테이션이 조용히 무시된다. 코드만 보고는 알 수 없는 제약 |
| `@MX:ANCHOR` | `ContentSeedDispatcher.LOCK_NAME` / `CLAIM_TIMEOUT` | 락 이름이 `ContentSeedScheduler.LOCK_NAME` 과 달라야 하고(D5), `CLAIM_TIMEOUT` 은 ShedLock `lockAtMostFor` 와 같은 크기여야 한다 — 한쪽만 바꾸면 선점 공백이 생긴다 |
| `@MX:WARN` | `ContentSeedExecutionRepository` 의 `@Modifying` 상태 전이 6건 | M6 에서 실제 결함이 드러난 지점 — `@Transactional` 이 빠지면 모든 디스패처 틱이 실패한다. 애노테이션 누락이 컴파일·단위 테스트(목)로 드러나지 않음 |
| `@MX:DEBT` 부재 확인 | — | M2 가 임시로 둔 `ContentSeedSingleItemRunnerPlaceholder` 는 M4 에서 **제거되었다**(`grep -rn 'Placeholder' src/` → 출력 없음). 매달린 DEBT 마커 없음 |

### 미검증(Gap) — sync 단계

- 본 sync 단계는 테스트·빌드를 **재실행하지 않았다**. 문서 전용 변경이므로 코드 동작에 영향이 없고, 최신 측정은 M6 의 2회 실측(`723 tests failures=0`, HEAD `a695e5c`)이다. 본 커밋은 `README.md` / `progress.md` / `spec.md` 프론트매터만 바꾸므로 그 기준선을 그대로 인용한다.
- `sync_commit_sha` 는 자기 참조 불가(커밋이 자신의 해시를 알 수 없음)로 sync 커밋 자체에는 `pending-backfill-sync` 자리표시자를 썼고, 이 후속 커밋에서 실제 SHA `65cf6ad` 로 백필했다. 따라서 sync 단계의 커밋은 2개다 — `65cf6ad`(문서 + 프론트매터 종결 전이)와 본 백필 커밋.
- README 에 기록한 설정 기본값은 `ContentSeedProperties.java` 와 `@Scheduled`·`@SchedulerLock` 애노테이션의 플레이스홀더 기본값을 **읽어서** 적은 것이다. 실행 중 애플리케이션에서 해석된 실효값을 측정하지는 않았다.
- acceptance.md Definition of Done 의 마지막 항목(테스트 서버 수동 확인)은 **여전히 미완**이다 — 실 서버·실 Claude API 키가 필요하며 자동화 대상이 아니다. M6 가 지적한 대로 디스패처 트랜잭션 결함이 MySQL 운영 환경에서 통과하는지는 이 수동 확인이 반드시 거쳐야 하는 지점이다.
- README 의 "운영 DB 중복 데이터 점검 쿼리" 섹션 서두("현재 프로젝트에는 별도 migration 도구가 없으므로")는 Flyway 마이그레이션 V1~V19 가 존재하므로 **사실과 다르다**. 본 SPEC 이전부터 있던 기존 드리프트이며 본 SPEC 범위 밖이라 수정하지 않았다 — 별도 정리 대상으로 보고한다.
