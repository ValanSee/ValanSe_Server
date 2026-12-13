package com.valanse.valanse.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.LocalDateTime;

/**
 * 회원별 푸시 알림 설정. 기본값은 매일 알림 꺼짐, 댓글·답글 알림 켜짐.
 */
@Entity
@Table(name = "member_push_setting")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Builder
public class MemberPushSetting {

    @Id
    @Column(name = "member_id")
    private Long memberId;

    @Builder.Default
    @Column(name = "daily_enabled", nullable = false)
    private boolean dailyEnabled = false;

    @Column(name = "daily_consented_at")
    private LocalDateTime dailyConsentedAt;

    @Column(name = "daily_withdrawn_at")
    private LocalDateTime dailyWithdrawnAt;

    @Builder.Default
    @Column(name = "comment_enabled", nullable = false)
    private boolean commentEnabled = true;

    @Builder.Default
    @Column(name = "reply_enabled", nullable = false)
    private boolean replyEnabled = true;

    @UpdateTimestamp
    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    /** 매일 알림 설정을 바꿉니다. 켜면 동의 시각, 끄면 철회 시각을 now 로 남깁니다. */
    public void changeDaily(boolean enabled, LocalDateTime now) {
        this.dailyEnabled = enabled;
        if (enabled) {
            this.dailyConsentedAt = now;
        } else {
            this.dailyWithdrawnAt = now;
        }
    }

    public void changeComment(boolean enabled) {
        this.commentEnabled = enabled;
    }

    public void changeReply(boolean enabled) {
        this.replyEnabled = enabled;
    }
}
