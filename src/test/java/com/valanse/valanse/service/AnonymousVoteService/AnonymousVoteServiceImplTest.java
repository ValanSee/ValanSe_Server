package com.valanse.valanse.service.AnonymousVoteService;

import com.valanse.valanse.common.api.ApiException;
import com.valanse.valanse.common.message.VoteErrorMessage;
import com.valanse.valanse.domain.DailyVote;
import com.valanse.valanse.domain.Member;
import com.valanse.valanse.domain.Vote;
import com.valanse.valanse.domain.VoteOption;
import com.valanse.valanse.domain.enums.DailyVoteSource;
import com.valanse.valanse.domain.enums.Role;
import com.valanse.valanse.domain.enums.SocialType;
import com.valanse.valanse.domain.enums.VoteCategory;
import com.valanse.valanse.domain.enums.VoteLabel;
import com.valanse.valanse.domain.mapping.MemberVoteOption;
import com.valanse.valanse.dto.Vote.AnonymousClaimResult;
import com.valanse.valanse.dto.Vote.VoteCancleResponseDto;
import com.valanse.valanse.repository.AnonymousVoteOptionRepository;
import com.valanse.valanse.repository.DailyVoteParticipationRepository;
import com.valanse.valanse.repository.DailyVoteRepository;
import com.valanse.valanse.repository.MemberRepository;
import com.valanse.valanse.repository.MemberVoteOptionRepository;
import com.valanse.valanse.repository.VoteOptionRepository;
import com.valanse.valanse.repository.VoteRepository;
import com.valanse.valanse.service.PointService.PointService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import jakarta.persistence.EntityManager;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.TimeZone;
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
    @Autowired private MemberRepository memberRepository;
    @Autowired private MemberVoteOptionRepository memberVoteOptionRepository;
    @MockitoBean private PointService pointService;

    private final TimeZone originalZone = TimeZone.getDefault();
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

    @AfterEach
    void restoreZone() {
        TimeZone.setDefault(originalZone);
    }

    private void ageRows(String anonId, long hours) {
        entityManager.flush();
        entityManager.createNativeQuery("update anonymous_vote_option set created_at = ? where anon_id = ?")
                .setParameter(1, LocalDateTime.now().minusHours(hours))
                .setParameter(2, anonId)
                .executeUpdate();
        entityManager.clear();
    }

    @Test
    @DisplayName("IP 한도 창은 JVM 이 UTC 여도 24시간이다 (23시간 전 기록은 포함, 25시간 전은 제외)")
    void ipLimit_windowIs24Hours_whenJvmZoneIsUtc() {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        String old23a = anon();
        String old23b = anon();
        String old25 = anon();
        for (String id : new String[]{old23a, old23b, old25}) {
            service.processAnonymousVote(id, IP_A, vote.getId(), optionA.getId());
        }
        service.processAnonymousVote(anon(), IP_A, vote.getId(), optionA.getId());
        service.processAnonymousVote(anon(), IP_A, vote.getId(), optionA.getId());
        ageRows(old23a, 23);
        ageRows(old23b, 23);
        ageRows(old25, 25);

        // 창 안: 23h 2건 + 최근 2건 = 4건 -> 새 삽입 허용 (5건째)
        service.processAnonymousVote(anon(), IP_A, vote.getId(), optionA.getId());
        // 이제 창 안 5건 -> 막힘 (25h 기록은 제외되어 있었음)
        assertThatThrownBy(() -> service.processAnonymousVote(anon(), IP_A, vote.getId(), optionA.getId()))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS));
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

    // ---- claim ----

    private Member newMember() {
        String sid = "claim-" + System.nanoTime();
        return memberRepository.saveAndFlush(Member.builder().socialId(sid).email(sid + "@example.com")
                .name(sid).nickname(sid).role(Role.USER).socialType(SocialType.KAKAO).build());
    }

    private int total() {
        return voteRepository.findById(vote.getId()).orElseThrow().getTotalVoteCount();
    }

    private int count(VoteOption option) {
        return voteOptionRepository.findById(option.getId()).orElseThrow().getVoteCount();
    }

    @Test
    @DisplayName("claim: 회원 표가 없으면 같은 옵션으로 회원 표를 만들고 익명 행을 지운다, 카운터 그대로")
    void claim_noMemberVote_moves() {
        Member member = newMember();
        String anonId = anon();
        service.processAnonymousVote(anonId, IP_A, vote.getId(), optionA.getId());

        AnonymousClaimResult result = service.claim(member.getId(), anonId);

        assertThat(result).isEqualTo(new AnonymousClaimResult(1, 0, 0, 0));
        MemberVoteOption mvo = memberVoteOptionRepository.findByMemberIdAndVoteId(member.getId(), vote.getId()).orElseThrow();
        assertThat(mvo.getVoteOption().getId()).isEqualTo(optionA.getId());
        assertThat(anonymousVoteOptionRepository.findAllByAnonId(anonId)).isEmpty();
        assertThat(total()).isEqualTo(1);
        assertThat(count(optionA)).isEqualTo(1);
        verifyNoInteractions(pointService);
        assertThat(participationRepository.count()).isZero();
    }

    @Test
    @DisplayName("claim: 회원 표가 있으면 회원 표 유지, 익명 행 삭제, 익명 옵션·total 1 감소")
    void claim_memberAlreadyVoted_mergesAndDecrements() {
        Member member = newMember();
        memberVoteOptionRepository.saveAndFlush(MemberVoteOption.builder()
                .member(member).vote(vote).voteOption(optionB).build());
        optionB.setVoteCount(1);
        vote.setTotalVoteCount(1);
        voteOptionRepository.saveAndFlush(optionB);
        voteRepository.saveAndFlush(vote);
        String anonId = anon();
        service.processAnonymousVote(anonId, IP_A, vote.getId(), optionA.getId());
        assertThat(total()).isEqualTo(2);

        AnonymousClaimResult result = service.claim(member.getId(), anonId);

        assertThat(result).isEqualTo(new AnonymousClaimResult(0, 1, 0, 0));
        assertThat(memberVoteOptionRepository.findByMemberIdAndVoteId(member.getId(), vote.getId()).orElseThrow()
                .getVoteOption().getId()).isEqualTo(optionB.getId());
        assertThat(anonymousVoteOptionRepository.findAllByAnonId(anonId)).isEmpty();
        assertThat(total()).isEqualTo(1);
        assertThat(count(optionA)).isZero();
        assertThat(count(optionB)).isEqualTo(1);
    }

    @Test
    @DisplayName("claim: 삭제된 투표면 익명 행만 지우고 카운터는 그대로")
    void claim_deletedVote_dropsRowOnly() {
        Member member = newMember();
        String anonId = anon();
        service.processAnonymousVote(anonId, IP_A, vote.getId(), optionA.getId());
        vote.softDelete();
        voteRepository.saveAndFlush(vote);
        entityManager.clear();

        AnonymousClaimResult result = service.claim(member.getId(), anonId);

        assertThat(result).isEqualTo(new AnonymousClaimResult(0, 0, 1, 0));
        entityManager.flush();
        assertThat(anonymousVoteOptionRepository.findAllByAnonId(anonId)).isEmpty();
        assertThat(memberVoteOptionRepository.findByMemberIdAndVoteId(member.getId(), vote.getId())).isEmpty();
        Number totalRaw = (Number) entityManager.createNativeQuery("select total_vote_count from vote where id = ?")
                .setParameter(1, vote.getId()).getSingleResult();
        assertThat(totalRaw.intValue()).isEqualTo(1);
        assertThat(count(optionA)).isEqualTo(1);
    }

    @Test
    @DisplayName("claim: 두 번째 호출은 (0,0,0)")
    void claim_twice_idempotent() {
        Member member = newMember();
        String anonId = anon();
        service.processAnonymousVote(anonId, IP_A, vote.getId(), optionA.getId());

        service.claim(member.getId(), anonId);
        AnonymousClaimResult second = service.claim(member.getId(), anonId);

        assertThat(second).isEqualTo(new AnonymousClaimResult(0, 0, 0, 0));
        assertThat(total()).isEqualTo(1);
    }

    @Test
    @DisplayName("claim: 탈퇴(soft delete)한 회원은 404 MEMBER_NOT_FOUND")
    void claim_withdrawnMember_notFound() {
        Member member = newMember();
        String anonId = anon();
        service.processAnonymousVote(anonId, IP_A, vote.getId(), optionA.getId());
        entityManager.flush();
        entityManager.createNativeQuery("update member set deleted_at = ? where id = ?")
                .setParameter(1, LocalDateTime.now()).setParameter(2, member.getId()).executeUpdate();
        entityManager.clear();

        assertThatThrownBy(() -> service.claim(member.getId(), anonId))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.NOT_FOUND));
        assertThat(anonymousVoteOptionRepository.findAllByAnonId(anonId)).hasSize(1);
    }

    @Test
    @DisplayName("claim: 한 번에 이전·병합·폐기가 섞여도 (1,1,1), 카운터와 회원 표가 맞고 재호출해도 투표당 회원 표는 1개")
    void claim_mixed_claimedMergedDropped() {
        Member member = newMember();
        // vote(=claimed 대상)에 익명 표
        String anonId = anon();
        service.processAnonymousVote(anonId, IP_A, vote.getId(), optionA.getId());

        // mergeVote: 회원 표 B 가 이미 있고 익명 표 A
        Vote mergeVote = voteRepository.saveAndFlush(Vote.builder()
                .category(VoteCategory.ETC).title("병합").content("본문").totalVoteCount(0).build());
        VoteOption mergeA = voteOptionRepository.saveAndFlush(VoteOption.builder()
                .vote(mergeVote).content("A").label(VoteLabel.A).voteCount(0).build());
        VoteOption mergeB = voteOptionRepository.saveAndFlush(VoteOption.builder()
                .vote(mergeVote).content("B").label(VoteLabel.B).voteCount(1).build());
        mergeVote.setTotalVoteCount(1);
        voteRepository.saveAndFlush(mergeVote);
        memberVoteOptionRepository.saveAndFlush(MemberVoteOption.builder()
                .member(member).vote(mergeVote).voteOption(mergeB).build());
        service.processAnonymousVote(anonId, IP_A, mergeVote.getId(), mergeA.getId());

        // dropVote: 익명 표 후 투표 삭제
        Vote dropVote = voteRepository.saveAndFlush(Vote.builder()
                .category(VoteCategory.ETC).title("폐기").content("본문").totalVoteCount(0).build());
        VoteOption dropA = voteOptionRepository.saveAndFlush(VoteOption.builder()
                .vote(dropVote).content("A").label(VoteLabel.A).voteCount(0).build());
        voteOptionRepository.saveAndFlush(VoteOption.builder()
                .vote(dropVote).content("B").label(VoteLabel.B).voteCount(0).build());
        service.processAnonymousVote(anonId, IP_A, dropVote.getId(), dropA.getId());
        dropVote.softDelete();
        voteRepository.saveAndFlush(dropVote);
        entityManager.clear();

        AnonymousClaimResult result = service.claim(member.getId(), anonId);

        assertThat(result).isEqualTo(new AnonymousClaimResult(1, 1, 1, 0));
        entityManager.flush();
        entityManager.clear();
        assertThat(anonymousVoteOptionRepository.findAllByAnonId(anonId)).isEmpty();
        assertThat(total()).isEqualTo(1);
        assertThat(count(optionA)).isEqualTo(1);
        assertThat(voteRepository.findById(mergeVote.getId()).orElseThrow().getTotalVoteCount()).isEqualTo(1);
        assertThat(count(mergeA)).isZero();
        assertThat(count(mergeB)).isEqualTo(1);
        assertThat(memberVoteOptionRepository.findByMemberIdAndVoteId(member.getId(), vote.getId()).orElseThrow()
                .getVoteOption().getId()).isEqualTo(optionA.getId());
        assertThat(memberVoteOptionRepository.findByMemberIdAndVoteId(member.getId(), mergeVote.getId()).orElseThrow()
                .getVoteOption().getId()).isEqualTo(mergeB.getId());

        assertThat(service.claim(member.getId(), anonId)).isEqualTo(new AnonymousClaimResult(0, 0, 0, 0));
        entityManager.flush();
        Number rows = (Number) entityManager.createNativeQuery(
                "select count(*) from member_vote_option where member_id = ?")
                .setParameter(1, member.getId()).getSingleResult();
        assertThat(rows.intValue()).isEqualTo(2);
        Number distinctVotes = (Number) entityManager.createNativeQuery(
                "select count(distinct vote_id) from member_vote_option where member_id = ?")
                .setParameter(1, member.getId()).getSingleResult();
        assertThat(distinctVotes.intValue()).isEqualTo(2);
    }
}
