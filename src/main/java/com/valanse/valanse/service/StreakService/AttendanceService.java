package com.valanse.valanse.service.StreakService;

import com.valanse.valanse.dto.Attendance.AttendanceStatusResponse;

import java.time.LocalDate;

/**
 * 출석 현황 조회와 출석 체크(포인트·보너스 지급)를 정의하는 서비스 인터페이스 코드입니다.
 */
public interface AttendanceService {

    /** from/to 가 null 이면 기본값(오늘-13 ~ 오늘)을 쓴다. 범위가 잘못되면 400. */
    AttendanceStatusResponse getStatus(Long memberId, LocalDate from, LocalDate to);

    /** 오늘(KST) 출석을 기록하고 포인트를 지급한다. 이미 출석했으면 지급 없이 현재 상태를 반환한다. */
    AttendanceStatusResponse attend(Long memberId);
}
