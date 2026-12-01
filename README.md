# 🌐 ValanSee Backend Server
*TAVE 15기 연합동아리 ValanSee 팀의 서버 레포지토리*

<p align="center">
  <img src="https://img.shields.io/badge/TAVE-15기-blue?style=for-the-badge"/>
  <img src="https://img.shields.io/badge/Team-ValanSee-purple?style=for-the-badge"/>
  <img src="https://img.shields.io/badge/Backend-SpringBoot-green?style=for-the-badge"/>
  <img src="https://img.shields.io/badge/Database-MySQL-orange?style=for-the-badge"/>
  <img src="https://img.shields.io/badge/Build-Gradle-yellow?style=for-the-badge"/>
</p>

---

## 📌 프로젝트 소개  
**ValanSee**는 TAVE 15기 연합동아리에서 진행한 프로젝트로,  
사용자에게 **편리한 서비스 경험과 안정적인 데이터 관리**를 제공하기 위해 개발되었습니다.  
본 레포지토리는 **Spring Boot 기반 백엔드 서버**로서 API 제공, 인증, 데이터베이스 관리, 배포를 담당합니다.

---

## ✨ 주요 기능  
- 🔑 **회원가입 & 로그인**: Spring Security + JWT 기반 인증  
- 📡 **REST API 서버**: 프론트엔드와의 데이터 통신 제공  
- 📊 **데이터 관리**: MySQL 기반 CRUD API  
- ⚙️ **CI/CD 파이프라인 구축**: GitHub Actions 및 Docker 배포  
- 🔔 **알림 및 확장 기능**: 사용자 맞춤 알림, 통계 분석  

---

## 🛠 기술 스택  
- **Language**: Java 17  
- **Framework**: Spring Boot, Spring Security, Spring Data JPA  
- **Database**: MySQL  
- **Build Tool**: Gradle  
- **Deployment**: AWS EC2, Docker  
- **CI/CD**: GitHub Actions  
- **Collaboration Tools**: Notion, Figma, ERDCloud  

---

## ⚙️ 실행 방법  

```bash
# 1. 레포지토리 클론
git clone https://github.com/TAVE-ValanSee/Server.git
cd Server

# 2. 빌드 (Gradle 사용 시)
./gradlew build

# 3. 서버 실행
java -jar build/libs/valansee-server-0.0.1-SNAPSHOT.jar
```

## 🔐 민감 설정 관리

- `src/main/resources/application.yml`은 git에 커밋하지 않고 팀 내부 저장소에서만 관리합니다.
- 설정값 공유는 팀원 접근 권한이 제한된 공간에서만 진행하고, 외부 공유와 스크린샷 공유를 금지합니다.
- 팀원 변경이나 권한 회수가 필요할 때는 저장소 접근 권한을 함께 정리합니다.
- 운영 설정 변경 이력은 팀 문서에 남기고, 장기적으로는 환경변수 또는 secret manager 기반 주입으로 전환합니다.

## 🤖 콘텐츠 자동 생성(봇 시드) 운영 가이드

- 기본값은 모든 환경에서 비활성(`content-seed.enabled: false`)입니다. 코드 기본값이 `false`이고, `application.yml`의 dev/dev-server/prod 프로필 어디에도 이를 `true`로 재정의하는 설정이 없으므로 별도 조치 없이는 어떤 환경에서도 자동 실행되지 않습니다. 이 플래그 하나가 주간 계획 생성과 1분 간격 디스패처 양쪽을 함께 막습니다.
- prod에서 활성화하려면 운영자가 수동 검수 후 (git에 커밋되지 않는) prod 프로필 `application.yml`에 `content-seed.enabled: true`를 명시적으로 추가해야 합니다. dev·dev-server는 계속 비활성 상태로 둡니다.

### 주간 분산 실행 구조

자동 실행은 **계획 생성**과 **분산 실행**의 두 단계로 나뉩니다. 월요일 한 번에 그 주의 모든 콘텐츠를 생성하지 않습니다.

1. **주간 계획 생성** — 매주 월요일 04:00(Asia/Seoul, `content-seed.cron`)에 그 주의 실행 계획만 DB에 저장합니다. 게시글 5건 + 댓글 15건을 각각 독립된 실행 행 20개로 만들고, 예약 시각은 그 주 안에서 분산하며(게시글은 서로 다른 날짜 5일), 담당 봇은 활성 봇 5명에게 게시글 1건·댓글 3건씩 배정합니다. 이 단계에서는 콘텐츠를 생성하지 않습니다. 같은 주에 다시 기동해도 예약 시각·담당 봇을 재추첨하지 않습니다.
2. **디스패처** — 1분 간격(`content-seed.dispatch-cron`, 기본 `0 * * * * *`)으로 예약 시각이 도래한 행을 **한 틱에 최대 1건만** 집어 생성·저장합니다. 밀린 건이 있어도 한꺼번에 쏟아지지 않고 틱마다 1건씩 처리됩니다.

생성이 실패하면 그 자리에서 기다리지 않고 다음 시도 시각만 기록하며, **최초 1회 + 재시도 최대 2회(총 3회)** 후 해당 실행 건을 실패로 종료합니다. 지난 주차의 미완료 건은 주 전환 시 취소되어 실행되지 않습니다.

운영 중 상태는 `content_seed_execution` 테이블에서 확인할 수 있습니다(`status`는 `PENDING` / `RUNNING` / `COMPLETED` / `FAILED` / `CANCELLED`).

```sql
-- 이번 주 실행 계획의 상태 분포
select week_start, execution_type, status, count(*)
from content_seed_execution
group by week_start, execution_type, status
order by week_start desc;
```

### 락 구성

- 주간 계획 생성은 관리자 수동 실행과 **같은 락**(`contentSeedRun`, `lockAtMostFor` 기본 PT2H)을 공유합니다 — 주 1회 무거운 작업이므로 수동 실행과 겹치지 않는 것이 맞습니다.
- 디스패처는 **전용 락**(`contentSeedDispatch`, `lockAtMostFor` 기본 PT5M, `content-seed.dispatch-lock-at-most-for`)을 씁니다. 수동 실행이 `contentSeedRun`을 점유한 동안에도 디스패처 틱은 정상적으로 돕니다. 두 락을 합치면 수동 실행 1회가 최대 2시간 동안 모든 예약 건 처리를 멈추게 되므로 의도적으로 분리했습니다.
- 디스패처의 `lockAtMostFor`는 중단된 실행 행을 재선점하는 타임아웃과 같은 크기(5분)여야 합니다. 한쪽만 바꾸면 아무 인스턴스도 그 행을 집지 못하는 공백이 생깁니다.

### 설정값

| 설정 | 기본값 | 설명 |
|------|--------|------|
| `content-seed.enabled` | `false` | 자동 실행 전체(계획 생성 + 디스패처) 활성화 |
| `content-seed.cron` | `0 0 4 * * MON` | 주간 계획 생성 시각 |
| `content-seed.dispatch-cron` | `0 * * * * *` | 디스패처 틱 간격 |
| `content-seed.dispatch-lock-at-most-for` | `PT5M` | 디스패처 락 유지 시간(재선점 타임아웃과 동일해야 함) |
| `content-seed.trend-posts-per-week` | `2` | 주당 트렌드 키워드 시도 게시글 수의 **상한**(목표치가 아님). `0`이면 트렌드 시도를 하지 않고, 주당 게시글 수(5)보다 크게 두면 게시글 수로 자연 포화합니다. 적합한 키워드가 없으면 일반 주제로 생성합니다 |
| `content-seed.semantic-duplicate-check-enabled` | `true` | 의미상 중복 AI 체크 사용 여부. 게시글 실행 건당 Claude API 호출 1회가 추가되므로 비용·지연이 문제가 되면 끌 수 있습니다. 꺼도 기계적 중복 검사(정규화 제목 일치, A/B 순서 무시 선택지 조합 일치)는 그대로 동작하고, 호출이 실패·타임아웃하면 통과시켜(fail-open) 생성 자체를 막지 않습니다 |
| `content-seed.bots-per-run` | `2` | **관리자 수동 실행 전용** |
| `content-seed.posts-per-bot` | `3` | **관리자 수동 실행 전용** |
| `content-seed.interactions-per-bot` | `5` | **관리자 수동 실행 전용** |

`bots-per-run` / `posts-per-bot` / `interactions-per-bot` 세 값은 자동 경로에서 더 이상 쓰이지 않습니다. 자동 경로의 수량은 주간 계획(게시글 5 / 댓글 15)으로 고정되어 있고, 위 세 값은 `POST /admin/content-seed/run` 계열의 수동 실행에만 적용됩니다.
- 필요한 환경변수: `ANTHROPIC_API_KEY`(Claude API 키). 값이 없으면 관리자 수동 실행 API(`POST /admin/content-seed/run`)는 즉시 503을 반환하고, 자동 스케줄은 생성 시점에 API 호출이 실패해 해당 봇/배치만 실패로 기록됩니다.
- Discord 실행 결과 알림은 서버 오류 알림과 동일한 `alert.discord.*` 설정(웹훅)을 재사용합니다. 별도의 웹훅을 새로 설정할 필요는 없으며, `alert.discord.enabled`가 꺼져 있거나 웹훅 전송이 실패해도 콘텐츠 생성 자체에는 영향이 없습니다.
- API Key와 웹훅 URL은 다른 민감 설정과 마찬가지로 저장소에 기록하지 않고 환경변수로만 주입합니다.

## 운영 DB 중복 데이터 점검 쿼리

현재 프로젝트에는 별도 migration 도구가 없으므로 중복 방지 제약은 우선 JPA `@Table(uniqueConstraints = ...)`로 반영되어 있습니다. 운영 DB에 unique 제약을 직접 추가하기 전에는 아래 쿼리로 기존 중복 데이터를 먼저 점검하고 정리해야 합니다.

```sql
-- 같은 사용자가 같은 투표에 여러 번 투표한 기록
select member_id, vote_id, count(*) as duplicate_count
from member_vote_option
group by member_id, vote_id
having count(*) > 1;

-- 같은 사용자가 같은 댓글에 여러 번 좋아요한 기록
select user_id, comment_id, count(*) as duplicate_count
from comment_like
group by user_id, comment_id
having count(*) > 1;

-- 같은 프로필이 같은 칭호를 여러 번 보유한 기록
select member_profile_id, title_id, count(*) as duplicate_count
from member_profile_title
group by member_profile_id, title_id
having count(*) > 1;
```
