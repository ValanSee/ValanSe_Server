// src/test/java/com/valanse/valanse/controller/VoteControllerTest.java
package com.valanse.valanse.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.valanse.valanse.domain.*;
import com.valanse.valanse.domain.enums.*;
import com.valanse.valanse.repository.CommentGroupRepository;
import com.valanse.valanse.repository.MemberProfileRepository;
import com.valanse.valanse.repository.MemberRepository;
import com.valanse.valanse.repository.MemberVoteOptionRepository;
import com.valanse.valanse.repository.CommentRepository;
import com.valanse.valanse.repository.VoteRepository;
import com.valanse.valanse.repository.VoteOptionRepository;
import com.valanse.valanse.domain.mapping.MemberVoteOption;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
public class VoteControllerTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private VoteRepository voteRepository;
    @Autowired private VoteOptionRepository voteOptionRepository;
    @Autowired private MemberRepository memberRepository;
    @Autowired private MemberProfileRepository memberProfileRepository;
    @Autowired private CommentGroupRepository commentGroupRepository;
    @Autowired private CommentRepository commentRepository;
    @Autowired private MemberVoteOptionRepository memberVoteOptionRepository;
    @Autowired private EntityManager entityManager;
    @Autowired private EntityManagerFactory entityManagerFactory;
    private Long member1Id;
    private Long hotIssueVoteId;

    @BeforeEach
    void setUp() {
        voteRepository.deleteAll();
        commentGroupRepository.deleteAll();
        memberProfileRepository.deleteAll();
        memberRepository.deleteAll();

        Member member1 = Member.builder()
                .socialId("kakao123").email("test1@example.com").name("테스터1")
                .profile_image_url("http://image.com/test1.jpg")
                .kakaoAccessToken("token1").kakaoRefreshToken("refresh1").build();
        memberRepository.save(member1);
        member1Id = member1.getId();

        memberProfileRepository.save(MemberProfile.builder()
                .member(member1).nickname("테스터1닉네임")
                .gender(Gender.MALE).age(Age.TWENTY).mbti("ENFP").build());

        Vote hotIssueVote = Vote.builder()
                .category(VoteCategory.FOOD).title("오늘의 점심 선택은?")
                .totalVoteCount(100).reactivityScore(110)
                .reactivityUpdatedAt(LocalDateTime.now())
                .member(member1).pinType(PinType.NONE).build();
        voteRepository.save(hotIssueVote);
        hotIssueVoteId = hotIssueVote.getId();

        commentGroupRepository.save(CommentGroup.builder()
                .vote(hotIssueVote).totalCommentCount(10).build());

        VoteOption optionA = VoteOption.builder().vote(hotIssueVote)
                .content("A. 맵고 얼큰한 라면").voteCount(60).label(VoteLabel.A).build();
        VoteOption optionB = VoteOption.builder().vote(hotIssueVote)
                .content("B. 부드러운 파스타").voteCount(40).label(VoteLabel.B).build();
        hotIssueVote.getVoteOptions().addAll(Arrays.asList(optionA, optionB));
        voteOptionRepository.saveAll(Arrays.asList(optionA, optionB));

        Member member2 = Member.builder()
                .socialId("kakao456").email("test2@example.com").name("테스터2")
                .profile_image_url("http://image.com/test2.jpg")
                .kakaoAccessToken("token2").kakaoRefreshToken("refresh2").build();
        memberRepository.save(member2);

        memberProfileRepository.save(MemberProfile.builder()
                .member(member2).nickname("테스터2닉네임")
                .gender(Gender.FEMALE).age(Age.THIRTY).mbti("ISTJ").build());

        Vote otherVote = Vote.builder()
                .category(VoteCategory.LOVE).title("연애 밸런스 게임")
                .totalVoteCount(50).reactivityScore(55)
                .reactivityUpdatedAt(LocalDateTime.now())
                .member(member2).pinType(PinType.NONE).build();
        voteRepository.save(otherVote);

        commentGroupRepository.save(CommentGroup.builder()
                .vote(otherVote).totalCommentCount(5).build());

        memberVoteOptionRepository.save(MemberVoteOption.builder()
                .member(member2)
                .vote(hotIssueVote)
                .voteOption(optionA)
                .build());
    }

    @Test
    @DisplayName("비로그인 사용자는 자신이 만든 투표 목록을 조회할 수 없다.")
    void getMyCreatedVotes_Anonymous_ReturnsUnauthorized() throws Exception {
        mockMvc.perform(get("/votes/mine/created"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("비로그인 사용자는 자신이 참여한 투표 목록을 조회할 수 없다.")
    void getMyVotedVotes_Anonymous_ReturnsUnauthorized() throws Exception {
        mockMvc.perform(get("/votes/mine/voted"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("로그인 사용자는 자신이 만든 투표 목록을 조회할 수 있다.")
    void getMyCreatedVotes_Authenticated_ReturnsVotes() throws Exception {
        mockMvc.perform(get("/votes/mine/created")
                        .with(user(member1Id.toString()))
                        .param("category", "ALL"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.votes.length()").value(1))
                .andExpect(jsonPath("$.votes[0].voteId").value(hotIssueVoteId))
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(10))
                .andExpect(jsonPath("$.hasNext").value(false));
    }

    @Test
    @DisplayName("로그인 사용자는 자신이 참여한 투표 목록을 조회할 수 있다.")
    void getMyVotedVotes_Authenticated_ReturnsVotes() throws Exception {
        mockMvc.perform(get("/votes/mine/voted")
                        .with(user(member1Id.toString()))
                        .param("category", "ALL"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.votes.length()").value(0))
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(10))
                .andExpect(jsonPath("$.hasNext").value(false));
    }

    @Test
    @DisplayName("비로그인 사용자도 공개 투표 상세를 조회할 수 있다.")
    void getVoteDetail_Anonymous_ReturnsVote() throws Exception {
        mockMvc.perform(get("/votes/{voteId}", hotIssueVoteId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.voteId").value(hotIssueVoteId));
    }

    @Test
    @DisplayName("반응성이 가장 높은 핫이슈 투표 정보를 성공적으로 조회한다.")
    void getHotIssueVote_Success() throws Exception {
        Vote hotIssueVote = voteRepository.findAll().stream()
                .filter(vote -> "오늘의 점심 선택은?".equals(vote.getTitle()))
                .findFirst()
                .orElseThrow();
        CommentGroup hotCommentGroup = commentGroupRepository.findByVoteId(hotIssueVote.getId())
                .orElseThrow();
        Comment parentComment = commentRepository.save(Comment.builder()
                .member(hotIssueVote.getMember())
                .commentGroup(hotCommentGroup)
                .content("최상위 댓글")
                .build());
        commentRepository.save(Comment.builder()
                .member(hotIssueVote.getMember())
                .commentGroup(hotCommentGroup)
                .parent(parentComment)
                .content("대댓글")
                .build());

        mockMvc.perform(get("/votes/trending")
                        .param("days", "7")
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.scoreType").value("PERIOD"))
                .andExpect(jsonPath("$.fallbackApplied").value(false))
                .andExpect(jsonPath("$.votes[0].voteId").isNumber())
                .andExpect(jsonPath("$.votes[0].title").value("오늘의 점심 선택은?"))
                .andExpect(jsonPath("$.votes[0].category").value(VoteCategory.FOOD.name()))
                .andExpect(jsonPath("$.votes[0].reactivityScore").value(3))
                .andExpect(jsonPath("$.votes[0].voteReactionCount").value(1))
                .andExpect(jsonPath("$.votes[0].commentReactionCount").value(2))
                .andExpect(jsonPath("$.votes[0].totalParticipants").value(100))
                .andExpect(jsonPath("$.votes[0].createdBy").value("테스터1닉네임"))
                .andExpect(jsonPath("$.votes[0].options[0].content").value("A. 맵고 얼큰한 라면"))
                .andExpect(jsonPath("$.votes[0].options[0].vote_count").value(60));
    }

    @Test
    @DisplayName("트렌딩 투표가 없을 때 빈 목록을 반환한다.")
    void getHotIssueVote_NotFound() throws Exception {
        memberVoteOptionRepository.deleteAll();
        commentGroupRepository.deleteAll();
        voteRepository.deleteAll();

        mockMvc.perform(get("/votes/trending")
                        .param("days", "7")
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fallbackApplied").value(true))
                .andExpect(jsonPath("$.votes").isEmpty());
    }

    @Test
    @DisplayName("트렌딩 조회 기간이 허용 범위를 벗어나면 400 Bad Request를 반환한다.")
    void getTrendingVotes_InvalidDays_ReturnsBadRequest() throws Exception {
        mockMvc.perform(get("/votes/trending")
                        .param("days", "31")
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("조회 기간은 1일 이상 30일 이하여야 합니다."))
                .andExpect(jsonPath("$.status").value(400));
    }

    @Test
    @DisplayName("트렌딩 조회 기간을 누락하면 400 Bad Request를 반환한다.")
    void getTrendingVotes_MissingDays_ReturnsBadRequest() throws Exception {
        mockMvc.perform(get("/votes/trending")
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("days 파라미터를 입력해주세요."))
                .andExpect(jsonPath("$.status").value(400));
    }

    @Test
    @DisplayName("고정 투표를 첫 번째에 배치하고 반응성 순위와 중복 없이 반환한다.")
    void getTrendingVotes_PinnedVoteComesFirst() throws Exception {
        Vote pinnedVote = voteRepository.findAll().stream()
                .filter(vote -> "연애 밸런스 게임".equals(vote.getTitle()))
                .findFirst()
                .orElseThrow();
        pinnedVote.pin(PinType.TRENDING);
        voteRepository.save(pinnedVote);

        mockMvc.perform(get("/votes/trending")
                        .param("days", "7")
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.votes.length()").value(2))
                .andExpect(jsonPath("$.votes[0].title").value("연애 밸런스 게임"))
                .andExpect(jsonPath("$.votes[0].displayType").value("PINNED"))
                .andExpect(jsonPath("$.votes[0].reactivityScore").value(0))
                .andExpect(jsonPath("$.votes[1].title").value("오늘의 점심 선택은?"))
                .andExpect(jsonPath("$.votes[1].displayType").value("RANKED"));
    }

    @Test
    @DisplayName("기존 best 엔드포인트는 제거된다.")
    void getBestVote_Removed() throws Exception {
        mockMvc.perform(get("/votes/best")
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().is4xxClientError());
    }

    @Test
    @DisplayName("동일한 반응성을 가진 투표 중 최신 투표를 조회한다.")
    void getHotIssueVote_SameTotalVoteCount_NewerIsHotIssue() throws Exception {
        memberVoteOptionRepository.deleteAll();
        commentGroupRepository.deleteAll();
        voteRepository.deleteAll();

        Member member3 = Member.builder()
                .socialId("kakao789").email("test3@example.com").name("테스터3")
                .profile_image_url("http://image.com/test3.jpg")
                .kakaoAccessToken("token3").kakaoRefreshToken("refresh3").build();
        memberRepository.save(member3);

        memberProfileRepository.save(MemberProfile.builder()
                .member(member3).nickname("테스터3닉네임")
                .gender(Gender.MALE).age(Age.OVER_FORTY).mbti("INTP").build());

        Vote oldVote = Vote.builder()
                .category(VoteCategory.ETC).title("오래된 핫이슈 투표")
                .totalVoteCount(50).reactivityScore(50)
                .reactivityUpdatedAt(LocalDateTime.now().minusDays(3))
                .member(member3).pinType(PinType.NONE).build();
        voteRepository.save(oldVote);
        CommentGroup oldCommentGroup = commentGroupRepository.save(
                CommentGroup.builder().vote(oldVote).totalCommentCount(1).build());

        Vote newVote = Vote.builder()
                .category(VoteCategory.LOVE).title("새로운 핫이슈 투표")
                .totalVoteCount(50).reactivityScore(50)
                .reactivityUpdatedAt(LocalDateTime.now())
                .member(member3).pinType(PinType.NONE).build();
        voteRepository.save(newVote);
        CommentGroup newCommentGroup = commentGroupRepository.save(
                CommentGroup.builder().vote(newVote).totalCommentCount(1).build());

        commentRepository.save(Comment.builder()
                .member(member3)
                .commentGroup(oldCommentGroup)
                .content("오래된 투표의 댓글")
                .build());
        commentRepository.save(Comment.builder()
                .member(member3)
                .commentGroup(newCommentGroup)
                .content("새로운 투표의 댓글")
                .build());

        mockMvc.perform(get("/votes/trending")
                        .param("days", "7")
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.votes[0].title").value("새로운 핫이슈 투표"))
                .andExpect(jsonPath("$.votes[0].totalParticipants").value(50))
                .andExpect(jsonPath("$.votes[0].createdBy").value("테스터3닉네임"));
    }

    @Test
    @DisplayName("투표 목록 조회 시 목록 데이터와 연관 데이터를 고정된 쿼리 수로 조회한다.")
    void getVotes_QueryCountIsStable() throws Exception {
        Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        statistics.setStatisticsEnabled(true);
        entityManager.flush();
        entityManager.clear();
        statistics.clear();

        mockMvc.perform(get("/votes")
                        .param("category", "ALL")
                        .param("sort", "latest")
                        .param("size", "10")
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.votes.length()").value(2))
                .andExpect(jsonPath("$.votes[0].nickname").value("테스터2닉네임"))
                .andExpect(jsonPath("$.votes[1].nickname").value("테스터1닉네임"))
                .andExpect(jsonPath("$.votes[1].options.length()").value(2))
                .andExpect(jsonPath("$.has_next_page").value(false));

        assertThat(statistics.getPrepareStatementCount()).isEqualTo(3);
    }

    @Test
    @DisplayName("투표 목록 조회 시 1페이지에서 받은 커서로 2페이지를 중복 없이 조회한다.")
    void getVotes_ValidCursor_ReturnsNextPageWithoutOverlap() throws Exception {
        // setUp()이 투표 2개를 저장하므로, 2페이지 순회가 가능하도록 투표 1개를 추가한다.
        Vote thirdVote = saveBotVote("cursor-pagination-vote");
        entityManager.flush();
        entityManager.clear();

        MvcResult firstPageResult = mockMvc.perform(get("/votes")
                        .param("category", "ALL")
                        .param("sort", "latest")
                        .param("size", "2")
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.votes.length()").value(2))
                .andExpect(jsonPath("$.has_next_page").value(true))
                .andExpect(jsonPath("$.next_cursor").isNotEmpty())
                .andReturn();

        String nextCursor = objectMapper.readTree(firstPageResult.getResponse().getContentAsString())
                .path("next_cursor").asText();
        assertThat(nextCursor).isNotBlank();

        MvcResult secondPageResult = mockMvc.perform(get("/votes")
                        .param("category", "ALL")
                        .param("sort", "latest")
                        .param("size", "2")
                        .param("cursor", nextCursor)
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.votes.length()").value(1))
                .andExpect(jsonPath("$.has_next_page").value(false))
                .andReturn();

        List<Long> firstPageVoteIds = extractVoteIds(firstPageResult);
        List<Long> secondPageVoteIds = extractVoteIds(secondPageResult);

        // 2페이지는 1페이지와 겹치지 않고, 두 페이지가 저장된 투표 3개를 정확히 한 번씩 덮는다.
        assertThat(secondPageVoteIds).doesNotContainAnyElementsOf(firstPageVoteIds);

        List<Long> allVoteIds = new ArrayList<>(firstPageVoteIds);
        allVoteIds.addAll(secondPageVoteIds);
        assertThat(allVoteIds)
                .hasSize(3)
                .doesNotHaveDuplicates()
                .contains(hotIssueVoteId, thirdVote.getId());
    }

    private List<Long> extractVoteIds(MvcResult result) throws Exception {
        JsonNode voteNodes = objectMapper.readTree(result.getResponse().getContentAsString()).path("votes");
        List<Long> voteIds = new ArrayList<>();
        voteNodes.forEach(voteNode -> voteIds.add(voteNode.path("id").asLong()));
        return voteIds;
    }

    @Test
    @DisplayName("투표 목록 조회 시 size가 1보다 작으면 400 Bad Request를 반환한다.")
    void getVotes_InvalidSize_ReturnsBadRequest() throws Exception {
        mockMvc.perform(get("/votes")
                        .param("size", "0")
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("size는 1 이상 50 이하여야 합니다."))
                .andExpect(jsonPath("$.status").value(400));
    }

    @Test
    @DisplayName("투표 목록 조회 시 size가 50보다 크면 400 Bad Request를 반환한다.")
    void getVotes_SizeOverMaximum_ReturnsBadRequest() throws Exception {
        mockMvc.perform(get("/votes")
                        .param("size", "51")
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("size는 1 이상 50 이하여야 합니다."))
                .andExpect(jsonPath("$.status").value(400));
    }

    @Test
    @DisplayName("투표 목록 조회 시 잘못된 category는 400 Bad Request를 반환한다.")
    void getVotes_InvalidCategory_ReturnsBadRequest() throws Exception {
        mockMvc.perform(get("/votes")
                        .param("category", "INVALID")
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("category는 ALL, FOOD, LOVE, BUY, SPORT, WORRY, ETC 중 하나여야 합니다."))
                .andExpect(jsonPath("$.status").value(400));
    }

    @Test
    @DisplayName("투표 목록 조회 시 잘못된 sort는 400 Bad Request를 반환한다.")
    void getVotes_InvalidSort_ReturnsBadRequest() throws Exception {
        mockMvc.perform(get("/votes")
                        .param("sort", "oldest")
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("sort는 latest 또는 popular 중 하나여야 합니다."))
                .andExpect(jsonPath("$.status").value(400));
    }

    @Test
    @DisplayName("투표 목록 조회 시 latest cursor 형식이 잘못되면 400 Bad Request를 반환한다.")
    void getVotes_InvalidLatestCursor_ReturnsBadRequest() throws Exception {
        mockMvc.perform(get("/votes")
                        .param("sort", "latest")
                        .param("cursor", "2026-05-18T13:00:00")
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("cursor 형식이 올바르지 않습니다."))
                .andExpect(jsonPath("$.status").value(400));
    }

    @Test
    @DisplayName("투표 목록 조회 시 popular cursor 형식이 잘못되면 400 Bad Request를 반환한다.")
    void getVotes_InvalidPopularCursor_ReturnsBadRequest() throws Exception {
        mockMvc.perform(get("/votes")
                        .param("sort", "popular")
                        .param("cursor", "100_2026-05-18T13:00:00")
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("cursor 형식이 올바르지 않습니다."))
                .andExpect(jsonPath("$.status").value(400));
    }

    @Test
    @DisplayName("isBot 파라미터가 없으면 봇 게시글과 일반 회원 게시글을 모두 조회한다.")
    void getVotes_WithoutIsBotParam_ReturnsAllVotes() throws Exception {
        saveBotVote("bot-vote-no-filter");

        mockMvc.perform(get("/votes")
                        .param("category", "ALL")
                        .param("sort", "latest")
                        .param("size", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.votes.length()").value(3));
    }

    @Test
    @DisplayName("isBot=true면 봇이 작성한 투표만 조회한다.")
    void getVotes_IsBotTrue_ReturnsOnlyBotVotes() throws Exception {
        Vote botVote = saveBotVote("bot-vote-true");

        mockMvc.perform(get("/votes")
                        .param("category", "ALL")
                        .param("sort", "latest")
                        .param("size", "10")
                        .param("isBot", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.votes.length()").value(1))
                .andExpect(jsonPath("$.votes[0].id").value(botVote.getId()))
                .andExpect(jsonPath("$.votes[0].isBot").value(true));
    }

    @Test
    @DisplayName("isBot=false면 일반 회원이 작성한 투표만 조회한다.")
    void getVotes_IsBotFalse_ReturnsOnlyHumanVotes() throws Exception {
        saveBotVote("bot-vote-false");

        mockMvc.perform(get("/votes")
                        .param("category", "ALL")
                        .param("sort", "latest")
                        .param("size", "10")
                        .param("isBot", "false"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.votes.length()").value(2))
                .andExpect(jsonPath("$.votes[*].isBot", org.hamcrest.Matchers.everyItem(org.hamcrest.Matchers.is(false))));
    }

    @Test
    @DisplayName("isBot=false면 작성자 정보가 null로 정리된(탈퇴/퍼지된) 투표도 포함한다.")
    void getVotes_IsBotFalse_IncludesWithdrawnMemberVotes() throws Exception {
        // SoftDeletePurgeService.purgeMembers()가 14일 보존기간 후 member_id를 null로
        // 정리한다 - 이 상태를 voteRepository.save(... .member(null) ...)로 재현한다.
        Vote withdrawnVote = voteRepository.save(Vote.builder()
                .category(VoteCategory.FOOD).title("withdrawn-vote")
                .totalVoteCount(0).reactivityScore(0).reactivityUpdatedAt(LocalDateTime.now())
                .member(null).pinType(PinType.NONE).build());
        commentGroupRepository.save(CommentGroup.builder().vote(withdrawnVote).totalCommentCount(0).build());
        VoteOption optionA = VoteOption.builder().vote(withdrawnVote).content("A").voteCount(0).label(VoteLabel.A).build();
        VoteOption optionB = VoteOption.builder().vote(withdrawnVote).content("B").voteCount(0).label(VoteLabel.B).build();
        withdrawnVote.getVoteOptions().addAll(Arrays.asList(optionA, optionB));
        voteOptionRepository.saveAll(Arrays.asList(optionA, optionB));

        mockMvc.perform(get("/votes")
                        .param("category", "ALL")
                        .param("sort", "latest")
                        .param("size", "10")
                        .param("isBot", "false"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.votes.length()").value(3))
                .andExpect(jsonPath("$.votes[*].isBot", org.hamcrest.Matchers.everyItem(org.hamcrest.Matchers.is(false))));
    }

    private Vote saveBotVote(String socialId) {
        Member bot = memberRepository.save(Member.builder()
                .socialId(socialId).email(socialId + "@example.com").name(socialId)
                .nickname(socialId).isBot(true).build());
        memberProfileRepository.save(MemberProfile.builder()
                .member(bot).nickname(socialId)
                .gender(Gender.FEMALE).age(Age.THIRTY).mbti("ISTJ").build());

        Vote botVote = voteRepository.save(Vote.builder()
                .category(VoteCategory.FOOD).title(socialId + "-title")
                .totalVoteCount(0).reactivityScore(0).reactivityUpdatedAt(LocalDateTime.now())
                .member(bot).pinType(PinType.NONE).build());
        commentGroupRepository.save(CommentGroup.builder().vote(botVote).totalCommentCount(0).build());
        VoteOption optionA = VoteOption.builder().vote(botVote).content("A").voteCount(0).label(VoteLabel.A).build();
        VoteOption optionB = VoteOption.builder().vote(botVote).content("B").voteCount(0).label(VoteLabel.B).build();
        botVote.getVoteOptions().addAll(Arrays.asList(optionA, optionB));
        voteOptionRepository.saveAll(Arrays.asList(optionA, optionB));
        return botVote;
    }

    @Test
    @WithMockUser(username = "0", roles = "ADMIN")
    @DisplayName("관리자 토큰 subject가 0이어도 투표 핀 설정에 성공한다.")
    void updatePinStatus_AdminSubjectZero_Success() throws Exception {
        Vote vote = voteRepository.findAll().get(0);

        mockMvc.perform(patch("/votes/{voteId}/pin", vote.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "pinType": "TRENDING"
                                }
                                """))
                .andExpect(status().isOk());

        Vote pinnedVote = voteRepository.findById(vote.getId()).orElseThrow();
        assertThat(pinnedVote.getPinType()).isEqualTo(PinType.TRENDING);
    }

    @Test
    @DisplayName("멀티파트 글 생성에 금칙어가 있으면 400이고 글이 저장되지 않는다.")
    void createVoteMultipart_forbiddenWord_400() throws Exception {
        long before = voteRepository.count();
        String json = "{\"title\":\"씨발 뭐먹지\",\"options\":[\"짜장\",\"짬뽕\"],\"category\":\"FOOD\"}";

        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart("/votes")
                        .param("request", json)
                        .with(user(member1Id.toString())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("올릴 수 없는 표현이 있어요"));

        assertThat(voteRepository.count()).isEqualTo(before);
    }

    @Test
    @DisplayName("JSON 글 생성에 금칙어가 있으면 400이고 글이 저장되지 않는다.")
    void createVoteJson_forbiddenWord_400() throws Exception {
        long before = voteRepository.count();
        String json = "{\"title\":\"씨발 뭐먹지\",\"options\":[\"짜장\",\"짬뽕\"],\"category\":\"FOOD\"}";

        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/votes")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json)
                        .with(user(member1Id.toString())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("올릴 수 없는 표현이 있어요"));

        assertThat(voteRepository.count()).isEqualTo(before);
    }
}
