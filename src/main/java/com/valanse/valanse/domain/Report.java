package com.valanse.valanse.domain;

import com.valanse.valanse.domain.common.BaseEntity;
import com.valanse.valanse.domain.enums.ReportReason;
import com.valanse.valanse.domain.enums.ReportType;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(uniqueConstraints = {
        @UniqueConstraint(
                name = "uk_report_member_type_target",
                columnNames = {"member_id", "report_type", "target_id"}
        )
})
@Builder
@Getter
@NoArgsConstructor
@AllArgsConstructor
/**
 * Report 정보를 저장하고 연관관계를 표현하는 JPA 도메인 엔티티 코드입니다.
 */
public class Report extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "member_id")
    private Member member;

    @Enumerated(EnumType.STRING)
    private ReportType reportType;

    private Long targetId;

    @Enumerated(EnumType.STRING)
    private ReportReason reason;

    @Column(columnDefinition = "TEXT")
    private String content;

    /** 자동 숨김 집계에 포함되는 신고인지 여부입니다. 배포 이전 신고는 FALSE(소급 없음)입니다. */
    @Builder.Default
    @Column(name = "counts_toward_auto_hide", nullable = false)
    private boolean countsTowardAutoHide = true;
}
