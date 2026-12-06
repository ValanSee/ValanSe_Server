package com.valanse.valanse.repository;

import java.time.LocalDateTime;

/**
 * 한 회원의 주간 포인트 합계와 그 주 마지막 적립 시각(UTC)을 담는 집계 결과입니다.
 */
public record WeeklyPointTotal(long memberId, String nickname, long points, LocalDateTime lastEarnedAtUtc) {
}
