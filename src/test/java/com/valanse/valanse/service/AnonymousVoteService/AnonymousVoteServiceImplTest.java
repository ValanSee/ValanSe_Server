package com.valanse.valanse.service.AnonymousVoteService;

import com.valanse.valanse.common.api.ApiException;
import com.valanse.valanse.common.message.VoteErrorMessage;
import com.valanse.valanse.domain.DailyVote;
import com.valanse.valanse.domain.Vote;
import com.valanse.valanse.domain.VoteOption;
import com.valanse.valanse.domain.enums.DailyVoteSource;
import com.valanse.valanse.domain.enums.VoteCategory;
import com.valanse.valanse.domain.enums.VoteLabel;
import com.valanse.valanse.dto.Vote.VoteCancleResponseDto;
import com.valanse.valanse.repository.AnonymousVoteOptionRepository;
import com.valanse.valanse.repository.DailyVoteParticipationRepository;
import com.valanse.valanse.repository.DailyVoteRepository;
import com.valanse.valanse.repository.VoteOptionRepository;
import com.valanse.valanse.repository.VoteRepository;
import com.valanse.valanse.service.PointService.PointService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import jakarta.persistence.EntityManager;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * 익명 투표 처리 서비스를 실제 DB(H2)로 검증합니다. ipHash 는 CHAR(64) 에 맞춰 64자 hex 를 사용합니다.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class AnonymousVoteServiceImplTest {

    private static final String IP_A = "a".repeat(64);

    @Autowired private AnonymousVoteService service;
    @Autowired private VoteRepository voteRepository;
    @Autowired private VoteOptionRepository voteOptionRepository;
    @Autowired private AnonymousVoteOptionRepository anonymousVoteOptionRepository;
    @Autowired private DailyVoteRepository dailyVoteRepository;
    @Autowired private DailyVoteParticipationRepository participationRepository;
    @Autowired private Clock clock;
    @Autowired private EntityManager entityManager;
    @MockBean private PointService pointService;

    private Vote vote;
    private VoteOption optionA;
    private VoteOption optionB;

    @BeforeEach
    void setUp() {
        vote = voteRepository.saveAndFlush(Vote.builder()
                .category(VoteCategory.ETC).title("익명투표").content("본문").totalVoteCount(0).build());
        optionA = voteOptionRepository.saveAndFlush(VoteOption.builder()
                .vote(vote).content("A").label(VoteLabel.A).voteCount(0).build());
        optionB = voteOptionRepository.saveAndFlush(VoteOption.builder()
                .vote(vote).content("B").label(VoteLabel.B).voteCount(0).build());
    }

    private static String anon() {
        return UUID.randomUUID().toString();
    }

    @Test
    @DisplayName("첫 투표는 카운터를 올린다")
    void firstVote_incrementsCounters() {
        VoteCancleResponseDto res = service.processAnonymousVote(anon(), IP_A, vote.getId(), optionA.getId());

        assertThat(res.isVoted()).isTrue();
        assertThat(res.getTotalVoteCount()).isEqualTo(1);
        assertThat(res.getVoteOptionCount()).isEqualTo(1);
        assertThat(res.getVoteOptionId()).isEqualTo(optionA.getId());
        assertThat(res.getDaily()).isNull();
    }

    @Test
    @DisplayName("같은 선택지를 다시 누르면 취소된다")
    void sameOption_cancels() {
        String anonId = anon();
        service.processAnonymousVote(anonId, IP_A, vote.getId(), optionA.getId());
        VoteCancleResponseDto res = service.processAnonymousVote(anonId, IP_A, vote.getId(), optionA.getId());

        assertThat(res.isVoted()).isFalse();
        assertThat(res.getTotalVoteCount()).isZero();
        assertThat(res.getVoteOptionCount()).isZero();
        assertThat(anonymousVoteOptionRepository.findByAnonIdAndVoteId(anonId, vote.getId())).isEmpty();
    }

    @Test
    @DisplayName("같은 익명 식별자가 두 번 요청하면 예외 없이 두 번째가 취소한다")
    void sameAnonTwice_secondCancels() {
        String anonId = anon();
        VoteCancleResponseDto first = service.processAnonymousVote(anonId, IP_A, vote.getId(), optionA.getId());
        VoteCancleResponseDto second = service.processAnonymousVote(anonId, IP_A, vote.getId(), optionA.getId());

        assertThat(first.isVoted()).isTrue();
        assertThat(second.isVoted()).isFalse();
        assertThat(second.getTotalVoteCount()).isZero();
    }

    @Test
    @DisplayName("다른 선택지를 누르면 기존 행을 갱신하며 재선택된다")
    void otherOption_switches() {
        String anonId = anon();
        service.processAnonymousVote(anonId, IP_A, vote.getId(), optionA.getId());
        VoteCancleResponseDto res = service.processAnonymousVote(anonId, IP_A, vote.getId(), optionB.getId());

        assertThat(res.isVoted()).isTrue();
        assertThat(res.getTotalVoteCount()).isEqualTo(1);
        assertThat(res.getVoteOptionCount()).isEqualTo(1);
        assertThat(voteOptionRepository.findById(optionA.getId()).orElseThrow().getVoteCount()).isZero();
        assertThat(voteOptionRepository.findById(optionB.getId()).orElseThrow().getVoteCount()).isEqualTo(1);
        assertThat(anonymousVoteOptionRepository.findAllByAnonId(anonId)).hasSize(1);
        assertThat(anonymousVoteOptionRepository.findByAnonIdAndVoteId(anonId, vote.getId()).orElseThrow()
                .getVoteOption().getId()).isEqualTo(optionB.getId());
    }

    @Test
    @DisplayName("같은 IP 의 여섯 번째 새 투표는 429 로 막고 카운터는 5 를 유지한다")
    void ipLimit_blocksSixthNewInsert() {
        for (int i = 0; i < 5; i++) {
            service.processAnonymousVote(anon(), IP_A, vote.getId(), optionA.getId());
        }

        assertThatThrownBy(() -> service.processAnonymousVote(anon(), IP_A, vote.getId(), optionA.getId()))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
                    assertThat(e.getMessage()).isEqualTo(VoteErrorMessage.ANONYMOUS_VOTE_RATE_LIMITED.message());
                });
        assertThat(voteRepository.findById(vote.getId()).orElseThrow().getTotalVoteCount()).isEqualTo(5);
        assertThat(voteOptionRepository.findById(optionA.getId()).orElseThrow().getVoteCount()).isEqualTo(5);
    }

    @Test
    @DisplayName("한도가 찬 상태에서도 기존 기록의 취소는 성공한다")
    void ipLimit_doesNotBlockToggleOfExisting() {
        String existing = anon();
        service.processAnonymousVote(existing, IP_A, vote.getId(), optionA.getId());
        for (int i = 0; i < 4; i++) {
            service.processAnonymousVote(anon(), IP_A, vote.getId(), optionA.getId());
        }

        VoteCancleResponseDto res = service.processAnonymousVote(existing, IP_A, vote.getId(), optionA.getId());

        assertThat(res.isVoted()).isFalse();
        assertThat(res.getTotalVoteCount()).isEqualTo(4);
    }

    @Test
    @DisplayName("다른 투표의 선택지면 400")
    void optionNotBelongToVote_400() {
        Vote other = voteRepository.saveAndFlush(Vote.builder()
                .category(VoteCategory.ETC).title("다른투표").content("본문").totalVoteCount(0).build());
        VoteOption foreign = voteOptionRepository.saveAndFlush(VoteOption.builder()
                .vote(other).content("X").label(VoteLabel.A).voteCount(0).build());

        assertThatThrownBy(() -> service.processAnonymousVote(anon(), IP_A, vote.getId(), foreign.getId()))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(e.getMessage()).isEqualTo(VoteErrorMessage.VOTE_OPTION_NOT_BELONG_TO_VOTE.message());
                });
    }

    @Test
    @DisplayName("삭제된 투표는 회원 경로와 같이 404")
    void deletedVote_404() {
        vote.softDelete();
        voteRepository.saveAndFlush(vote);
        entityManager.clear(); // 실제 요청처럼 새 영속성 컨텍스트에서 조회 (@Where 로 걸러짐)

        assertThatThrownBy(() -> service.processAnonymousVote(anon(), IP_A, vote.getId(), optionA.getId()))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(e.getMessage()).isEqualTo(VoteErrorMessage.VOTE_NOT_FOUND.message());
                });
    }

    @Test
    @DisplayName("작성자 포인트를 주지 않는다")
    void noAuthorPoint() {
        service.processAnonymousVote(anon(), IP_A, vote.getId(), optionA.getId());

        verifyNoInteractions(pointService);
    }

    @Test
    @DisplayName("오늘의 밸런스 투표도 카운터만 올리고 참여 기록은 만들지 않는다")
    void dailyVote_countersOnly() {
        dailyVoteRepository.saveAndFlush(DailyVote.builder()
                .voteDate(LocalDate.now(clock)).voteId(vote.getId()).source(DailyVoteSource.AUTO)
                .optionAId(optionA.getId()).optionBId(optionB.getId()).build());

        VoteCancleResponseDto res = service.processAnonymousVote(anon(), IP_A, vote.getId(), optionA.getId());

        assertThat(res.getTotalVoteCount()).isEqualTo(1);
        assertThat(res.getVoteOptionCount()).isEqualTo(1);
        assertThat(res.getDaily()).isNull();
        assertThat(participationRepository.count()).isZero();
    }
}
