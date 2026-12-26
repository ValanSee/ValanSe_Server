package com.valanse.valanse.domain.mapping;

import com.valanse.valanse.domain.Vote;
import com.valanse.valanse.domain.VoteOption;
import com.valanse.valanse.domain.common.BaseEntity;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 비회원(익명) 투표 기록. anonId 는 클라이언트가 발급한 UUID 이며 투표당 한 번만 투표할 수 있다.
 */
@Entity
@Table(uniqueConstraints = {
        @UniqueConstraint(name = "uk_anonymous_vote_option_anon_vote", columnNames = {"anon_id", "vote_id"})
})
@Getter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class AnonymousVoteOption extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "anon_id", nullable = false, length = 36, columnDefinition = "CHAR(36)")
    private String anonId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "vote_id")
    private Vote vote;

    /**
     * vote_id 를 Vote 연관관계를 타지 않고 그대로 읽기 위한 읽기전용 섀도우 필드입니다.
     * Hibernate 7.4.8+ (HHH-20806) 는 "a.vote.id" 경로 탐색에서 Vote 의 @SQLRestriction 을
     * 적용하도록 바뀌어, 삭제된 투표의 id 가 쿼리에서 걸러지는 문제가 있어 이 필드로 우회한다.
     */
    @Column(name = "vote_id", insertable = false, updatable = false)
    private Long voteId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "vote_option_id")
    private VoteOption voteOption;

    @Column(name = "ip_hash", nullable = false, length = 64, columnDefinition = "CHAR(64)")
    private String ipHash;

    public void changeVoteOption(VoteOption voteOption) {
        this.voteOption = voteOption;
    }
}
