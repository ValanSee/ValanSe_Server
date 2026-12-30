# Changelog

이 프로젝트의 주요 변경 사항을 기록합니다.
형식은 [Keep a Changelog](https://keepachangelog.com/ko/1.0.0/)를 따릅니다.

## [Unreleased]

### Changed

- 운영 DB 앱 실행 계정에서 Flyway 마이그레이션 계정 분리 (#428)
  - `spring.flyway.user`/`password`/`url`을 `prod` 프로필에 추가해 Flyway가 앱 런타임(`spring.datasource`)과 다른 계정(`valanse_migrate_prod`)으로 접속하도록 분리.
  - 기존 앱 실행 계정(`valanse_app`)에서 운영 스키마(`valanse`)의 `CREATE`/`ALTER` 권한을 회수해 최소 권한 원칙을 적용.
  - 운영 배포(`deploy-prod.yml`)로 검증 완료.
- Spring Boot 3.5.16 → **4.2.0** 프레임워크 이관 (SPEC-INFRA-406, #406)
  - Spring Boot 3.x 라인 전체가 OSS 지원 종료에 들어감에 따라 4.x로 이관. Gradle wrapper `8.13` → `9.9.4`, springdoc-openapi `2.2.0` → `3.3.0`. `build.gradle`에 `spring-boot-restclient`, `spring-boot-webmvc-test` 신규 스타터 추가.
  - **Jackson 2 → 3 마이그레이션**: `com.fasterxml.jackson.{core,databind}.*` → `tools.jackson.{core,databind}.*` 패키지 개명(`com.fasterxml.jackson.annotation.*`는 변경 없음). `JsonProcessingException` → `JacksonException`, `SerializerProvider` → `SerializationContext`로 치환. `JacksonTimeZoneConfig`, `KoreaTimeZoneSerializer`를 포함한 전체 18개 Jackson 접점 파일을 감사하여 적용(`JacksonTimeZoneConfig.java`, `KoreaTimeZoneSerializer.java`, `VoteController.java`, `VoteCreateRequest.java`, `GoogleSearchConsoleClient.java`, `NaverSearchAdKeywordClient.java` 6개 파일 수정, 나머지 12개 파일은 애너테이션 전용 import라 수정 불필요로 확인).
  - **Spring Security 7 대응**: Boot 4의 테스트 지원 모듈화로 `@WithMockUser` 등이 MockMvc 요청에 적용되려면 `spring-boot-starter-security-test` 의존성이 별도로 필요해진 회귀를 `build.gradle`에 테스트 의존성 한 줄 추가로 수정(`SecurityConfig.java` 자체는 변경 없음). `requestMatchers` 규칙의 before/after 동치성을 검증하는 `SecurityConfigOutcomeMatrixTest`(36개 파라미터화 케이스) 신규 추가.
  - **Hibernate 7.2 버그 대응**: `hibernate-core 7.4.15.Final`에서 to-one 연관관계의 FK 단축 경로가 `@SQLRestriction`을 우회하던 버그(HHH-20806 / hibernate-orm PR #13239)로 인해 소프트 삭제된 투표가 익명 투표 정리 로직에서 누락되던 회귀를 `AnonymousVoteOption`에 읽기 전용 FK 섀도우 필드(`voteId`)를 추가해 수정.
  - **Flyway 활성화 수정**: Boot 4에서 `FlywayAutoConfiguration`이 core autoconfigure에서 별도 `spring-boot-starter-flyway` 모듈로 분리되어, 기존 `flyway-core`/`flyway-mysql`만으로는 Flyway 마이그레이션이 전혀 실행되지 않던 회귀를 스타터 의존성 추가로 수정.
  - Gradle wrapper `9.9.4` 업그레이드를 포함해 QueryDSL, Testcontainers, jjwt, shedlock, AWS SDK, MySQL Connector/J, anthropic-java 등 전체 의존성 트리를 재해석하여 충돌 없음을 확인.
  - 이 마이그레이션에 앞서 이미 랜딩된 5개의 선행 정리 커밋(`AntPathRequestMatcher`→`PathPatternRequestMatcher`, `@MockBean`/`@SpyBean`→`@MockitoBean`/`@MockitoSpyBean`, `@Where`→`@SQLRestriction`, `content().json(String, boolean)`→`JsonCompareMode`, Testcontainers `MySQLContainer` 비제네릭화)가 사전 정지 작업으로 기반이 되었다.
  - 테스트 991/991 전체 통과, `./gradlew build` 클린 성공.

### Added

- 마이 화면 활동 개수 통합 조회 API `GET /member/me/summary` 추가 (SPEC-MEMBER-387, #387)
  - 로그인한 회원이 "내가 만든 게임 수 · 투표한 게임 수 · 작성한 댓글 수"를 단일 인증 요청으로 조회한다.
  - 세 집계 모두 기존 `GET /votes/mine/created`, `GET /votes/mine/voted`, `GET /comments/mine` 목록 조회가 사용하는 것과 동일한 필터(소프트 삭제 제외, 차단한 작성자 제외, 삭제된 게임에 달린 댓글 제외)를 재사용해 목록 결과와 항상 일치한다.
  - 관련 파일: `MemberController`, `MemberActivitySummaryResponse`, `MemberActivitySummaryService`/`Impl`, `VoteRepository`, `CommentRepository`.

### Changed

- `GET /votes/mine/voted` 응답(`VoteResponseDto`)에 작성자 닉네임 필드 `creatorNickname` 추가 (SPEC-MEMBER-387 REQ-007, #387)
  - `mine/voted` 응답에서만 채워지며, 탈퇴·퍼지된 작성자는 `VoteDetailResponse`와 동일하게 익명화된 닉네임으로 표시된다.
  - `mine/created` 등 다른 경로의 기존 필드는 그대로 유지되고 `creatorNickname`만 `null`을 반환한다.
