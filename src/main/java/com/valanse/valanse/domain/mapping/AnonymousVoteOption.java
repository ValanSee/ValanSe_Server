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

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "vote_option_id")
    private VoteOption voteOption;

    @Column(name = "ip_hash", nullable = false, length = 64, columnDefinition = "CHAR(64)")
    private String ipHash;

    public void changeVoteOption(VoteOption voteOption) {
        this.voteOption = voteOption;
    }
}
