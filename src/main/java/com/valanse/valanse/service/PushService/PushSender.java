package com.valanse.valanse.service.PushService;

import java.util.List;
import java.util.Map;

/** 푸시 발송 추상화. 운영 구현은 FcmPushSender 하나이고, 테스트는 목으로 대체합니다. */
public interface PushSender {

    SendResult send(List<String> tokens, String title, String body, Map<String, String> data);

    /**
     * @param invalidTokens 더는 쓸 수 없는 토큰(삭제 대상)
     * @param successCount  전달 성공한 토큰 수
     * @param retryable     무효가 아닌 사유로 실패한 토큰이 있어 재시도할 만한지
     */
    record SendResult(List<String> invalidTokens, int successCount, boolean retryable) {
    }
}
