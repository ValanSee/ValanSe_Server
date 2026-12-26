package com.valanse.valanse.common.alert;

/**
 * 푸시 발송 스케줄러가 연속으로 실패했음을 Discord 알림 계층에 전달하는 이벤트입니다.
 */
public record PushDispatchEvent(int consecutiveFailures, String detail) {
}
