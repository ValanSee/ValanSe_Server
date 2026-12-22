package com.valanse.valanse.service.PurgeService;

import com.valanse.valanse.domain.Vote;
import com.valanse.valanse.domain.VoteOption;
import com.valanse.valanse.domain.enums.VoteCategory;
import com.valanse.valanse.domain.enums.VoteLabel;
import com.valanse.valanse.domain.mapping.AnonymousVoteOption;
import com.valanse.valanse.repository.AnonymousVoteOptionRepository;
import com.valanse.valanse.repository.VoteRepository;
import com.valanse.valanse.service.StorageService.StorageService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 익명 표가 있는 soft-delete 투표를 퍼지해도 예외 없이 anonymous_vote_option 이 정리됨을 검증합니다.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class SoftDeletePurgeServiceAnonymousVoteTest {

    @Autowired private SoftDeletePurgeService purgeService;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private VoteRepository voteRepository;
    @Autowired private AnonymousVoteOptionRepository anonymousVoteOptionRepository;
    @MockitoBean private StorageService storageService;

    @Test
    @DisplayName("익명 표가 있는 투표를 퍼지하면 anonymous_vote_option 도 삭제된다")
    void purge_deletesAnonymousRows() {
        Vote vote = Vote.builder().category(VoteCategory.ETC).title("익명 퍼지").content("본문").build();
        vote.addVoteOption(VoteOption.builder().content("A").label(VoteLabel.A).build());
        vote.addVoteOption(VoteOption.builder().content("B").label(VoteLabel.B).build());
        vote = voteRepository.saveAndFlush(vote);
        Long voteId = vote.getId();
        for (int i = 0; i < 2; i++) {
            anonymousVoteOptionRepository.saveAndFlush(AnonymousVoteOption.builder()
                    .anonId(UUID.randomUUID().toString()).vote(vote)
                    .voteOption(vote.getVoteOptions().get(0)).ipHash("a".repeat(64)).build());
        }
        jdbcTemplate.update("update vote set deleted_at = ? where id = ?",
                Timestamp.valueOf(LocalDateTime.now().minusDays(15)), voteId);

        PurgeResult result = purgeService.purgeExpired(LocalDateTime.now());

        assertThat(result.votesDeleted()).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "select count(*) from anonymous_vote_option where vote_id = ?", Integer.class, voteId)).isZero();
        assertThat(jdbcTemplate.queryForObject("select count(*) from vote where id = ?", Integer.class, voteId)).isZero();
    }
}
