package com.valanse.valanse.service.AnonymousVoteService;

import com.valanse.valanse.domain.Member;
import com.valanse.valanse.domain.MemberProfile;
import com.valanse.valanse.domain.Vote;
import com.valanse.valanse.domain.VoteOption;
import com.valanse.valanse.domain.enums.Age;
import com.valanse.valanse.domain.enums.Gender;
import com.valanse.valanse.domain.enums.PinType;
import com.valanse.valanse.domain.enums.VoteCategory;
import com.valanse.valanse.domain.enums.VoteLabel;
import com.valanse.valanse.repository.CommentGroupRepository;
import com.valanse.valanse.repository.CommentRepository;
import com.valanse.valanse.repository.MemberProfileRepository;
import com.valanse.valanse.repository.MemberRepository;
import com.valanse.valanse.repository.MemberVoteOptionRepository;
import com.valanse.valanse.repository.PointHistoryRepository;
import com.valanse.valanse.repository.VoteOptionRepository;
import com.valanse.valanse.repository.VoteRepository;
import jakarta.persistence.EntityManager;
import com.valanse.valanse.service.PurgeService.SoftDeletePurgeService;
import com.valanse.valanse.service.StorageService.StorageService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.notNullValue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * claim 시 비회원 글이 회원 글로 이전되는 규칙(포인트 소급 없음, 먼저 연결된 회원 우선)을 검증합니다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class AnonymousVoteClaimVotesIntegrationTest {

    private static final String UUID_A = "11111111-1111-4111-8111-111111111111";

    @Autowired private AnonymousVoteService service;
    @Autowired private MockMvc mockMvc;
    @Autowired private EntityManager entityManager;
    @Autowired private MemberRepository memberRepository;
    @Autowired private MemberProfileRepository memberProfileRepository;
    @Autowired private MemberVoteOptionRepository memberVoteOptionRepository;
    @Autowired private VoteRepository voteRepository;
    @Autowired private VoteOptionRepository voteOptionRepository;
    @Autowired private CommentGroupRepository commentGroupRepository;
    @Autowired private CommentRepository commentRepository;
    @Autowired private PointHistoryRepository pointHistoryRepository;
    @Autowired private SoftDeletePurgeService purgeService;
    @Autowired private JdbcTemplate jdbcTemplate;
    @MockitoBean private StorageService storageService;

    private Member memberA;
    private Member memberB;

    @BeforeEach
    void setUp() {
        commentRepository.deleteAll();
        memberVoteOptionRepository.deleteAll();
        commentGroupRepository.deleteAll();
        voteOptionRepository.deleteAll();
        voteRepository.deleteAll();
        pointHistoryRepository.deleteAll();
        memberProfileRepository.deleteAll();
        memberRepository.deleteAll();
        memberA = saveMember("memberA");
        memberB = saveMember("memberB");
    }

    @Test
    @DisplayName("claim - 비회원 글(삭제 글 제외)이 회원 글로 이전되고 anonymous_id 는 유지된다")
    void claimMovesAnonymousVotesToMember() {
        Vote v1 = saveVote(UUID_A);
        Vote v2 = saveVote(UUID_A);
        Vote deleted = saveVote(UUID_A);
        deleted.softDelete();
        voteRepository.saveAndFlush(deleted);
        entityManager.clear();

        assertThat(service.claim(memberA.getId(), UUID_A).votesClaimed()).isEqualTo(2);

        entityManager.clear();
        for (Vote v : new Vote[]{v1, v2}) {
            Vote reloaded = voteRepository.findById(v.getId()).orElseThrow();
            assertThat(reloaded.getMember().getId()).isEqualTo(memberA.getId());
            assertThat(reloaded.getAnonymousId()).isEqualTo(UUID_A);
        }
        assertThat(memberIdOf(deleted.getId())).isNull();
    }

    @Test
    @DisplayName("claim - 포인트·포인트 이력이 늘지 않는다")
    void claimGivesNoPoints() {
        saveVote(UUID_A);
        entityManager.flush();
        long historyBefore = pointHistoryRepository.count();
        long pointBefore = memberProfileRepository.findByMemberId(memberA.getId()).orElseThrow().getPoint();

        service.claim(memberA.getId(), UUID_A);

        entityManager.flush();
        entityManager.clear();
        assertThat(pointHistoryRepository.count()).isEqualTo(historyBefore);
        assertThat(memberProfileRepository.findByMemberId(memberA.getId()).orElseThrow().getPoint())
                .isEqualTo(pointBefore);
    }

    @Test
    @DisplayName("claim - 두 번째 호출은 votesClaimed 0")
    void claimTwiceIsIdempotent() {
        saveVote(UUID_A);
        entityManager.clear();
        assertThat(service.claim(memberA.getId(), UUID_A).votesClaimed()).isEqualTo(1);
        assertThat(service.claim(memberA.getId(), UUID_A).votesClaimed()).isEqualTo(0);
    }

    @Test
    @DisplayName("claim 후 같은 anonymous_id 로 올린 새 글도 같은 회원에게 이전된다")
    void laterAnonymousVoteGoesToSameMember() {
        saveVote(UUID_A);
        entityManager.clear();
        service.claim(memberA.getId(), UUID_A);
        Vote later = saveVote(UUID_A);
        entityManager.clear();

        assertThat(service.claim(memberA.getId(), UUID_A).votesClaimed()).isEqualTo(1);

        entityManager.clear();
        assertThat(voteRepository.findById(later.getId()).orElseThrow().getMember().getId())
                .isEqualTo(memberA.getId());
    }

    @Test
    @DisplayName("claim - 이미 다른 회원이 연결한 anonymous_id 는 아무것도 옮기지 않는다")
    void claimByOtherMemberMovesNothing() {
        saveVote(UUID_A);
        entityManager.clear();
        service.claim(memberA.getId(), UUID_A);
        Vote later = saveVote(UUID_A);
        entityManager.clear();

        assertThat(service.claim(memberB.getId(), UUID_A).votesClaimed()).isEqualTo(0);

        assertThat(memberIdOf(later.getId())).isNull();
    }

    @Test
    @DisplayName("claim 한 회원이 퍼지돼도 글은 다시 비회원 글이 되지 않는다")
    void purgedClaimerDoesNotReAnonymizeVote() throws Exception {
        Vote vote = saveVote(UUID_A);
        entityManager.clear();
        service.claim(memberA.getId(), UUID_A);
        entityManager.flush();
        jdbcTemplate.update("update member set deleted_at = ? where id = ?",
                java.sql.Timestamp.valueOf(java.time.LocalDateTime.now().minusDays(15)), memberA.getId());
        entityManager.clear();

        purgeService.purgeExpired(java.time.LocalDateTime.now());
        entityManager.clear();

        mockMvc.perform(get("/votes/{id}", vote.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.anonymous").value(false))
                .andExpect(jsonPath("$.creatorNickname").value("탈퇴한 사용자"));
        mockMvc.perform(delete("/votes/{id}/anonymous", vote.getId()).header("X-Anon-Id", UUID_A))
                .andExpect(status().isForbidden());
        assertThat(service.claim(memberB.getId(), UUID_A).votesClaimed()).isEqualTo(0);
        assertThat(memberIdOf(vote.getId())).isNull();
    }

    @Test
    @DisplayName("claim 한 회원이 글을 모두 삭제해도 다른 회원은 같은 anonymous_id 를 claim 할 수 없다")
    void deletedClaimedVotesStillBindAnonymousId() {
        Vote v1 = saveVote(UUID_A);
        entityManager.clear();
        service.claim(memberA.getId(), UUID_A);
        entityManager.flush();
        entityManager.clear();
        Vote reloaded = voteRepository.findById(v1.getId()).orElseThrow();
        reloaded.softDelete();
        voteRepository.saveAndFlush(reloaded);
        Vote later = saveVote(UUID_A);
        entityManager.clear();

        assertThat(service.claim(memberB.getId(), UUID_A).votesClaimed()).isEqualTo(0);

        assertThat(memberIdOf(later.getId())).isNull();
    }

    @Test
    @DisplayName("POST /votes/anonymous/claim - 응답에 votesClaimed 포함")
    void claimEndpointReturnsVotesClaimed() throws Exception {
        saveVote(UUID_A);
        entityManager.clear();

        mockMvc.perform(post("/votes/anonymous/claim")
                        .with(user(memberA.getId().toString()))
                        .header("X-Anon-Id", UUID_A))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.votesClaimed").value(1))
                .andExpect(jsonPath("$.claimed").value(notNullValue()));
    }

    @Test
    @DisplayName("claim 후 상세 - anonymous false, 닉네임은 회원 닉네임")
    void claimedVoteIsNoLongerAnonymous() throws Exception {
        Vote vote = saveVote(UUID_A);
        entityManager.clear();
        service.claim(memberA.getId(), UUID_A);
        entityManager.clear();

        mockMvc.perform(get("/votes/{id}", vote.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.anonymous").value(false))
                .andExpect(jsonPath("$.creatorNickname").value("memberA"));
    }

    private Object memberIdOf(Long voteId) {
        entityManager.flush();
        return entityManager.createNativeQuery("select member_id from vote where id = :id")
                .setParameter("id", voteId).getSingleResult();
    }

    private Member saveMember(String name) {
        Member member = memberRepository.save(Member.builder()
                .socialId(name).email(name + "@example.com").name(name).nickname(name).isBot(false).build());
        memberProfileRepository.save(MemberProfile.builder()
                .member(member).nickname(name).gender(Gender.MALE).age(Age.TWENTY).mbti("ENFP").build());
        return member;
    }

    private Vote saveVote(String anonymousId) {
        Vote vote = voteRepository.save(Vote.builder()
                .anonymousId(anonymousId).title("비회원 글").content("content")
                .category(VoteCategory.FOOD).totalVoteCount(0).pinType(PinType.NONE).build());
        vote.getVoteOptions().add(voteOptionRepository.save(VoteOption.builder()
                .vote(vote).content("A").label(VoteLabel.A).voteCount(0).build()));
        vote.getVoteOptions().add(voteOptionRepository.save(VoteOption.builder()
                .vote(vote).content("B").label(VoteLabel.B).voteCount(0).build()));
        return vote;
    }
}
