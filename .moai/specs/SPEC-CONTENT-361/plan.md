# Implementation Plan — SPEC-CONTENT-361

> 본 SPEC은 Tier M(3-artifact)이므로 별도 `design.md`를 두지 않고, 사용자와의 설계 논의에서 확정된 12개 설계 결정을 아래 §A에 인라인으로 수용한다. 마일스톤(§B)은 그 결정들을 **독립적으로 검증 가능한 단위**로 쪼갠 것이다.

## 검토 우선순위 (reversibility 순)

아래 순서로 읽으면 "되돌리기 어려운 결정"부터 보게 된다. 리뷰 시간이 한정되면 위에서부터 보면 된다.

1. **D1 / D2 — DB 스키마와 UNIQUE 제약** (V19 마이그레이션): 한번 배포되면 되돌리기가 가장 비싸다.
2. **D3 / D4 — 선점 토큰 의미론과 트랜잭션 경계 재구성**: 기존 `REQUIRES_NEW` 전제를 바꾸는 결정이며, 잘못 자르면 중복 저장·유실·#351 Lost Update가 조용히 발생한다. plan-audit iteration 1에서 **확정 설계로 승격**(열린 항목 없음) — 내부 저장 로직 메서드에 `@Transactional`을 붙이지 않는다는 조항이 가장 쉽게 어겨지는 지점이다.
3. **D11 — 의미상 중복 판별에 AI 추가 호출을 쓸지**: 비용·지연 트레이드오프가 있던 항목. **사용자 확정으로 포함**(설정 플래그 + fail-open) — 열린 결정 아님.
4. **D5 / D6 / D9 — 디스패처·계획 생성기·재시도 정책**: 로직 변경으로 되돌릴 수 있다.
5. **D7 / D8 / D10 / D12 — 봇 배정 메서드 추가, 프롬프트 플래그, 트렌드 상한, 테스트 요구**: 가장 기계적이며 되돌리기 쉽다.

## §A. 확정 설계 결정 (12건)

### D1 — DB 스키마: 실행 계획 테이블 신설

새 엔티티/테이블(예: `content_seed_execution`)에 주당 20행(게시글 5 + 댓글 15)을 저장한다. 컬럼:

| 컬럼 | 용도 |
|------|------|
| `week_start` | 주차 기준일(Asia/Seoul 월요일). 주차 단위 조회·취소의 키 |
| `execution_type` | `POST` / `COMMENT` |
| `scheduled_at` | 예약 실행 시각 |
| `bot_member_id` | 담당 봇 |
| `status` | `PENDING` / `RUNNING` / `COMPLETED` / `FAILED` / `CANCELLED` |
| `claim_token` | 선점할 때마다 새로 발급되는 fencing token. **`CANCELLED` 전이 시에도 재발급**한다(D3 보조 방어선) |
| `claimed_at` | 선점 시각. RUNNING 타임아웃 판정용(디스패처 락 `lockAtMostFor`와 같은 크기 — D5) |
| `attempt_count` | 시도 횟수(최초 1 + 재시도 2 = 최대 3) |
| `next_attempt_at` | 실패 후 다음 시도 가능 시각 |
| `is_trend_attempt` | 트렌드 키워드 시도 대상 여부 |
| `is_controversial_post` | 게시글 5건 중 **정확히 1건**만 true |
| `result_entity_id` | 완료 시 생성된 Vote/Comment id |

인덱스: `(status, scheduled_at)`(디스패처 조회), `(week_start, execution_type)`(주차 단위 처리). 멱등 보장을 위해 `(week_start, execution_type, 순번)` 유니크 키를 둘지는 구현 단계에서 결정한다 — **계획 생성 트랜잭션 자체가 "이번 주 행 존재 여부"를 먼저 확인**하므로 필수는 아니다.

### D2 — 중복 저장 최후 방어선

`vote`·`comment` 테이블에 nullable `content_seed_execution_id` 컬럼 + UNIQUE 제약을 추가한다. nullable이므로 기존 행(사용자 작성 글·댓글, 관리자 수동 실행 결과)은 모두 NULL로 제약을 받지 않는다.

- **1차 방어**: 애플리케이션의 선점 토큰 조건부 갱신(D3)
- **최후 방어선**: 이 DB UNIQUE 제약 — 어떤 경로로든 같은 실행 건이 두 번 저장되려 하면 제약 위반으로 실패

### D3 — 좀비 작업자 방지 (fencing token)

실행 행을 선점할 때마다(최초 선점이든, 멈춘 걸로 판단한 재선점이든) `claim_token`을 **새로 발급해 행에 기록**한다. 최종 저장 트랜잭션의 상태 전이 UPDATE는 **토큰 일치와 상태 가드를 함께** 건다:

```
UPDATE content_seed_execution
   SET status = 'COMPLETED', result_entity_id = ?
 WHERE id = ? AND claim_token = ? AND status = 'RUNNING'
```

이 UPDATE의 영향 행 수가 0이면 저장 트랜잭션 전체를 롤백한다 — 콘텐츠 저장과 상태 전이가 한 트랜잭션에 있으므로, 상태 전이가 거부되면 콘텐츠도 영속되지 않는다. 즉 **늦게 돌아온 작업자의 결과는 버려진다**.

**`AND status = 'RUNNING'` 가드가 왜 필수인가 (취소 행 되살림 방지).** 토큰 일치만 보면 다음 순서가 통과한다: 작업자 A가 행을 선점(토큰 T) → AI 생성 중 주차가 넘어가 그 행이 `CANCELLED`로 전이 → A가 돌아와 토큰 T로 저장 → 토큰은 여전히 T이므로 **취소된 행이 `COMPLETED`로 되살아나고 지난 주차 콘텐츠가 게시된다**. 상태 가드는 이 경로를 차단한다.

**보조 방어선**: 취소 전이(D6 step 1, D5의 만료 주차 처리) 시에도 `claim_token`을 **재발급**한다. 상태 가드와 토큰 재발급은 어느 한쪽만으로도 되살림을 막지만, 둘을 함께 두어 한쪽이 빠진 구현에서도 안전하게 한다. 이 이중 방어 덕분에 **취소를 두 주체가 중복 시도해도 안전**하다(D5/D6의 취소 소유자 이원화 전제).

> 이 세 가지 성질(토큰 일치, 상태 가드, 취소 시 토큰 재발급)은 REQ-008에 명문화되어 있고 AC-006(재선점 후 옛 토큰 폐기) + AC-007(취소 후 옛 토큰 거부)로 검증한다.

### D4 — 트랜잭션 경계 재구성 (확정)

현재 `ContentSeedPersistenceService.saveBotPost` / `saveBotInteraction`은 `@Transactional(propagation = REQUIRES_NEW)`(독립 트랜잭션)이다. 이는 기존 "여러 건을 배치로 저장하다 뒤쪽에서 실패해도 앞 건은 유지" 요구 때문이었다(클래스 주석 21-25행에 명시).

새 모델에서는 **실행 1건 = 저장 1건**이므로 이 격리 필요성이 사라지고, 대신 "콘텐츠 저장 + 실행 행 완료 상태 갱신(+ claim_token·상태 검증)"이 한 트랜잭션으로 묶여야 한다.

**확정 설계 — 저장 로직과 트랜잭션 경계를 분리하고 진입점을 둘 둔다.**

1. **기존 `saveBotPost` / `saveBotInteraction`의 `REQUIRES_NEW`는 건드리지 않는다.** 관리자 수동 실행 경로(`ContentSeedOrchestrator.run()` / `runCommentsOnly()` → `persistPostDraftsInterleaved` / `persistInteractionDraftsInterleaved`)가 이 메서드들을 **배치 전제 그대로** 사용하므로, 시그니처·전파 속성을 바꾸면 수동 실행의 실패 격리 동작이 깨진다.
2. 저장 본문을 **트랜잭션 애노테이션이 없는 내부 메서드**로 추출한다.
3. 진입점을 둘 둔다 — 수동 배치용 `REQUIRES_NEW` 래퍼(기존 메서드 2개, 동작 불변)와 자동 단건용 **신규 `REQUIRED` 상위 메서드**. 신규 메서드는 그 안에서 (a) D3의 토큰·상태 조건부 UPDATE로 완료 전이 → (b) 추출된 내부 저장 로직 호출 순서로 처리하므로, 두 작업이 한 트랜잭션에서 함께 커밋/롤백된다.

**[HARD] 추출된 내부 저장 로직 메서드에는 `@Transactional`을 붙이지 않는다.** 붙이면 같은 빈 안에서의 자기호출이 Spring AOP 프록시를 우회해 그 애노테이션이 **조용히 무시**되고, "트랜잭션 경계가 있다고 읽히지만 실제로는 없는" 상태가 된다. 트랜잭션 경계는 오직 바깥 래퍼 두 곳(수동 배치용 `REQUIRES_NEW` / 자동 단건용 `REQUIRED`)에만 존재한다. 내부 메서드는 "호출자의 트랜잭션에 참여하는 순수 저장 로직"으로만 읽혀야 한다.

**[HARD] #351 Lost Update 재발 방지.** 대상 게시글 선정과 모든 투표 읽기는 **저장 트랜잭션 개시 전에** 완료되어야 한다(트랜잭션을 AI 생성·후보 조회 시간 동안 열어두지 않기 위함 — REQ-009). 그리고 저장 트랜잭션 **내부에서 `Vote` / `VoteOption`을 처음 읽을 때는 반드시 `findByIdForUpdate` / `findByVoteIdAndLabelForUpdate`로 읽어야 한다** — 잠금 없이 `findById`로 먼저 읽으면 그 엔티티가 영속성 컨텍스트에 캐시되고, 이후 `votePersister.saveVote()` 안의 `findByIdForUpdate`가 DB 락만 잡은 채 **이미 캐시된 옛 카운트 엔티티**를 돌려주어, 락을 기다린 뒤에도 오래된 카운트로 증가시키는 Lost Update가 남는다. 이는 `ContentSeedPersistenceService.java` 47-52행의 기존 #351 주석과 **동일한 이유**이며, 트랜잭션 경계를 재구성하면서 그 보호가 깨지기 가장 쉬운 지점이다. AC-016으로 비회귀를 검증한다.

**검증 포인트**: 관리자 수동 실행 경로의 "항목 1건 저장 실패가 앞서 커밋된 항목에 영향을 주지 않는다" 동작이 회귀하지 않아야 한다(AC-015).

### D5 — 디스패처

1분 간격 `@Scheduled` + ShedLock.

**[HARD] 디스패처는 전용 락 이름을 쓴다 — `contentSeedDispatch`, `lockAtMostFor = PT5M`.**

기존 `ContentSeedScheduler.LOCK_NAME = "contentSeedRun"`은 `ContentSeedAdminController.java:93`이 그대로 공유하고 `lockAtMostFor`가 `PT2H`다. 디스패처가 이 락을 함께 쓰면 두 가지가 깨진다: (a) 관리자 수동 실행 1회가 최대 2시간 동안 **모든 예약 건 처리를 멈춘다**(1분 간격 디스패처가 2시간 굶음), (b) 디스패처 한 틱은 AI 생성 1회분(수 초~수십 초) 작업인데 2시간 락이 걸려, 그 인스턴스가 죽으면 2시간 동안 아무 인스턴스도 못 집는다. 따라서 **별개 락 + 한 틱 작업량에 맞는 짧은 타임아웃**을 쓰고, 두 락은 서로를 차단하지 않는다(spec.md §6 Constraints에 명문화).

`lockAtMostFor = PT5M`은 D1의 `claimed_at` 기반 RUNNING 타임아웃과 **같은 크기로 맞춘다** — ShedLock 락이 먼저 풀렸는데 행이 아직 RUNNING으로 묶여 있으면 아무도 그 행을 못 집는 공백이 생기기 때문이다.

ShedLock은 "같은 틱을 여러 인스턴스가 동시에 안 돈다"만 보장하므로, 행 단위 선점은 조건부 쿼리로 **별도 구현**한다. 쿼리는 두 개이며 **둘 다 명시한다**:

**(1) 신규 선점 (PENDING → RUNNING)**
```
UPDATE content_seed_execution
   SET status = 'RUNNING', claim_token = ?, claimed_at = ?, attempt_count = attempt_count + 1
 WHERE id = ? AND status = 'PENDING'
```

**(2) 재선점 (타임아웃된 RUNNING → 새 토큰으로 RUNNING)**
```
UPDATE content_seed_execution
   SET claim_token = ?, claimed_at = ?, attempt_count = attempt_count + 1
 WHERE id = ? AND status = 'RUNNING' AND claimed_at < ?   -- ? = now - 타임아웃(PT5M)
```
(2)는 상태를 `RUNNING`으로 유지하되 토큰만 갈아끼운다. `claimed_at < ?` 조건이 "정말 타임아웃된 행만" 재선점하도록 보장하고, 동시에 두 인스턴스가 같은 행을 재선점하려 하면 먼저 커밋한 쪽만 1행을 갱신한다. 이 시점에 옛 토큰은 무효가 되므로 D3의 토큰·상태 가드가 좀비 작업자를 걸러낸다.

디스패처의 나머지 책임:

- 선점 시 **"이 행이 현재 주차(week_start)가 맞는지" 직접 검사**한다. 월요일 00:00~04:00 사이에는 아직 계획 생성기가 지난주 건을 취소하지 않았을 수 있으므로, 디스패처가 스스로 만료 주차 건을 걸러내고 `CANCELLED`로 전이시킨다(취소 시 `claim_token` 재발급 — D3 보조 방어선).
- **한 틱에 한 건만** 처리한다 — 밀린 건이 한꺼번에 쏟아지지 않게 하는 장치.
- `next_attempt_at`이 미래인 행은 건너뛴다.

**취소 소유자는 계획 생성기와 디스패처 둘 다다(이중 방어, 의도적).** 계획 생성기(D6 step 1)는 주 전환 시점에 일괄 취소하고, 디스패처는 선점 직전에 만료 주차 행을 발견하면 그 자리에서 취소한다. 둘 다 안전한 이유: 취소 전이는 `WHERE status IN ('PENDING','RUNNING')` 조건부 UPDATE이므로 **중복 취소 시도는 영향 행 0으로 무해**하고, 취소된 행이 옛 토큰으로 되살아나는 경로는 D3의 상태 가드가 막는다. 어느 한쪽이 늦거나 건너뛰어도 만료 건이 실행되지 않는다 — 단일 소유자로 좁히면 그 한 곳의 공백이 곧 만료 건 실행이 된다.

### D6 — 주간 계획 생성기

기존 cron 자리(월 04:00, Asia/Seoul)와 기존 ShedLock 락(`contentSeedRun`)을 재사용한다 — 계획 생성은 주 1회 무거운 작업이므로 수동 실행과 상호 배제되는 게 맞고, 디스패처만 별개 락을 쓴다(D5). 순서:

1. 지난주 미완료(`PENDING` / `RUNNING`) 행을 `CANCELLED`로 전이한다. **이때 `claim_token`도 함께 재발급한다** — 그 행을 선점한 채 AI 생성 중인 작업자가 나중에 돌아와 옛 토큰으로 저장하는 것을 막는 D3 보조 방어선이다(1차 방어는 D3의 `status = 'RUNNING'` 가드). 전이는 `WHERE status IN ('PENDING','RUNNING')` 조건부 UPDATE이므로, 디스패처가 같은 행을 먼저 취소했더라도 영향 행 0으로 무해하다(D5의 취소 소유자 이원화 전제).
2. 이번 주 20행을 **하나의 트랜잭션으로** 저장 — **멱등**: 이미 이번 주 계획이 존재하면 재생성하지 않으므로, 재시작 시에도 무작위 시각을 다시 뽑지 않는다. 모든 `scheduled_at`은 **계획 생성 시각보다 미래**로 뽑는다(REQ-003) — 그 주 월요일 00:00~04:00 슬롯은 생성 즉시 과거가 되어 밀린 건으로 태어나므로 배정 대상에서 제외한다.
3. 지난 주차 요약을 디스코드로 발송 — **최선 노력(fire-and-forget)**: 발송 실패해도 재시도 로직 없이 넘어간다(기존 `ContentSeedRunEventListener`가 이미 "쏘고 끝" 방식이라 일관)

### D7 — 봇 선정: 기존 메서드 보존 + 신규 메서드 추가

`BotAccountSelector`의 기존 에폭 기반 메서드(`selectActiveBots()` / `selectActiveBots(LocalDate)`)는 관리자 수동 실행이 공유하므로 **그대로 유지하고 삭제·변경하지 않는다**.

자동 주간 계획 생성용으로 "활성 봇 전원 조회 + 섞기" 하는 **새 메서드를 추가**한다:

- 게시글: 봇 5명에 1건씩, 순서 섞기
- 댓글: 봇 5명에 3건씩, 순서 섞기
- 봇 수가 5명이 아닐 때는 "가능한 한 균형 있게"로만 처리(완벽한 공정성 알고리즘은 과설계 — spec.md §4 Out of Scope)

### D8 — 단건 생성 + 논쟁적 주제 플래그

`ContentSeedOrchestrator` / `ClaudeContentGenerator`를 **게시글 1건 / 댓글 1건 단위 생성 경로**로 분리한다. 기존 배치 경로는 관리자 수동 실행용으로 보존한다.

`ClaudeContentGenerator.buildPostPrompt`의 `"{count}개 중 마지막 1개는 논쟁적 주제"` 문구(91-92행)는 count=1 생성에 맞지 않으므로, **실행 행의 `is_controversial_post` 플래그를 파라미터로 받아** 그 글만 논쟁적 주제 지시를, 나머지 4건은 일반 주제 지시를 받게 프롬프트 빌더를 수정한다. 기존 count 기반 오버로드는 수동 실행 경로를 위해 유지한다.

### D9 — 재시도

최초 1회 + 재시도 최대 2회(**총 최대 3회 시도**). 실패 시 그 자리에서 대기(sleep)하지 않고 `attempt_count` 증가 + `next_attempt_at`만 기록하고, 상태를 `PENDING`으로 되돌려 다음 디스패처 틱에서 자연스럽게 재집음. 3회 소진 시 `FAILED`로 종료.

### D10 — 트렌드 상한

`ContentSeedProperties`에 설정 가능한 주간 트렌드 글 상한(기본 2)을 추가한다. 트렌드 시도 지정은 **계획 생성 시 무작위로 결정**(어느 게시글 실행 건이 시도할지), 실제 키워드는 **실행 시점에 `SearchKeywordSelector`로 최신 데이터에서 선택** — 기존 로직 재사용. 적합한 키워드가 없으면 일반 주제로 생성한다.

### D11 — 중복 방지 보강 (사용자 확정)

두 가지를 추가한다:

1. **선택지 조합 비교(기계적)**: `ContentQualityGate`에 A/B 선택지 순서를 무시한 조합 비교를 추가한다. 정규화된 `{optionA, optionB}` 집합이 최근 게시글과 일치하면 거절. 비용 없음, 명확한 판별.
2. **의미상 중복 판별(AI)**: "표현만 다른 사실상 동일한 밸런스 질문"을 걸러내려면 생성 단계에서 AI에게 한 번 더 "기존 글과 의미상 중복인지" 확인받는 체크가 필요하다.

**트레이드오프**: (2)는 실행 건당 추가 API 호출 1회 → 주당 최대 5회 추가 호출(게시글만)로 비용·지연이 증가하고, 판별 결과가 비결정적이어서 테스트가 어렵다. 완화책으로 `ContentSeedProperties`에 **설정 플래그를 두어 끌 수 있게** 하고 기본값은 활성화하되, 실패/타임아웃 시 **fail-open**(중복 아님으로 간주해 통과)으로 처리해 생성 자체가 막히지 않게 한다.

> **사용자 확정 (2026-11-30, 오케스트레이터 전달)**: (2) 의미상 중복 AI 체크를 **이번 범위에 포함**한다. 완화책(설정 플래그로 끌 수 있게 + 실패/타임아웃 시 fail-open)도 위 문단 그대로 채택한다 — M5에서 (1) 기계적 조합 비교와 함께 구현한다.
>
> 구현 시 지킬 것: 단위 테스트는 **결정적인 (1) 기계적 검사만 대상**으로 하고, (2)는 "플래그 off → 호출 없음", "호출 실패/타임아웃 → fail-open으로 통과"라는 **경로 동작**만 테스트한다(판별 정확도 자체를 단정적 기대값으로 고정하지 않는다 — 비결정적이므로).

### D12 — 테스트 요구

주간 계획 생성 테스트에 다음 세 검증을 반드시 포함한다:

- **"게시글 5건의 `scheduled_at` 날짜가 서로 달라야 한다"** (`distinct(date) == 5`) — REQ-003 / AC-002
- **"댓글 15건이 서로 다른 날짜 3개 이상에 분산되어야 한다"** (`distinct(date) >= 3`) — REQ-003 / AC-002
- **"20개 행의 `scheduled_at`이 모두 계획 생성 시각보다 미래여야 한다"** — REQ-003 / AC-001

셔플 적용 여부는 "주차 K회(K ≥ 10) 시뮬레이션에서 봇 ID 수열의 상이값이 2개 이상"이라는 **기계적 임계**로 검증한다(AC-004) — "고정되지 않는다"를 그대로 테스트하면 비결정적이라 플래키해지므로, 임계로 환원해 단정한다.

## §B. Milestones

> 커밋 단위는 마일스톤 1개 = 커밋 1개 이상. Conventional Commits(`feat(SPEC-CONTENT-361): M{N} <subject>`).

### Milestone M1 — 스키마와 엔티티 (D1, D2)

- `ContentSeedExecution` 엔티티 + 상태 enum + 리포지토리 신설
- `Vote` / `Comment` 엔티티에 nullable `contentSeedExecutionId` 필드 추가
- Flyway **V19** 마이그레이션: `content_seed_execution` 테이블 생성, `vote` / `comment`에 컬럼 + UNIQUE 제약 추가
- 검증: 마이그레이션이 기존 데이터(NULL)에 영향 없음, 같은 `content_seed_execution_id`로 두 번 INSERT 시 제약 위반
- 커버 AC: AC-005

### Milestone M2 — 선점 · 트랜잭션 경계 · 디스패처 (D3, D4, D5, D9)

- 조건부 선점 쿼리 2종(신규 선점 / 타임아웃 재선점) + claim_token 발급 로직
- 최종 저장의 토큰 + `status = 'RUNNING'` 가드, 취소 전이 시 토큰 재발급
- D4의 트랜잭션 경계 재구성 — 저장 본문을 **애노테이션 없는 내부 메서드**로 추출하고, `REQUIRES_NEW` 래퍼(수동 배치, 기존 메서드 불변) / 신규 `REQUIRED` 상위 메서드(자동 단건) 두 진입점을 둔다
- 1분 간격 디스패처(`@Scheduled` + **전용 락 `contentSeedDispatch`, `lockAtMostFor = PT5M`**): 한 틱 1건, 만료 주차 필터 + 취소, RUNNING 타임아웃 재선점, `next_attempt_at` 준수
- 재시도 정책(최초 1 + 최대 2, 중복 거절과 예산 공유)
- 검증: 늦게 돌아온 작업자 결과 폐기, 취소 행 되살림 거부, 저장+완료 전이 원자성(양방향), 한 틱 1건, 락 이름 분리
- 커버 AC: AC-006, AC-007, AC-010 / AC-008·AC-009는 **스텁 생성기 기반 단위 검증 범위까지만** 커버한다(실 AI 호출·다중 인스턴스 경합을 포함한 통합 검증은 M6)

### Milestone M3 — 주간 계획 생성기와 봇 배정 (D6, D7, D12)

- `ContentSeedWeeklyPlanner`: 지난주 취소 → 이번 주 20행 저장(멱등) → 디스코드 요약 발송(fire-and-forget)
- `BotAccountSelector`에 전원 배정용 신규 메서드 추가(기존 메서드 무변경)
- 기존 `ContentSeedScheduler` cron 자리를 계획 생성기로 교체(락 `contentSeedRun` 유지)
- 지난주 미완료 행 취소 시 `claim_token` 재발급(D3 보조 방어선)
- 검증: 게시글 5건 날짜 상이 + 댓글 3일 이상 분산 + 모든 `scheduled_at`이 생성 시각보다 미래(D12), 봇별 배정 수(1건/3건), K주 시뮬레이션 셔플 임계, 재기동 시 재추첨 없음, 지난주 미완료 취소
- 커버 AC: AC-001, AC-002, AC-003, AC-004

### Milestone M4 — 단건 생성 경로 · 논쟁적 플래그 · 트렌드 상한 (D8, D10)

- 게시글 1건 / 댓글 1건 단위 생성 경로 분리(기존 배치 경로 보존)
- `buildPostPrompt`에 `isControversialPost` 파라미터 추가(기존 오버로드 유지)
- `ContentSeedProperties`에 주간 트렌드 상한(기본 2) 추가, 계획 시 무작위 지정 + 실행 시점 키워드 선택
- 댓글 실행 1건 = 투표 1 + 댓글 1, 대상은 실행 시점 적격 게시글에서 선정(기존 제약 유지)
- 검증: 5건 중 정확히 1건만 논쟁적 플래그, 트렌드 글 주당 ≤ 상한(상한 > 5 설정 시 게시글 수로 자연 상한), 키워드 없음 시 일반 주제 폴백
- 커버 AC: AC-011, AC-012, AC-014

### Milestone M5 — 중복 방지 보강 (D11)

- `ContentQualityGate`에 A/B 순서 무시 선택지 조합 비교 추가
- 의미상 중복 AI 확인 체크 + 설정 플래그(기본 활성) + 실패/타임아웃 fail-open — D11 사용자 확정으로 범위 포함
- 거절 시 해당 실행 건 재생성, 재시도 후에도 중복이면 `FAILED`
- 검증: A/B 뒤집힌 동일 조합 거절, 같은 트렌드지만 선택 내용이 다르면 통과, AI 체크 플래그 off → 호출 없음 / 실패·타임아웃 → fail-open 통과
- 커버 AC: AC-013

### Milestone M6 — 통합 · 복구 · 회귀 테스트

- 재시작 시나리오: 계획 존재 상태에서 재기동 → 재추첨 없음 + 밀린 건 순차 처리
- 다중 인스턴스 시나리오: 동시 선점 시 한 건만 성공, 중복 저장 없음
- 주차 전환 시나리오: 지난주 미완료 취소(계획 생성기·디스패처 이중 방어), 취소 행 되살림 거부, 이번 주 밀린 건 처리
- **#351 Lost Update 비회귀**: 같은 게시글 대상 봇 투표 2건 경합 → 카운트 2 증가, 트랜잭션 내 첫 읽기가 `findByIdForUpdate` / `findByVoteIdAndLabelForUpdate`임을 확인
- 관리자 수동 실행 회귀: `/admin/content-seed/run`, `/admin/content-seed/comments/run` 동작·락·실패 격리 불변 + `BotAccountSelector` 기존 메서드 테스트 그린
- 디스패처 락이 `contentSeedRun`과 분리되어, 수동 실행 락 점유 중에도 디스패처 틱이 도는지 확인
- 전체 `./gradlew test` 그린
- 커버 AC: AC-015, AC-016 + AC-008·AC-009의 통합 범위(실 경로·다중 인스턴스 경합)

## §C. Risks

| 위험 | 영향 | 완화 |
|------|------|------|
| D4 트랜잭션 경계 재구성이 관리자 수동 실행의 실패 격리를 깬다 | 수동 실행 중 1건 실패가 전체 롤백으로 번짐 | 기존 `REQUIRES_NEW` 메서드를 보존하고 신규 상위 메서드를 추가하는 방식 채택 + M6 회귀 테스트 필수 |
| 1분 간격 디스패처가 DB 폴링 부하를 만든다 | 운영 DB 부하 증가 | `(status, scheduled_at)` 인덱스 + 한 틱 1건 처리로 쿼리 1~2회로 제한 |
| D11 의미상 중복 AI 체크가 비용·지연을 늘리고 비결정적이다 | 주당 최대 5회 추가 호출, 테스트 난이도 상승 | 설정 플래그로 끌 수 있게 + fail-open + 단위 테스트는 기계적 검사(1)만 대상으로 |
| 봇 수가 5명이 아닐 때 배분이 모호하다 | 특정 봇 편중 | "가능한 한 균형 있게"로 요구 수준을 고정하고 Out of Scope에 명시 |
| 월요일 00:00~04:00 창에서 지난주 행이 아직 취소 전이다 | 지난주 건이 실행될 수 있음 | 이 구간에 `scheduled_at`을 배정하지 않음(REQ-003) + 계획 생성기·디스패처 이중 취소(D5/D6) |
| 취소된 행이 옛 claim_token으로 되살아난다 | 지난 주차 콘텐츠가 게시됨 | 최종 저장 UPDATE에 `AND status = 'RUNNING'` 가드(1차) + 취소 전이 시 토큰 재발급(보조) — D3, AC-007 |
| 추출한 내부 저장 메서드에 `@Transactional`을 붙이면 자기호출이 프록시를 우회해 조용히 무시된다 | 트랜잭션 경계가 있다고 읽히지만 실제로는 없음 → 원자성 상실 | D4에 [HARD]로 금지 명시 + 경계는 바깥 래퍼 2곳에만 + AC-008 양방향 원자성 검증 |
| 트랜잭션 경계 재구성 중 #351 Lost Update 보호가 깨진다 | 투표 카운트 유실(조용한 데이터 손상) | 트랜잭션 내 첫 Vote 읽기를 `findByIdForUpdate`로 강제(D4 [HARD]) + AC-016 비회귀 테스트 |
| 디스패처가 수동 실행 락(`contentSeedRun`, PT2H)을 공유하면 서로를 굶긴다 | 수동 실행 1회가 최대 2시간 예약 처리를 멈춤 | 전용 락 `contentSeedDispatch` + `PT5M`, RUNNING 타임아웃과 크기 일치(D5) |
| 예약 시각 ↔ 실제 저장 시각 오차(AI 생성 시간) | 게시 시각이 예약보다 늦음 | 요구사항에서 허용 명시(spec.md §4 Out of Scope) |
| 기존 `botsPerRun=2` / `postsPerBot=3` / `interactionsPerBot=5` 설정값의 의미가 바뀐다 | 자동/수동 경로가 다른 수량 체계를 쓰게 됨 | 자동 경로는 주간 계획 수량(5/15)을 쓰고, 기존 값은 수동 경로 전용으로 의미를 좁혀 문서화 |

## §D. Technical Approach Notes

- **주차 계산**: `BotAccountSelector`의 `REFERENCE_MONDAY` / `TemporalAdjusters.previousOrSame(MONDAY)` 패턴을 재사용해 `week_start`를 산출하면 기존 주차 경계 정책과 일관된다.
- **무작위 시각 분포**: 게시글은 "그 주 7일 중 서로 다른 5일을 뽑고, 각 날짜 안에서 시각을 무작위"로 하면 REQ-003의 "서로 다른 날짜"를 구조적으로 보장한다. 댓글 15건은 날짜 중복을 허용하되 같은 분 단위 충돌만 피하면 충분하다. **단, 후보 구간의 시작은 "그 주 월요일 00:00"이 아니라 "계획 생성 시각"이다**(REQ-003) — 월요일 04:00에 계획을 세우면서 그날 01:00 슬롯을 뽑으면 그 행은 태어나는 순간 이미 밀린 건이 되어, 디스패처가 첫 틱에 즉시 집어간다. 분산이라는 목적 자체가 깨지므로 생성 시각 이전 구간은 후보에서 제외한다.
- **락 타임아웃 정합**: 디스패처의 ShedLock `lockAtMostFor`(PT5M)와 D1 `claimed_at` 기반 RUNNING 재선점 타임아웃을 **같은 크기로 맞춘다**. ShedLock 쪽이 더 짧으면 다른 인스턴스가 틱을 돌아도 행은 아직 RUNNING이라 못 집고, 더 길면 재선점 가능 시점에 틱이 안 돌아 공백이 생긴다.
- **claim_token 타입**: UUID 문자열 또는 단조 증가 버전(long) 중 어느 쪽이든 "선점마다 변경"만 지키면 된다. 로그에는 토큰 원문을 남기지 않는다.
- **디스커스 알림**: 계획 생성기의 주간 요약은 기존 `ContentSeedRunEvent` 계열 이벤트를 재사용하거나 새 이벤트 타입을 추가한다. 어느 쪽이든 리스너는 fire-and-forget을 유지한다.
- **설정값 정리**: `botsPerRun` / `postsPerBot` / `interactionsPerBot`은 자동 경로에서 더 이상 쓰이지 않으므로, 주석과 문서에서 "관리자 수동 실행 전용"임을 명시한다(삭제하지 않는다 — 수동 실행이 사용 중).
