package com.valanse.valanse.domain;

import com.valanse.valanse.domain.common.BaseEntity;
import com.valanse.valanse.domain.mapping.CommentLike;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(
        indexes = @Index(name = "idx_comment_purge", columnList = "deleted_at,purged_at"),
        uniqueConstraints = @UniqueConstraint(
                name = "uq_comment_content_seed_execution_id",
                columnNames = "content_seed_execution_id"
        )
)
@Getter
@NoArgsConstructor
@AllArgsConstructor
@Builder
/**
 * Comment 정보를 저장하고 연관관계를 표현하는 JPA 도메인 엔티티 코드입니다.
 */
public class Comment extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(length = 255)
    private String title;  // 댓글 제목 추가

    @Column(columnDefinition = "TEXT")
    private String content;

    private Integer likeCount;

    private Integer replyCount; // 대댓글 개수

    private LocalDateTime purgedAt;

    /**
     * 이 댓글을 만들어 낸 주간 콘텐츠 시드 실행 행의 id 입니다.
     * 사용자 작성 댓글과 관리자 수동 실행 결과는 NULL 이며, DB UNIQUE 제약이 같은 실행 건의 중복 저장을 막습니다.
     */
    @Column(name = "content_seed_execution_id")
    private Long contentSeedExecutionId;

    /**
     * 자동 주간 시드의 실행 건 id 를 새깁니다. DB UNIQUE 제약이 같은 실행 건의 중복 저장을 막는 최후 방어선이 되므로,
     * 자동 단건 저장 경로만 호출합니다 — 사용자 작성 댓글과 관리자 수동 실행 결과는 NULL 로 남습니다.
     */
    public void markContentSeedExecution(Long contentSeedExecutionId) {
        this.contentSeedExecutionId = contentSeedExecutionId;
    }

    @ManyToOne
    @JoinColumn(name = "member_id")
    private Member member; // Comment : Member = N : 1

    @ManyToOne
    @JoinColumn(name = "comment_group_id")
    private CommentGroup commentGroup; // Comment : CommentGroup = N : 1

    @Builder.Default
    @OneToMany(mappedBy = "comment", cascade = CascadeType.ALL)
    private List<CommentLike> likes = new ArrayList<>(); // Comment : CommentLike = 1 : N

    // Comment(replies) : Comment(parent) = N : 1
    @ManyToOne
    @JoinColumn(name = "parent_id")
    private Comment parent;

    @ManyToOne
    @JoinColumn(name = "vote_option_id")
    private VoteOption voteOption;

    @Builder.Default
    @OneToMany(mappedBy = "parent", cascade = CascadeType.ALL)
    private List<Comment> replies = new ArrayList<>();

    /**
     * ReplyCount 데이터를 수정하는 메서드입니다.
     */
    public void updateReplyCount(int newCount) {
        this.replyCount = newCount;
    }

    /**
     * Comment의 setLikeCount 기능을 수행하는 메서드입니다.
     */
    public void setLikeCount(int count) {
        this.likeCount = count;
    }

    public void markDeleted() {
        softDelete();
        this.title = null;
        this.content = "삭제된 댓글입니다";
    }
}
