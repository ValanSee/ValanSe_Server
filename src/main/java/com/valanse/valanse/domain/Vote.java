package com.valanse.valanse.domain;

import com.valanse.valanse.domain.common.BaseEntity;
import com.valanse.valanse.domain.enums.PinType;
import com.valanse.valanse.domain.enums.PinTypeConverter;
import com.valanse.valanse.domain.enums.VoteCategory;
import jakarta.persistence.*;
import lombok.*;
import java.time.LocalDateTime;
import org.hibernate.annotations.SQLRestriction;
import org.springframework.security.core.parameters.P;

import java.util.ArrayList;
import java.util.List;

@Entity
@Table(
        indexes = @Index(name = "idx_vote_deleted_at", columnList = "deleted_at"),
        uniqueConstraints = {
                @UniqueConstraint(name = "uq_vote_pin_type", columnNames = "pin_type"),
                @UniqueConstraint(
                        name = "uq_vote_content_seed_execution_id",
                        columnNames = "content_seed_execution_id"
                )
        }
)
@Getter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@SQLRestriction("deleted_at IS NULL")
/**
 * Vote 정보를 저장하고 연관관계를 표현하는 JPA 도메인 엔티티 코드입니다.
 */
public class Vote extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Enumerated(EnumType.STRING)
    private VoteCategory category; // 예: 연애, 음식, 기타

    private String title;

    @Column(columnDefinition = "TEXT")
    private String content; // 투표 상세 내용 (nullable)

    @Builder.Default
    private Integer totalVoteCount = 0; //Builder.Default 설정이 없으면 null값이 기본값이라 오류가 발생한다.

    // 반응성 관련 필드들
    @Builder.Default
    private Integer reactivityScore = 0; // 계산된 반응성 점수 (투표수 + 댓글수 + 공유수)

    private LocalDateTime reactivityUpdatedAt;// 반응성 마지막 계산 시점

    @Builder.Default
    @Convert(converter = PinTypeConverter.class)
    @Column(name = "pin_type", columnDefinition = "enum('TRENDING')")
    private PinType pinType = PinType.NONE;


    @Builder.Default
    @OneToMany(mappedBy = "vote", cascade = CascadeType.ALL)
    private List<VoteOption> voteOptions = new ArrayList<>();

    @OneToOne(mappedBy = "vote", cascade = CascadeType.ALL)
    private CommentGroup commentGroup;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "member_id")
    private Member member;

    /**
     * 이 투표를 만들어 낸 주간 콘텐츠 시드 실행 행의 id 입니다.
     * 사용자 작성 글과 관리자 수동 실행 결과는 NULL 이며, DB UNIQUE 제약이 같은 실행 건의 중복 저장을 막습니다.
     */
    @Column(name = "content_seed_execution_id")
    private Long contentSeedExecutionId;

    /** 비회원 글의 작성자 표시 닉네임입니다. */
    public static final String ANONYMOUS_NICKNAME = "익명";

    /** 비회원 작성자의 X-Anon-Id(소문자 UUID). 회원이 직접 쓴 글은 NULL 이고, claim 후에도 값을 유지합니다(소유 회원 판단용). 회원 퍼지 시 NULL 로 비웁니다. 응답으로 내보내지 않습니다. */
    @Column(name = "anonymous_id", length = 100)
    private String anonymousId;

    /** 비회원 작성 시점 IP 의 솔트 해시(SHA-256 hex). 남용 방지용이며 응답으로 내보내지 않습니다. */
    @Column(name = "anonymous_ip_hash", length = 64, columnDefinition = "CHAR(64)")
    private String anonymousIpHash;

    /** 신고 누적으로 자동 숨김된 시각입니다. NULL 이면 노출 중입니다. */
    @Column(name = "hidden_at")
    private LocalDateTime hiddenAt;

    /** 회원이 없고 anonymous_id 가 있는, claim 전 비회원 글인지 여부입니다. */
    public boolean isAnonymousAuthored() {
        return member == null && anonymousId != null;
    }

    /** 숨김 처리합니다. 이미 숨겨져 있으면 최초 숨김 시각을 그대로 둡니다. */
    public void hide(LocalDateTime at) {
        if (this.hiddenAt == null) {
            this.hiddenAt = at;
        }
    }

    /** 숨김을 해제합니다. */
    public void unhide() {
        this.hiddenAt = null;
    }

    /**
     * 자동 주간 시드의 실행 건 id 를 새깁니다. DB UNIQUE 제약이 같은 실행 건의 중복 저장을 막는 최후 방어선이 되므로,
     * 자동 단건 저장 경로만 호출합니다 — 사용자 작성 글과 관리자 수동 실행 결과는 NULL 로 남습니다.
     */
    public void markContentSeedExecution(Long contentSeedExecutionId) {
        this.contentSeedExecutionId = contentSeedExecutionId;
    }

    // 추가

    // totalVoteCount에 대한 Setter 추가
    /**
     * Vote의 setTotalVoteCount 기능을 수행하는 메서드입니다.
     */
    public void setTotalVoteCount(Integer totalVoteCount) {
        this.totalVoteCount = totalVoteCount;
    }

    // 추가 : 반응성 점수 업데이트 메서드
    /**
     * ReactivityScore 데이터를 수정하는 메서드입니다.
     */
    public void updateReactivityScore(){
        Integer commentCount = (commentGroup != null) ? commentGroup.getTotalCommentCount() : 0;
        Integer shareCount = 0; // 향후 확장용
        Integer newScore = this.totalVoteCount + commentCount + shareCount;

        if (!newScore.equals(this.reactivityScore)) {
            this.reactivityScore = newScore;
            this.reactivityUpdatedAt = LocalDateTime.now();
        }
    }

    // 편의 메서드: VoteOption 추가
    /**
     * Vote의 addVoteOption 기능을 수행하는 메서드입니다.
     */
    public void addVoteOption(VoteOption voteOption) {
        this.voteOptions.add(voteOption);
        voteOption.setVote(this);
    }

    /**
     * Vote의 pin 기능을 수행하는 메서드입니다.
     */
    public void pin(PinType pinType) {
        this.pinType = pinType;
    }

    /**
     * Vote의 unpin 기능을 수행하는 메서드입니다.
     */
    public void unpin() {
        this.pinType = PinType.NONE;
    }

}
