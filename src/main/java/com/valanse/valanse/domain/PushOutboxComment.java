package com.valanse.valanse.domain;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDateTime;

/**
 * 댓글·답글 알림 대기 행(push_outbox)에 묶인 댓글 id 를 기록합니다.
 * 발송 직전에 묶인 댓글 중 유효한(삭제되지 않았고 작성자가 차단되지 않은) 댓글이 하나라도 남았는지 확인하는 데 씁니다.
 * 댓글은 퍼지로 행 자체가 지워질 수 있어 comment_id 에는 외래 키를 걸지 않습니다(기록이 남아야 무효임을 확인할 수 있음).
 */
@Entity
@Table(
        name = "push_outbox_comment",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_push_outbox_comment_outbox_comment",
                columnNames = {"outbox_id", "comment_id"}
        )
)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Builder
public class PushOutboxComment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "outbox_id", nullable = false)
    private Long outboxId;

    @Column(name = "comment_id", nullable = false)
    private Long commentId;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;
}
