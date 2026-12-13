package com.valanse.valanse.domain;

import com.valanse.valanse.domain.enums.PushPlatform;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.type.SqlTypes;

import java.time.LocalDateTime;

/**
 * FCM 토큰을 가진 푸시 수신 기기. 비회원이면 memberId 가 NULL 이고, 이때 매일 알림 설정은 기기에 저장한다.
 */
@Entity
@Table(
        name = "push_device",
        uniqueConstraints = @UniqueConstraint(name = "uk_push_device_token", columnNames = "token"),
        indexes = @Index(name = "idx_push_device_member", columnList = "member_id")
)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Builder
public class PushDevice {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "token", nullable = false)
    private String token;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "platform", nullable = false, length = 10)
    private PushPlatform platform;

    // 회원이 삭제되면 DB 에서 NULL 로 바뀐다(ON DELETE SET NULL)
    @Column(name = "member_id")
    private Long memberId;

    @Column(name = "daily_enabled", nullable = false)
    private boolean dailyEnabled;

    @Column(name = "daily_consented_at")
    private LocalDateTime dailyConsentedAt;

    @Column(name = "daily_withdrawn_at")
    private LocalDateTime dailyWithdrawnAt;

    @Column(name = "app_version")
    private Integer appVersion;

    @Column(name = "last_seen_at")
    private LocalDateTime lastSeenAt;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at")
    private LocalDateTime updatedAt;
}
