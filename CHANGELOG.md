# Changelog

이 프로젝트의 주요 변경 사항을 기록합니다.
형식은 [Keep a Changelog](https://keepachangelog.com/ko/1.0.0/)를 따릅니다.

## [Unreleased]

### Added

- 마이 화면 활동 개수 통합 조회 API `GET /member/me/summary` 추가 (SPEC-MEMBER-387, #387)
  - 로그인한 회원이 "내가 만든 게임 수 · 투표한 게임 수 · 작성한 댓글 수"를 단일 인증 요청으로 조회한다.
  - 세 집계 모두 기존 `GET /votes/mine/created`, `GET /votes/mine/voted`, `GET /comments/mine` 목록 조회가 사용하는 것과 동일한 필터(소프트 삭제 제외, 차단한 작성자 제외, 삭제된 게임에 달린 댓글 제외)를 재사용해 목록 결과와 항상 일치한다.
  - 관련 파일: `MemberController`, `MemberActivitySummaryResponse`, `MemberActivitySummaryService`/`Impl`, `VoteRepository`, `CommentRepository`.

### Changed

- `GET /votes/mine/voted` 응답(`VoteResponseDto`)에 작성자 닉네임 필드 `creatorNickname` 추가 (SPEC-MEMBER-387 REQ-007, #387)
  - `mine/voted` 응답에서만 채워지며, 탈퇴·퍼지된 작성자는 `VoteDetailResponse`와 동일하게 익명화된 닉네임으로 표시된다.
  - `mine/created` 등 다른 경로의 기존 필드는 그대로 유지되고 `creatorNickname`만 `null`을 반환한다.
