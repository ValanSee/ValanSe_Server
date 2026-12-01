package com.valanse.valanse.common.message;

/**
 * 출석 도메인에서 사용하는 고정 메시지를 정의하는 enum 코드입니다.
 */
public enum AttendanceErrorMessage {
    ATTENDANCE_RANGE_INVALID("from 이 to 보다 늦을 수 없고 범위는 최대 62일입니다."),
    ATTENDANCE_ALREADY_PROCESSED("이미 처리 중인 출석 요청입니다. 잠시 후 출석 현황을 다시 조회해주세요.");

    private final String message;

    AttendanceErrorMessage(String message) {
        this.message = message;
    }

    /**
     * AttendanceErrorMessage의 message 기능을 수행하는 메서드입니다.
     */
    public String message() {
        return message;
    }
}
