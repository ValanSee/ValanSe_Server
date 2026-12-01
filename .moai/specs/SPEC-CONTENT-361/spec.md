---
id: SPEC-CONTENT-361
title: "자동 리젠 게시물 주간 랜덤 게시 및 봇 작성자 분산"
version: "0.1.0"
status: in-progress
created: 2026-11-30
updated: 2026-12-01
author: solbin
priority: P1
phase: "v1.2.0 target"
module: "src/main/java/com/valanse/valanse/service/ContentSeedService"
lifecycle: spec-anchored
tags: "content-seed, weekly-schedule, bot-author-distribution, shedlock, fencing-token, github-361"
tier: M
issue_number: 361
---

## HISTORY

| Date | Change | Author |
|------|--------|--------|
| 2026-11-30 | GitHub Issue #361 본문 + 사용자 설계 논의에서 확정된 12개 설계 결정을 반영해 초안 작성 | manager-spec |
| 2026-11-30 | plan.md §A D11 열린 결정 해소 — 의미상 중복 AI 체크를 범위에 **포함**하고 완화책(설정 플래그 + 실패/타임아웃 fail-open)을 채택(사용자 확정, 오케스트레이터 전달). 이에 맞춰 §6 Constraints의 조건절("추가 AI 호출을 쓰는 경우")을 단정형으로 교정 | manager-spec |
| 2026-11-30 | plan-audit iteration 1 FAIL(0.58) 지적 반영 — critical 5건(취소 행 토큰 되살림 가드, #351 Lost Update 비회귀 명문화, D4 트랜잭션 경계 확정, 디스패처 전용 락 분리, #323 상태 사실 정정) + major 2건(취소 소유자 이원화, 문서 레이어 보수). REQ-003/008/009 보강, §6 Constraints 2항 추가, 비canonical `related_specs` 제거(산문으로 이동) | manager-spec |

### Tier 분류 메모 (artifact set)

본 SPEC은 `tier: M`(3-artifact: spec.md + plan.md + acceptance.md)으로 분류했다. 영향 파일 수가 Tier M 상한(15개)에 근접하거나 소폭 넘을 가능성이 있으나, 오케스트레이터 위임에서 3-artifact 세트를 명시했으므로 별도 `design.md` / `research.md`를 만들지 않고 **설계 결정 12건을 plan.md §A 안에 인라인으로 수용**한다. 요구사항 16건(REQ-001~016)·AC 16건(AC-001~016)으로 Tier M 상한(각 16건)을 넘지 않는다.

## 1. Goal

주간 자동 콘텐츠 리젠이 매주 월요일 04:00에 한꺼번에 실행되어 (1) 생성된 글·댓글이 짧은 시간에 몰려 올라오고, (2) 11/23 게시물에서는 활성 봇 5명 중 2명만 작성에 참여하며 댓글 작성자도 두 봇이 번갈아 등장하는 문제가 확인되었다. **게시 시각과 작성자를 모두 자연스럽게 분산**하고, 그 과정에서 재시작·다중 인스턴스에서도 예약이 유실되거나 같은 실행 건이 중복 저장되지 않도록 한다.

## 2. Background

- 원 이슈 #265가 `ContentSeedService` 전체(주간 게시글/댓글 자동 생성 스케줄러)를 만들었다.
- 이슈 #323(SPEC-CONTENT-323, 2026-11-30 기준 `status: in-progress` — M1~M4 구현·푸시 완료, 테스트 서버 수동 확인(AC-026) 미완)은 봇 페르소나·닉네임 다양화와 **한 실행 안에서의** 작성자 교차 배정을 다뤘다. 본 SPEC은 그 위에 **실행 자체의 시간적 분산**을 쌓는다. 두 SPEC은 기능적으로 독립적이며(이슈 #361 원문에도 "별개"로 명시), 본 SPEC의 어떤 요구사항도 #323의 종료를 전제하지 않으므로 `depends_on`을 선언하지 않는다 — #323이 건드린 `BotAccountSelector` / `ClaudeContentGenerator`를 본 SPEC도 수정하므로, 의존이 아니라 **동일 파일 편집 충돌**만 주의하면 된다.
- 이슈 #337의 "준비 완료 후 2시간 이내 게시" 및 "활성 봇 5명 중 3명만 선택" 방향은 본 SPEC의 요구(주 단위 무작위 분산 + 5명 전원 참여)로 **대체·흡수**된다.

### Current State (코드 근거)

- 실행 트리거: `ContentSeedScheduler.java:21-26` — `@Scheduled(cron = "0 0 4 * * MON", zone = "Asia/Seoul")` + `@SchedulerLock(name = "contentSeedRun", lockAtMostFor = PT2H)`. 한 번의 cron 발화가 그 주의 모든 콘텐츠를 생성한다.
- 배치 오케스트레이션: `ContentSeedOrchestrator.java:61-93` — `run()`이 (a) 봇 선정 → (b) **모든 봇의 게시글 생성** → (c) **모든 봇의 상호작용 생성** 순서로 한 번에 수행한다. `runCommentsOnly()`(84행)는 (c)만 공유한다.
- 수량 설정: `ContentSeedProperties.java:35-41` — `botsPerRun = 2`(기본), `postsPerBot = 3`, `interactionsPerBot = 5`. 즉 현재 기본값은 "2명 × 3글 = 6글, 2명 × 5댓글 = 10댓글"이며, 이슈가 지적한 "5명 중 2명만 참여"의 직접 원인이다.
- 봇 선정: `BotAccountSelector.java:52-77` — 에폭 기반 결정적 셔플로 `botsPerRun`명을 고른다. 같은 주 재호출 시 동일 결과를 보장하고 관리자 수동 실행도 이 메서드를 공유한다.
- 저장 트랜잭션: `ContentSeedPersistenceService.java:39-65` — `saveBotPost` / `saveBotInteraction` 모두 `@Transactional(propagation = REQUIRES_NEW)`. 클래스 주석(21-25행)에 "여러 건을 순서대로 저장하다가 뒤쪽에서 실패해도 앞서 커밋된 항목은 유지"라는 **배치 전제**가 명시돼 있다.
- 프롬프트: `ClaudeContentGenerator.java:91-92` — `"{count}개 중 마지막 1개는 \"논쟁적이지만 안전한 일상 주제\""` 규칙이 **묶음(count) 전제**로 작성돼 있어, count=1 단건 생성에서는 매 실행이 논쟁적 주제가 된다.
- 중복 방지: `ContentQualityGate.java:36-49` — `normalizeTitle` + `isDuplicateTitle`로 **정규화 제목 완전 일치**만 검사한다. 선택지 조합 비교나 의미상 중복 판별은 없다.
- 트렌드 키워드: `ContentSeedOrchestrator.java:67` — `keywordSelector.selectForPrompt()`를 실행 시작 시 **한 번만** 호출해 모든 봇이 공유하고, `splitKeywordGroups`(209행)로 묶음을 나눈다. 주당 트렌드 글 상한은 `keywordProperties.getPrompt().getMaxPostsPerRun()`에 암묵적으로 의존한다.
- 관리자 수동 실행: `ContentSeedAdminController.java:64-83` — `/admin/content-seed/run`, `/admin/content-seed/comments/run`이 `ContentSeedRunner.runAndNotify` / `runCommentsOnlyAndNotify`를 비동기로 호출하며, 스케줄러와 **같은 이름의 ShedLock 락**을 직접 획득한다.
- 마이그레이션: `src/main/resources/db/migration/` 에 V1~V18 존재. 다음 번호는 **V19**.

## 3. Scope-in

- 주간 실행 계획(게시글 5건 + 댓글 15건)을 DB에 영속화하고, 각 실행 시각에 **한 건씩** 생성·저장하는 구조로 전환
- 게시글 5건을 그 주의 서로 다른 날짜·시각에, 댓글 15건을 주중에 무작위로 분산
- 게시글 작성자를 활성 봇 5명에게 각 1건, 댓글 작성자를 각 3건 배정하고 순서를 섞음
- 트렌드 기반 게시글의 주간 상한을 설정 가능하게 하고(기본 2건), 키워드는 실행 시점 최신 수집 데이터에서 선택
- 중복 방지 강화: 생성 전 참고 + 저장 전 정규화 제목·A/B 순서 무시 선택지 조합 검사 + 의미상 중복 거절
- 재시작·다중 인스턴스에서의 예약 복구와 중복 저장 방지(선점 토큰 + DB UNIQUE 최후 방어선)
- 생성 실패 재시도(최초 1회 + 최대 2회)와 밀린 건의 순차 처리, 지난 주차 미완료 건 취소
- 단건 생성 전환에 맞춘 "논쟁적 주제" 프롬프트 규칙의 주간 단위 재배치

## 4. Out of Scope

### Out of Scope — 관리자 수동 실행과 주간 계획의 수량 상호작용 (#368)

- 관리자 수동 전체 실행이 그 주의 주간 계획 수량을 소진하는지(차감되는지) 여부는 **이슈 #368**에서 다루며 본 SPEC의 범위가 아니다. 본 SPEC은 수동 실행이 주간 계획과 **독립적으로 기존 즉시 실행 동작을 유지**하는 것까지만 보장한다.

### Out of Scope — 봇 페르소나·닉네임 다양화

- 닉네임·페르소나 다양화는 이슈 #323(SPEC-CONTENT-323, `status: in-progress`)의 범위이며 본 SPEC에서 다시 다루지 않는다. #323의 잔여 항목(테스트 서버 수동 확인)은 본 SPEC의 완료 조건이 아니다.

### Out of Scope — 기존 에폭 기반 봇 선정 알고리즘 변경

- `BotAccountSelector`의 기존 에폭 기반 공정 선택 메서드는 관리자 수동 실행이 공유하므로 **변경·삭제하지 않는다**. 본 SPEC은 자동 주간 계획용 신규 배정 메서드를 **추가**할 뿐, 기존 알고리즘의 공정성 개선은 범위 밖이다.

### Out of Scope — 봇 수가 5명이 아닐 때의 완전 공정 배분

- 활성 봇 수가 5명이 아닌 경우의 배분은 "가능한 한 균형 있게"까지만 요구하며, 수학적으로 최적인 공정성 알고리즘 설계는 범위 밖이다(과설계 방지).

### Out of Scope — 게시 시각의 정확성 보장

- 실제 게시(저장) 시각은 AI 생성 소요 시간만큼 예약 시각보다 늦어질 수 있다. 예약 시각과 실제 저장 시각의 오차를 특정 임계값 이내로 보장하는 것은 범위 밖이다.

## 5. Requirements (GEARS)

> `<subject>` 표기: `ContentSeedWeeklyPlanner`(주간 계획 생성기), `ContentSeedExecutionDispatcher`(디스패처), `ContentSeedExecution`(실행 행 엔티티), `BotAccountSelector`, `ContentSeedOrchestrator`, `ClaudeContentGenerator`, `ContentQualityGate`, `ContentSeedPersistenceService`, `SearchKeywordSelector`, `ContentSeedProperties`를 가리킨다. 클래스명은 구현 단계에서 확정되는 예시이며, 요구사항의 구속 대상은 **역할**이다.

### 실행 계획 (Plan)

- **REQ-001 (Event-driven)**: When 주간 계획 생성기가 매주 월요일 04:00(Asia/Seoul)에 기동하면, 그 주의 게시글 5건과 댓글 15건에 대한 실행 계획 — 주차 기준일·유형(게시글/댓글)·예약 실행 시각·담당 봇·상태·시도 횟수를 보유한 **DB 영속 실행 건(execution row)** — 만 저장하고 **콘텐츠를 미리 생성하지 않는다**.
- **REQ-002 (Event-driven)**: When 그 주의 계획이 이미 존재하는 상태에서 주간 계획 생성기가 다시 기동하면(서버 재시작·중복 발화 포함), 기존 실행 시각·담당 봇을 **재추첨하지 않는다**.
- **REQ-003 (Ubiquitous)**: 게시글 5건의 예약 실행 시각은 그 주 안에서 **서로 다른 날짜**에 배치되고, 댓글 15건은 주중에 무작위로 분산되며, 게시글과 댓글은 하나의 실행 건으로 묶이지 않는다. 모든 예약 실행 시각은 **계획 생성 시각보다 미래**여야 한다 — 그 주의 시작(월요일 00:00)부터 계획 생성 시각(04:00) 사이의 슬롯은 생성 즉시 과거가 되어 밀린 건으로 태어나므로 배정 대상에서 제외한다.
- **REQ-004 (Ubiquitous)**: 게시글 실행 5건은 활성 봇 5명에게 각 1건, 댓글 실행 15건은 각 3건 배정되고 실행 순서는 섞인다. 활성 봇 수가 5명이 아니면 가능한 한 균형 있게 배분한다.
- **REQ-005 (Event-driven)**: When 댓글 실행 1건이 수행되면, 기존 동작대로 봇 투표 1건과 댓글 1건을 포함하며, 대상은 **그 실행 시점에 이미 게시된 적격 게시글** 중에서 고른다.

### 실행 (Dispatch)

- **REQ-006 (Event-driven)**: When 디스패처가 예약 실행 시각이 도래한 대기(PENDING) 행을 발견하면, **한 틱에 최대 1건만** 조건부 갱신으로 선점하고 그 선점마다 새 선점 토큰(claim token)을 발급·기록한다.
- **REQ-007 (While)**: While 한 실행 건이 실행 중(RUNNING) 상태로 선점 타임아웃을 초과한 동안, 디스패처는 그 행을 중단된 것으로 간주해 **새 선점 토큰으로 재선점**한 뒤 재시도한다.
- **REQ-008 (Event-driven)**: When 선점한 작업자가 생성을 마치고 저장할 때, 콘텐츠 저장과 실행 행의 완료 상태 갱신은 **선점 토큰이 일치하고 그 행이 아직 실행 중(RUNNING)일 때에만** 한 트랜잭션으로 커밋된다. 토큰이 변경되었거나 상태가 더 이상 RUNNING이 아니면(먼저 완료됨·재선점됨·취소됨) 저장 전체가 롤백되어 늦게 돌아온 작업자의 결과는 버려진다. 상태 가드가 1차 방어이고, 취소 전이 시 선점 토큰을 함께 재발급하는 것이 보조 방어선이다 — 어느 한쪽만으로도 **취소된 행이 옛 토큰으로 되살아나는 것**을 막는다.
- **REQ-009 (Unwanted)**: 실행 건 처리 중 AI 생성 호출이 진행되는 동안 DB 트랜잭션을 유지해서는 안 된다(shall not). 대상 게시글 선정과 투표 대상 읽기는 저장 트랜잭션 **개시 전에** 완료되어야 하고, 저장 트랜잭션 안에서 투표·선택지를 처음 읽을 때는 **처음부터 행 잠금과 함께** 읽어야 한다 — 잠금 없이 먼저 읽으면 그 엔티티가 영속성 컨텍스트에 캐시되어, 이후 잠금 재조회가 옛 카운트를 돌려주는 Lost Update(이슈 #351)가 재발한다.
- **REQ-010 (Ubiquitous)**: 게시글·댓글 저장 테이블은 nullable 실행 건 참조 컬럼과 그에 대한 UNIQUE 제약을 보유해, 동일 실행 건의 결과물이 두 번 저장되는 것을 DB 수준에서 차단한다(애플리케이션 선점 토큰 검사가 1차 방어, 이 제약이 최후 방어선).
- **REQ-011 (Event-driven)**: When 생성이 실패하면, 그 자리에서 대기하지 않고 시도 횟수와 다음 시도 시각만 기록하며, **최초 1회 + 재시도 최대 2회(총 최대 3회)** 시도 후 실패로 종료한다.
- **REQ-012 (Event-driven)**: When 디스패처가 예약 시각이 지난 미완료 행을 발견하면, 현재 주차 행은 **한 틱에 1건씩 순차적으로** 처리하고 지난 주차 행은 취소한다.

### 생성 (Generate)

- **REQ-013 (Where)**: Where 트렌드 기반 게시글의 주간 상한(설정값, 기본 2건)이 적용되는 범위에서, 주간 계획 생성기는 트렌드 시도 대상 게시글 실행 건을 무작위로 지정하고, 실제 키워드는 **그 실행 시점의 최신 수집 데이터**에서 선택한다. 적합한 키워드가 없으면 일반 주제로 생성한다.
- **REQ-014 (Event-driven)**: When 게시글 1건에 대한 생성 프롬프트가 구성되면, 그 프롬프트는 해당 실행 건의 논쟁적 주제 플래그를 반영하며, 그 주의 게시글 5건 중 **정확히 1건만** 그 플래그를 보유한다.
- **REQ-015 (Event-driven)**: When 생성된 게시글을 저장하기 전에, 정규화된 제목 또는 **A/B 순서를 무시한 선택지 조합**이 최근 게시글과 일치하거나 표현만 다른 사실상 동일한 밸런스 질문이면 거절한다. 거절 시 해당 실행 건에서 재생성하고, 재시도 후에도 중복이면 실패로 기록한다. 같은 트렌드라도 선택의 내용이 충분히 다르면 허용한다.

### 호환성 (Compatibility)

- **REQ-016 (Ubiquitous)**: 관리자 수동 전체 실행과 댓글 전용 실행은 기존 즉시 실행 동작, 기존 에폭 기반 봇 선정 알고리즘, 기존 댓글 대상 선정 제약(자기 글 제외·이미 참여한 글 제외·게시글별 봇 댓글 상한)을 그대로 유지한다.

## 6. Constraints

- 주차 경계는 기존 정책(Asia/Seoul 월요일 기준)을 변경하지 않는다.
- 주간 계획 생성기는 기존 cron 자리(월요일 04:00, Asia/Seoul)와 기존 ShedLock 락(`contentSeedRun`)을 재사용한다.
- **디스패처 락은 관리자 수동 실행 락(`contentSeedRun`)과 의도적으로 별개이며 서로를 차단하지 않는다.** 기존 `contentSeedRun`은 `ContentSeedScheduler.LOCK_NAME`을 `ContentSeedAdminController`가 공유하는 구조이고 `lockAtMostFor`가 2시간이므로, 디스패처가 이 락을 함께 쓰면 (a) 관리자 수동 실행 1회가 최대 2시간 동안 모든 예약 건 처리를 멈추고 (b) 디스패처 한 틱(AI 생성 1회분)에 2시간 락이 걸린다. 디스패처는 **자체 락 이름과 훨씬 짧은 `lockAtMostFor`**를 갖는다.
- ShedLock은 "같은 틱을 여러 인스턴스가 동시에 돌지 않는다"만 보장하므로, 행 단위 중복 처리 방지는 조건부 갱신(선점)으로 별도 보장해야 한다.
- 지난 주차 요약의 디스코드 알림은 최선 노력(fire-and-forget) 방식을 유지한다 — 발송 실패 시 재시도하지 않는다(기존 `ContentSeedRunEventListener`와 일관).
- 다음 Flyway 마이그레이션 번호는 **V19**이다.
- 로그에는 봇 ID·선점 토큰 원문 등 민감 정보를 그대로 남기지 않는다(최소 로그 원칙 유지).
- 의미상 중복 판별에 쓰는 추가 AI 호출은 설정으로 끌 수 있어야 하며(기본 활성), 호출 실패·타임아웃 시 fail-open(중복 아님으로 간주해 통과)으로 처리해 생성 자체가 막히지 않아야 한다 — 비용·지연 트레이드오프는 plan.md §A D11에 명시한다.
