package com.valanse.valanse.repository;

import com.valanse.valanse.domain.Member;
import com.valanse.valanse.domain.Vote;
import com.valanse.valanse.domain.VoteOption;
import com.valanse.valanse.domain.enums.PinType;
import com.valanse.valanse.domain.enums.Role;
import com.valanse.valanse.domain.enums.SocialType;
import com.valanse.valanse.domain.enums.VoteCategory;
import com.valanse.valanse.domain.enums.VoteLabel;
import com.valanse.valanse.domain.mapping.AnonymousVoteOption;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class AnonymousVoteOptionRepositoryTest {

    private static final String IP_HASH = "a".repeat(64);

    @Autowired
    private AnonymousVoteOptionRepository repository;
    @Autowired
    private VoteRepository voteRepository;
    @Autowired
    private MemberRepository memberRepository;

    @Test
    void findByAnonIdAndVoteId_returnsSaved() {
        Vote vote = saveVote();
        VoteOption option = vote.getVoteOptions().get(0);
        String anonId = UUID.randomUUID().toString();
        repository.saveAndFlush(entity(anonId, vote, option, IP_HASH));

        var found = repository.findByAnonIdAndVoteId(anonId, vote.getId());

        assertThat(found).isPresent();
        assertThat(found.get().getVoteOption().getId()).isEqualTo(option.getId());
        assertThat(repository.findAllByAnonId(anonId)).hasSize(1);
    }

    @Test
    void uniqueAnonAndVote() {
        Vote vote = saveVote();
        VoteOption option = vote.getVoteOptions().get(0);
        String anonId = UUID.randomUUID().toString();
        repository.saveAndFlush(entity(anonId, vote, option, IP_HASH));

        assertThatThrownBy(() -> {
            repository.save(entity(anonId, vote, option, IP_HASH));
            repository.flush();
        }).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void countByIpHashAfter() {
        Vote vote = saveVote();
        Vote otherVote = saveVote();
        VoteOption option = vote.getVoteOptions().get(0);
        for (int i = 0; i < 3; i++) {
            repository.save(entity(UUID.randomUUID().toString(), vote, option, IP_HASH));
        }
        repository.flush();

        LocalDateTime since = LocalDateTime.now().minusHours(24);
        assertThat(repository.countByVoteIdAndIpHashAndCreatedAtAfter(vote.getId(), IP_HASH, since)).isEqualTo(3);
        assertThat(repository.countByVoteIdAndIpHashAndCreatedAtAfter(otherVote.getId(), IP_HASH, since)).isZero();
    }

    private AnonymousVoteOption entity(String anonId, Vote vote, VoteOption option, String ipHash) {
        return AnonymousVoteOption.builder()
                .anonId(anonId)
                .vote(vote)
                .voteOption(option)
                .ipHash(ipHash)
                .build();
    }

    private Vote saveVote() {
        String key = UUID.randomUUID().toString();
        Member member = memberRepository.save(Member.builder()
                .socialId(key)
                .email(key + "@example.com")
                .name("n")
                .nickname("n" + key.substring(0, 8))
                .role(Role.USER)
                .socialType(SocialType.KAKAO)
                .build());
        Vote vote = Vote.builder()
                .member(member)
                .title("vote")
                .content("content")
                .category(VoteCategory.ALL)
                .totalVoteCount(0)
                .pinType(PinType.NONE)
                .build();
        vote.addVoteOption(VoteOption.builder().content("A").label(VoteLabel.A).voteCount(0).build());
        vote.addVoteOption(VoteOption.builder().content("B").label(VoteLabel.B).voteCount(0).build());
        return voteRepository.saveAndFlush(vote);
    }
}
