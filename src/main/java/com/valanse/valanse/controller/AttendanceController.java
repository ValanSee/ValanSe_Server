package com.valanse.valanse.controller;

import com.valanse.valanse.common.api.ApiException;
import com.valanse.valanse.common.auth.SecurityUtils;
import com.valanse.valanse.dto.Attendance.AttendanceStatusResponse;
import com.valanse.valanse.service.StreakService.AttendanceService;
import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

/**
 * 출석 현황 조회와 출석 체크 API를 제공하는 컨트롤러 코드입니다. 로그인한 회원만 사용할 수 있습니다.
 */
@RestController
@RequestMapping("/attendance")
@RequiredArgsConstructor
public class AttendanceController {

    private final AttendanceService attendanceService;

    @Operation(
            summary = "내 출석 현황 조회",
            description = "오늘 출석 여부, 현재 연속 일수, 다음 주간 보너스, 한 달 개근 가능 여부와 출석한 날짜(내림차순)를 반환합니다. " +
                    "from/to(yyyy-MM-dd) 기본값은 오늘-13 ~ 오늘이며 범위는 최대 62일입니다. 범위가 잘못되면 400입니다."
    )
    @GetMapping("/me")
    public AttendanceStatusResponse getMyStatus(
            @RequestParam(name = "from", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(name = "to", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to
    ) {
        return attendanceService.getStatus(requireMemberId(), from, to);
    }

    @Operation(
            summary = "출석 체크",
            description = "KST 기준 오늘 출석을 기록하고 1포인트를 지급합니다. 연속 7일 배수와 말일 개근이면 보너스가 reward 에 담깁니다. " +
                    "이미 출석했으면 지급 없이 현재 상태(reward null)를 반환하며, 동시 중복 요청은 409입니다."
    )
    @PostMapping
    public AttendanceStatusResponse attend() {
        return attendanceService.attend(requireMemberId());
    }

    private Long requireMemberId() {
        Long memberId = SecurityUtils.currentMemberIdOrNull();
        if (memberId == null) {
            throw new ApiException("로그인이 필요합니다.", HttpStatus.UNAUTHORIZED);
        }
        return memberId;
    }
}
