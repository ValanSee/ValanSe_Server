package com.valanse.valanse.domain;

import com.valanse.valanse.domain.enums.PushStatus;
import com.valanse.valanse.domain.enums.PushType;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 보낼 푸시 알림 대기열. 같은 group_key 의 PENDING 행은 묶어서(bundleCount) 보내고,
 * dedupe_key(NULL 없는 유니크 키)로 중복 적재를 막는다.
 */
@Entity
@Table(
        name = "push_outbox",
        uniqueConstraints = @UniqueConstraint(name = "uk_push_outbox_dedupe_key", columnNames = "dedupe_key"),
        indexes = {
                @Index(name = "idx_push_outbox_status_send_after", columnList = "status, send_after"),
                @Index(name = "idx_push_outbox_group_status", columnList = "group_key, status")
        }
)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Builder
public class PushOutbox {

    private static final Pattern COMMENT_DEDUPE_KEY = Pattern.compile("^(?:COMMENT|REPLY):C(\\d+):M\\d+$");

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "type", nullable = false, length = 20)
    private PushType type;

    @Column(name = "member_id")
    private Long memberId;

    @Column(name = "device_id")
    private Long deviceId;

    @Column(name = "group_key", nullable = false, length = 100)
    private String groupKey;

    @Column(name = "title", nullable = false, length = 100)
    private String title;

    @Column(name = "body", nullable = false)
    private String body;

    @Column(name = "link", nullable = false)
    private String link;

    @Column(name = "send_after", nullable = false)
    private LocalDateTime sendAfter;

    @Builder.Default
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "status", nullable = false, length = 10)
    private PushStatus status = PushStatus.PENDING;

    @Builder.Default
    @Column(name = "attempts", nullable = false)
    private int attempts = 0;

    @Column(name = "sent_at")
    private LocalDateTime sentAt;

    @Column(name = "comment_snippet", length = 30)
    private String commentSnippet;

    @Builder.Default
    @Column(name = "bundle_count", nullable = false)
    private int bundleCount = 1;

    @Column(name = "dedupe_key", nullable = false, length = 100)
    private String dedupeKey;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;

    /** 댓글·답글 행의 원 댓글 id. dedupe_key({type}:C{commentId}:M{receiverId})에서 읽고, 형식이 다르면 비어 있습니다. */
    public Optional<Long> sourceCommentId() {
        if (dedupeKey == null) {
            return Optional.empty();
        }
        Matcher matcher = COMMENT_DEDUPE_KEY.matcher(dedupeKey);
        return matcher.matches() ? Optional.of(Long.parseLong(matcher.group(1))) : Optional.empty();
    }

    public void markSent(LocalDateTime now) {
        this.status = PushStatus.SENT;
        this.sentAt = now;
    }

    /** 방해 금지 시간에 걸린 행을 다음 발송 가능 시각으로 미룹니다(PENDING·시도 횟수 유지). */
    public void deferTo(LocalDateTime sendAfterUtc) {
        this.sendAfter = sendAfterUtc;
    }

    public void markSkipped() {
        this.status = PushStatus.SKIPPED;
    }

    /** 발송 직전에 시도 횟수를 하나 올립니다. 발송 뒤 저장이 실패해도 같은 행을 무한히 다시 보내지 않게 먼저 저장합니다. */
    public void claimAttempt() {
        this.attempts += 1;
    }

    /** 일시 실패 뒤 호출합니다. 이미 maxAttempts 번 시도했으면 FAILED 로 확정하고, 아니면 PENDING 으로 남겨 재시도합니다. */
    public void failIfExhausted(int maxAttempts) {
        if (this.attempts >= maxAttempts) {
            this.status = PushStatus.FAILED;
        }
    }

    /** 같은 group_key 의 새 알림이 들어와 묶일 때 개수와 본문을 갱신합니다. send_after 와 dedupe_key 는 유지합니다. */
    public void bundle(String newBody) {
        this.bundleCount += 1;
        this.body = newBody;
    }
}
