package com.valanse.valanse.service.PushService;

import com.google.firebase.messaging.BatchResponse;
import com.google.firebase.messaging.FirebaseMessaging;
import com.google.firebase.messaging.FirebaseMessagingException;
import com.google.firebase.messaging.MessagingErrorCode;
import com.google.firebase.messaging.MulticastMessage;
import com.google.firebase.messaging.SendResponse;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** FCM 응답(토큰별 성공·오류 코드)을 SendResult 로 옮기는 규칙을 목 FirebaseMessaging 으로 검증합니다. */
class FcmPushSenderTest {

    private final FirebaseMessaging firebaseMessaging = mock(FirebaseMessaging.class);
    private final FcmPushSender sender = new FcmPushSender(firebaseMessaging);

    private static SendResponse ok() {
        SendResponse response = mock(SendResponse.class);
        when(response.isSuccessful()).thenReturn(true);
        return response;
    }

    private static SendResponse error(MessagingErrorCode code) {
        FirebaseMessagingException exception = mock(FirebaseMessagingException.class);
        when(exception.getMessagingErrorCode()).thenReturn(code);
        SendResponse response = mock(SendResponse.class);
        when(response.isSuccessful()).thenReturn(false);
        when(response.getException()).thenReturn(exception);
        return response;
    }

    private void respond(SendResponse... responses) throws Exception {
        int successCount = (int) Arrays.stream(responses).filter(SendResponse::isSuccessful).count();
        BatchResponse batch = mock(BatchResponse.class);
        when(batch.getResponses()).thenReturn(Arrays.asList(responses));
        when(batch.getSuccessCount()).thenReturn(successCount);
        when(firebaseMessaging.sendEachForMulticast(any(MulticastMessage.class))).thenReturn(batch);
    }

    private PushSender.SendResult send(String... tokens) {
        return sender.send(List.of(tokens), "발란세", "본문", Map.of("link", "/", "type", "COMMENT"));
    }

    @Test
    void UNREGISTERED_와_INVALID_ARGUMENT_는_무효토큰() throws Exception {
        respond(error(MessagingErrorCode.UNREGISTERED), error(MessagingErrorCode.INVALID_ARGUMENT));

        PushSender.SendResult result = send("tok-a", "tok-b");

        assertThat(result.invalidTokens()).containsExactly("tok-a", "tok-b");
        assertThat(result.successCount()).isZero();
        assertThat(result.retryable()).isFalse();
    }

    @Test
    void 그_밖의_오류는_재시도_대상() throws Exception {
        respond(error(MessagingErrorCode.UNAVAILABLE));

        PushSender.SendResult result = send("tok-a");

        assertThat(result.invalidTokens()).isEmpty();
        assertThat(result.retryable()).isTrue();
    }

    @Test
    void 섞인_응답은_같은_순서의_토큰에_대응한다() throws Exception {
        respond(ok(), error(MessagingErrorCode.UNREGISTERED), error(MessagingErrorCode.INTERNAL), ok(),
                error(MessagingErrorCode.INVALID_ARGUMENT));

        PushSender.SendResult result = send("tok-0", "tok-1", "tok-2", "tok-3", "tok-4");

        assertThat(result.invalidTokens()).containsExactly("tok-1", "tok-4");
        assertThat(result.successCount()).isEqualTo(2);
        assertThat(result.retryable()).isTrue();
    }

    @Test
    void 호출_자체가_실패하면_재시도_대상() throws Exception {
        when(firebaseMessaging.sendEachForMulticast(any(MulticastMessage.class)))
                .thenThrow(mock(FirebaseMessagingException.class));

        PushSender.SendResult result = send("tok-a");

        assertThat(result.invalidTokens()).isEmpty();
        assertThat(result.successCount()).isZero();
        assertThat(result.retryable()).isTrue();
    }

    @Test
    void 호출중_런타임_예외도_재시도_대상() throws Exception {
        when(firebaseMessaging.sendEachForMulticast(any(MulticastMessage.class)))
                .thenThrow(new IllegalStateException("network"));

        assertThat(send("tok-a").retryable()).isTrue();
    }
}
