package com.valanse.valanse.domain.mapping;

import com.valanse.valanse.domain.Member;
import com.valanse.valanse.domain.common.BaseEntity;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(
        name = "member_anonymous_block",
        uniqueConstraints = {
                @UniqueConstraint(name = "uk_member_anonymous_block", columnNames = {"blocker_id", "blocked_anonymous_id"})
        }
)
@Getter
@NoArgsConstructor
@AllArgsConstructor
@Builder
/**
 * 회원이 비회원 작성자(anonymous_id)를 차단한 관계를 저장하는 JPA 도메인 엔티티 코드입니다.
 * blockedAnonymousId 는 응답으로 내보내지 않습니다.
 */
public class MemberAnonymousBlock extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "blocker_id", nullable = false)
    private Member blocker;

    @Column(name = "blocked_anonymous_id", nullable = false, length = 100)
    private String blockedAnonymousId;
}
