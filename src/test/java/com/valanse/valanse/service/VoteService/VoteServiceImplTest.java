package com.valanse.valanse.service.VoteService;

import com.valanse.valanse.common.api.ApiException;
import com.valanse.valanse.domain.CommentGroup;
import com.valanse.valanse.domain.Member;
import com.valanse.valanse.domain.MemberProfile;
import com.valanse.valanse.domain.Vote;
import com.valanse.valanse.domain.VoteOption;
import com.valanse.valanse.domain.enums.PinType;
import com.valanse.valanse.domain.enums.Role;
import com.valanse.valanse.domain.enums.VoteCategory;
import com.valanse.valanse.domain.enums.VoteLabel;
import com.valanse.valanse.domain.mapping.MemberVoteOption;
import com.valanse.valanse.dto.Vote.PagedVoteResponse;
import com.valanse.valanse.dto.Vote.VoteCancleResponseDto;
import com.valanse.valanse.dto.Vote.VoteCreateRequest;
import com.valanse.valanse.dto.Vote.VoteDetailResponse;
import com.valanse.valanse.dto.Vote.VoteListResponse;
import com.valanse.valanse.dto.Vote.VoteResponseDto;
import com.valanse.valanse.dto.Vote.TrendingDisplayType;
import com.valanse.valanse.dto.Vote.TrendingScoreType;
import com.valanse.valanse.dto.Vote.TrendingVoteScore;
import com.valanse.valanse.dto.Vote.TrendingVotesResponse;
import com.valanse.valanse.repository.*;
import com.valanse.valanse.service.DailyVoteService.DailyVoteLifecycleService;
import com.valanse.valanse.service.DailyVoteService.DailyVoteParticipationService;
import com.valanse.valanse.service.PointService.PointService;
import com.valanse.valanse.service.StorageService.StorageService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.domain.SliceImpl;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.multipart.MultipartFile;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class VoteServiceImplTest {

    @InjectMocks
    private VoteServiceImpl voteService;

    @Mock private VoteRepository voteRepository;
    @Mock private MemberRepository memberRepository;
    @Mock private MemberVoteOptionRepository memberVoteOptionRepository;
    @Mock private AnonymousVoteOptionRepository anonymousVoteOptionRepository;
    @Mock private CommentGroupRepository commentGroupRepository;
    @Mock private VoteOptionRepository voteOptionRepository;
    @Mock private MemberProfileRepository memberProfileRepository;
    @Mock private MemberProfileTitleRepository memberProfileTitleRepository;
    @Mock private MemberBlockRepository memberBlockRepository;
    @Mock private PointService pointService;
    @Mock private StorageService storageService;
    @Mock private Clock clock;
    @Mock private DailyVoteParticipationService dailyVoteParticipationService;
    @Mock private DailyVoteLifecycleService dailyVoteLifecycleService;
    @Spy private com.valanse.valanse.common.moderation.ForbiddenWordFilter forbiddenWordFilter = new com.valanse.valanse.common.moderation.ForbiddenWordFilter();

    @Test
    @DisplayName("트렌딩 기간이 허용 범위를 벗어나면 예외가 발생한다")
    void getTrendingVotes_InvalidDays() {
        assertThatThrownBy(() -> voteService.getTrendingVotes(0))
                .isInstanceOf(ApiException.class)
                .hasMessage("조회 기간은 1일 이상 30일 이하여야 합니다.");

        verifyNoInteractions(voteRepository);
    }

    @Test
    @DisplayName("기간 내 반응이 없으면 전체 누적 반응성으로 조회한다")
    void getTrendingVotes_FallsBackToAllTime() {
        stubClock();
        Vote first = Vote.builder().id(1L).title("첫 번째").voteOptions(List.of()).build();
        Vote second = Vote.builder().id(2L).title("두 번째").voteOptions(List.of()).build();
        List<TrendingVoteScore> allTimeScores = List.of(
                new TrendingVoteScore(1L, 5L, 3L, 8L, null),
                new TrendingVoteScore(2L, 2L, 1L, 3L, null)
        );

        when(voteRepository.findTopTrendingVotes(any(), any(), eq(5), isNull())).thenReturn(List.of());
        when(voteRepository.findTopAllTimeTrendingVotes(5, null)).thenReturn(allTimeScores);
        when(voteRepository.findByPinType(PinType.TRENDING)).thenReturn(Optional.empty());
        when(voteRepository.findTrendingVoteDetailsByIds(List.of(1L, 2L)))
                .thenReturn(List.of(second, first));

        TrendingVotesResponse response = voteService.getTrendingVotes(7);

        assertThat(response.isFallbackApplied()).isTrue();
        assertThat(response.getScoreType()).isEqualTo(TrendingScoreType.ALL_TIME);
        assertThat(response.getVotes()).extracting("voteId").containsExactly(1L, 2L);
        assertThat(response.getVotes()).extracting("reactivityScore").containsExactly(8L, 3L);
    }

    @Test
    @DisplayName("DB 조회 경계는 UTC로 바꾸고, 응답의 조회 기간은 한국 시간 그대로 내려준다 (#344)")
    void getTrendingVotes_QueriesUtcButRespondsInKoreaTime() {
        stubClock();
        when(voteRepository.findTopTrendingVotes(any(), any(), eq(5), isNull())).thenReturn(List.of());
        when(voteRepository.findTopAllTimeTrendingVotes(5, null)).thenReturn(List.of());
        when(voteRepository.findByPinType(PinType.TRENDING)).thenReturn(Optional.empty());

        TrendingVotesResponse response = voteService.getTrendingVotes(7);

        ArgumentCaptor<LocalDateTime> fromCaptor = ArgumentCaptor.forClass(LocalDateTime.class);
        ArgumentCaptor<LocalDateTime> toCaptor = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(voteRepository).findTopTrendingVotes(fromCaptor.capture(), toCaptor.capture(), eq(5), isNull());

        // clock.instant()는 UTC 2026-07-20T00:00:00Z. DB의 created_at도 UTC이므로
        // 조회 경계는 이 값과 같아야 한다(한국 시간으로 9시간 밀려 있으면 안 된다).
        assertThat(toCaptor.getValue()).isEqualTo(LocalDateTime.of(2026, 7, 20, 0, 0, 0));
        assertThat(fromCaptor.getValue()).isEqualTo(LocalDateTime.of(2026, 7, 13, 0, 0, 0));

        // 응답에는 사용자가 보던 한국 시간(+09:00)이 그대로 나와야 한다.
        assertThat(response.getTo()).isEqualTo(OffsetDateTime.parse("2026-07-20T09:00:00+09:00"));
        assertThat(response.getFrom()).isEqualTo(OffsetDateTime.parse("2026-07-13T09:00:00+09:00"));
    }

    @Test
    @DisplayName("고정 투표는 중복 없이 첫 번째에 배치하고 나머지를 반응성 순으로 채운다")
    void getTrendingVotes_PinnedVoteComesFirstWithoutDuplication() {
        stubClock();
        List<TrendingVoteScore> scores = List.of(
                new TrendingVoteScore(1L, 10L, 0L, 10L, null),
                new TrendingVoteScore(2L, 9L, 0L, 9L, null),
                new TrendingVoteScore(3L, 8L, 0L, 8L, null),
                new TrendingVoteScore(4L, 7L, 0L, 7L, null),
                new TrendingVoteScore(5L, 6L, 0L, 6L, null)
        );
        List<Vote> votes = scores.stream()
                .map(score -> Vote.builder()
                        .id(score.voteId())
                        .title("투표 " + score.voteId())
                        .voteOptions(List.of())
                        .build())
                .toList();

        when(voteRepository.findTopTrendingVotes(any(), any(), eq(5), isNull())).thenReturn(scores);
        when(voteRepository.findByPinType(PinType.TRENDING))
                .thenReturn(Optional.of(votes.get(2)));
        when(voteRepository.findTrendingVoteDetailsByIds(List.of(3L, 1L, 2L, 4L, 5L)))
                .thenReturn(votes);

        TrendingVotesResponse response = voteService.getTrendingVotes(7);

        assertThat(response.isFallbackApplied()).isFalse();
        assertThat(response.getVotes()).extracting("voteId")
                .containsExactly(3L, 1L, 2L, 4L, 5L);
        assertThat(response.getVotes().get(0).getDisplayType())
                .isEqualTo(TrendingDisplayType.PINNED);
        assertThat(response.getVotes().subList(1, 5))
                .extracting("displayType")
                .containsOnly(TrendingDisplayType.RANKED);
    }

    private void stubClock() {
        when(clock.instant()).thenReturn(Instant.parse("2026-07-20T00:00:00Z"));
        when(clock.getZone()).thenReturn(ZoneId.of("Asia/Seoul"));
    }

    @org.junit.jupiter.api.AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    // ──────────────────────────────────────────────
    // createVote
    // ──────────────────────────────────────────────

    @Test
    @DisplayName("투표 제목이 비어있으면 예외가 발생한다")
    void 제목길이실패_빈제목() {
        when(memberRepository.findByIdAndDeletedAtIsNull(any())).thenReturn(Optional.of(new Member()));

        VoteCreateRequest request = VoteCreateRequest.builder().title("").build();

        ApiException ex = assertThrows(ApiException.class, () -> voteService.createVote(1L, request));
        assertThat(ex.getMessage()).isEqualTo("투표 제목은 1자 이상 25자 이하여야 합니다 (공백 제외).");
        assertThat(ex.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    @DisplayName("공백만으로 된 제목은 비어있는 것으로 처리된다")
    void 제목길이실패_공백만있는제목() {
        when(memberRepository.findByIdAndDeletedAtIsNull(any())).thenReturn(Optional.of(new Member()));

        VoteCreateRequest request = VoteCreateRequest.builder().title("   ").build();

        ApiException ex = assertThrows(ApiException.class, () -> voteService.createVote(1L, request));
        assertThat(ex.getMessage()).isEqualTo("투표 제목은 1자 이상 25자 이하여야 합니다 (공백 제외).");
    }

    @Test
    @DisplayName("투표 제목이 25자를 초과하면 예외가 발생한다")
    void 제목길이실패_26자() {
        when(memberRepository.findByIdAndDeletedAtIsNull(any())).thenReturn(Optional.of(new Member()));

        VoteCreateRequest request = VoteCreateRequest.builder()
                .title("123456789012345678901234567890") // 30자
                .build();

        ApiException ex = assertThrows(ApiException.class, () -> voteService.createVote(1L, request));
        assertThat(ex.getMessage()).isEqualTo("투표 제목은 1자 이상 25자 이하여야 합니다 (공백 제외).");
    }

    @Test
    @DisplayName("투표 옵션이 null이면 예외가 발생한다")
    void 투표옵션실패_null() {
        when(memberRepository.findByIdAndDeletedAtIsNull(any())).thenReturn(Optional.of(new Member()));

        VoteCreateRequest request = VoteCreateRequest.builder()
                .title("테스트 투표").options(null).build();

        ApiException ex = assertThrows(ApiException.class, () -> voteService.createVote(1L, request));
        assertThat(ex.getMessage()).isEqualTo("투표 옵션은 1개 이상 4개 이하여야 합니다.");
    }

    @Test
    @DisplayName("투표 옵션이 5개 이상이면 예외가 발생한다")
    void 투표옵션실패_5개() {
        when(memberRepository.findByIdAndDeletedAtIsNull(any())).thenReturn(Optional.of(new Member()));

        VoteCreateRequest request = VoteCreateRequest.builder()
                .title("테스트 투표")
                .options(List.of(
                        VoteCreateRequest.OptionRequest.builder().key("A").content("1").build(),
                        VoteCreateRequest.OptionRequest.builder().key("B").content("2").build(),
                        VoteCreateRequest.OptionRequest.builder().key("C").content("3").build(),
                        VoteCreateRequest.OptionRequest.builder().key("D").content("4").build(),
                        VoteCreateRequest.OptionRequest.builder().key("E").content("5").build()
                ))
                .build();

        ApiException ex = assertThrows(ApiException.class, () -> voteService.createVote(1L, request));
        assertThat(ex.getMessage()).isEqualTo("투표 옵션은 1개 이상 4개 이하여야 합니다.");
    }

    @Test
    @DisplayName("투표 생성 시 voteRepository, commentGroupRepository, pointService가 각 1회 호출된다")
    void 투표생성_성공() {
        Member member = new Member();

        VoteCreateRequest request = VoteCreateRequest.builder()
                .title("테스트용 투표")
                .options(List.of(
                        VoteCreateRequest.OptionRequest.builder().key("A").content("1번").build(),
                        VoteCreateRequest.OptionRequest.builder().key("B").content("2번").build(),
                        VoteCreateRequest.OptionRequest.builder().key("C").content("3번").build(),
                        VoteCreateRequest.OptionRequest.builder().key("D").content("4번").build()
                ))
                .category(VoteCategory.ALL)
                .build();

        Vote savedVote = Vote.builder()
                .id(100L).title(request.getTitle())
                .category(request.getCategory()).member(member).build();

        when(memberRepository.findByIdAndDeletedAtIsNull(any())).thenReturn(Optional.of(member));
        when(voteRepository.save(any())).thenReturn(savedVote);

        Long voteId = voteService.createVote(1L, request);

        assertThat(voteId).isEqualTo(100L);

        ArgumentCaptor<Vote> voteCaptor = ArgumentCaptor.forClass(Vote.class);
        verify(voteRepository).save(voteCaptor.capture());
        assertThat(voteCaptor.getValue().getVoteOptions()).hasSize(4);

        verify(commentGroupRepository).save(any(CommentGroup.class));
        verify(pointService, times(1)).givePoint(any(), any());
    }

    @Test
    @DisplayName("시드 전용 2-인자 createVote 는 금칙어 필터를 적용하지 않는다")
    void seedCreatePathSkipsForbiddenWordFilter() {
        Member member = new Member();
        VoteCreateRequest request = VoteCreateRequest.builder()
                .title("섹스")
                .options(List.of(VoteCreateRequest.OptionRequest.builder().key("A").content("씨발").build()))
                .category(VoteCategory.ALL)
                .build();
        Vote savedVote = Vote.builder().id(101L).title("섹스").member(member).build();
        when(memberRepository.findByIdAndDeletedAtIsNull(any())).thenReturn(Optional.of(member));
        when(voteRepository.save(any())).thenReturn(savedVote);

        assertThat(voteService.createVote(1L, request)).isEqualTo(101L);
    }

    @Test
    @DisplayName("투표 생성 시 imageKey와 같은 이름의 파일을 옵션 이미지로 저장한다")
    void 투표생성_옵션이미지_성공() {
        Member member = new Member();

        VoteCreateRequest request = VoteCreateRequest.builder()
                .title("테스트용 투표")
                .options(List.of(
                        VoteCreateRequest.OptionRequest.builder()
                                .key("A").content("1번").imageKey("option-a-image").build(),
                        VoteCreateRequest.OptionRequest.builder()
                                .key("B").content("2번").imageKey(null).build(),
                        VoteCreateRequest.OptionRequest.builder()
                                .key("C").content("3번").imageKey("option-c-image").build()
                ))
                .category(VoteCategory.ALL)
                .build();

        MultipartFile aImage = new MockMultipartFile("option-a-image", "a.png", "image/png", "a".getBytes());
        MultipartFile cImage = new MockMultipartFile("option-c-image", "c.png", "image/png", "c".getBytes());

        Vote savedVote = Vote.builder()
                .id(100L).title(request.getTitle())
                .category(request.getCategory()).member(member).build();

        when(memberRepository.findByIdAndDeletedAtIsNull(any())).thenReturn(Optional.of(member));
        when(storageService.uploadImage(aImage, "vote-options")).thenReturn("https://cdn.example.com/a.png");
        when(storageService.uploadImage(cImage, "vote-options")).thenReturn("https://cdn.example.com/c.png");
        when(voteRepository.save(any())).thenReturn(savedVote);

        Long voteId = voteService.createVote(1L, request, Map.of(
                "option-a-image", aImage,
                "option-c-image", cImage
        ));

        assertThat(voteId).isEqualTo(100L);

        ArgumentCaptor<Vote> voteCaptor = ArgumentCaptor.forClass(Vote.class);
        verify(voteRepository).save(voteCaptor.capture());
        assertThat(voteCaptor.getValue().getVoteOptions())
                .extracting(VoteOption::getImageUrl)
                .containsExactly("https://cdn.example.com/a.png", null, "https://cdn.example.com/c.png");
    }

    @Test
    @DisplayName("imageKey에 해당하는 파일이 없으면 예외가 발생한다")
    void 투표생성_옵션이미지_파일없음() {
        when(memberRepository.findByIdAndDeletedAtIsNull(any())).thenReturn(Optional.of(new Member()));

        VoteCreateRequest request = VoteCreateRequest.builder()
                .title("테스트용 투표")
                .options(List.of(
                        VoteCreateRequest.OptionRequest.builder()
                                .key("A").content("1번").imageKey("option-a-image").build()
                ))
                .category(VoteCategory.ALL)
                .build();

        ApiException ex = assertThrows(ApiException.class,
                () -> voteService.createVote(1L, request, Map.of()));

        assertThat(ex.getMessage()).isEqualTo("투표 옵션 이미지 파일을 찾을 수 없습니다.");
        assertThat(ex.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
        verify(storageService, never()).uploadImage(any(), any());
    }

    @Test
    @DisplayName("imageKey가 중복되면 예외가 발생한다")
    void 투표생성_옵션이미지키_중복() {
        when(memberRepository.findByIdAndDeletedAtIsNull(any())).thenReturn(Optional.of(new Member()));

        VoteCreateRequest request = VoteCreateRequest.builder()
                .title("테스트용 투표")
                .options(List.of(
                        VoteCreateRequest.OptionRequest.builder()
                                .key("A").content("1번").imageKey("same-image").build(),
                        VoteCreateRequest.OptionRequest.builder()
                                .key("B").content("2번").imageKey("same-image").build()
                ))
                .category(VoteCategory.ALL)
                .build();

        ApiException ex = assertThrows(ApiException.class,
                () -> voteService.createVote(1L, request, Map.of()));

        assertThat(ex.getMessage()).isEqualTo("투표 옵션 이미지 키는 중복될 수 없습니다.");
        assertThat(ex.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
        verify(storageService, never()).uploadImage(any(), any());
    }

    // ──────────────────────────────────────────────
    // processVote
    // ──────────────────────────────────────────────

    @Test
    @DisplayName("처음 투표 시 카운트가 증가하고 isVoted=true를 반환한다")
    void 처음투표하기() {
        Member member = Member.builder().id(1L).build();
        Member postOwner = Member.builder().id(99L).build();
        Vote vote = Vote.builder().id(10L).totalVoteCount(7).member(postOwner).build();
        VoteOption voteOption = VoteOption.builder().id(100L).voteCount(3).vote(vote).build();

        when(memberRepository.findByIdAndDeletedAtIsNull(any())).thenReturn(Optional.of(member));
        when(voteRepository.findById(any())).thenReturn(Optional.of(vote));
        when(voteOptionRepository.findById(any())).thenReturn(Optional.of(voteOption));
        when(memberVoteOptionRepository.findByMemberIdAndVoteId(any(), any())).thenReturn(Optional.empty());

        VoteCancleResponseDto result = voteService.processVote(1L, 10L, 100L);

        assertThat(result.getTotalVoteCount()).isEqualTo(8);
        assertThat(result.getVoteOptionCount()).isEqualTo(4);
        assertThat(result.isVoted()).isTrue();
    }

    @Test
    @DisplayName("처음 투표 시 본인 게시물이 아니면 작성자에게 포인트가 지급된다")
    void 처음투표_포인트지급() {
        Member voter = Member.builder().id(1L).build();
        Member postOwner = Member.builder().id(99L).build();
        Vote vote = Vote.builder().id(10L).totalVoteCount(0).member(postOwner).build();
        VoteOption option = VoteOption.builder().id(100L).voteCount(0).vote(vote).build();

        when(memberRepository.findByIdAndDeletedAtIsNull(any())).thenReturn(Optional.of(voter));
        when(voteRepository.findById(any())).thenReturn(Optional.of(vote));
        when(voteOptionRepository.findById(any())).thenReturn(Optional.of(option));
        when(memberVoteOptionRepository.findByMemberIdAndVoteId(any(), any())).thenReturn(Optional.empty());

        voteService.processVote(1L, 10L, 100L);

        verify(pointService, times(1)).givePoint(eq(99L), any());
    }

    @Test
    @DisplayName("본인 게시물에 투표해도 포인트가 지급되지 않는다")
    void 처음투표_본인게시물_포인트미지급() {
        Member member = Member.builder().id(1L).build();
        Vote vote = Vote.builder().id(10L).totalVoteCount(0).member(member).build(); // 본인 게시물
        VoteOption option = VoteOption.builder().id(100L).voteCount(0).vote(vote).build();

        when(memberRepository.findByIdAndDeletedAtIsNull(any())).thenReturn(Optional.of(member));
        when(voteRepository.findById(any())).thenReturn(Optional.of(vote));
        when(voteOptionRepository.findById(any())).thenReturn(Optional.of(option));
        when(memberVoteOptionRepository.findByMemberIdAndVoteId(any(), any())).thenReturn(Optional.empty());

        voteService.processVote(1L, 10L, 100L);

        verify(pointService, never()).givePoint(any(), any());
    }

    @Test
    @DisplayName("동일 선택지를 다시 클릭하면 투표가 취소되고 카운트가 감소한다")
    void 투표취소() {
        Member member = Member.builder().id(1L).build();
        Vote vote = Vote.builder().id(10L).totalVoteCount(7).build();
        VoteOption voteOption = VoteOption.builder().id(100L).voteCount(3).vote(vote).build();
        MemberVoteOption mvo = MemberVoteOption.builder().voteOption(voteOption).build();

        when(memberRepository.findByIdAndDeletedAtIsNull(any())).thenReturn(Optional.of(member));
        when(voteRepository.findById(any())).thenReturn(Optional.of(vote));
        when(voteOptionRepository.findById(any())).thenReturn(Optional.of(voteOption));
        when(memberVoteOptionRepository.findByMemberIdAndVoteId(any(), any())).thenReturn(Optional.of(mvo));

        VoteCancleResponseDto result = voteService.processVote(1L, 10L, 100L);

        assertThat(result.getTotalVoteCount()).isEqualTo(6);
        assertThat(result.getVoteOptionCount()).isEqualTo(2);
        assertThat(result.isVoted()).isFalse();
        verify(memberVoteOptionRepository, times(1)).delete(any(MemberVoteOption.class));
    }

    @Test
    @DisplayName("다른 선택지로 재선택하면 기존 카운트가 감소하고 새 카운트가 증가한다")
    void 투표재선택() {
        Member member = Member.builder().id(1L).build();
        Vote vote = Vote.builder().id(10L).totalVoteCount(7).build();
        VoteOption oldOption = VoteOption.builder().id(100L).voteCount(3).vote(vote).build();
        VoteOption newOption = VoteOption.builder().id(101L).voteCount(10).vote(vote).build();
        MemberVoteOption mvo = MemberVoteOption.builder().voteOption(oldOption).build();

        when(memberRepository.findByIdAndDeletedAtIsNull(any())).thenReturn(Optional.of(member));
        when(voteRepository.findById(any())).thenReturn(Optional.of(vote));
        when(voteOptionRepository.findById(any())).thenReturn(Optional.of(newOption));
        when(memberVoteOptionRepository.findByMemberIdAndVoteId(any(), any())).thenReturn(Optional.of(mvo));

        VoteCancleResponseDto result = voteService.processVote(1L, 10L, 101L);

        assertThat(result.getTotalVoteCount()).isEqualTo(7); // 총 투표 수 변동 없음
        assertThat(result.getVoteOptionCount()).isEqualTo(11); // 새 옵션 +1
        assertThat(result.isVoted()).isTrue();
        assertThat(oldOption.getVoteCount()).isEqualTo(2); // 기존 옵션 -1
        assertThat(mvo.getVoteOption()).isSameAs(newOption);
        verify(memberVoteOptionRepository, never()).delete(any(MemberVoteOption.class));
        verify(memberVoteOptionRepository, never()).save(any(MemberVoteOption.class));
    }

    @Test
    @DisplayName("다른 투표의 선택지로 투표하면 예외가 발생하고 카운트를 변경하지 않는다")
    void 다른투표_선택지로_투표실패() {
        Member member = Member.builder().id(1L).build();
        Vote vote = Vote.builder().id(10L).totalVoteCount(7).build();
        Vote otherVote = Vote.builder().id(20L).totalVoteCount(0).build();
        VoteOption otherVoteOption = VoteOption.builder().id(200L).voteCount(3).vote(otherVote).build();

        when(memberRepository.findByIdAndDeletedAtIsNull(any())).thenReturn(Optional.of(member));
        when(voteRepository.findById(10L)).thenReturn(Optional.of(vote));
        when(voteOptionRepository.findById(200L)).thenReturn(Optional.of(otherVoteOption));

        ApiException ex = assertThrows(ApiException.class,
                () -> voteService.processVote(1L, 10L, 200L));

        assertThat(ex.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(vote.getTotalVoteCount()).isEqualTo(7);
        assertThat(otherVoteOption.getVoteCount()).isEqualTo(3);
        verify(memberVoteOptionRepository, never()).save(any());
        verify(memberVoteOptionRepository, never()).delete(any());
        verify(pointService, never()).givePoint(any(), any());
    }

    // ──────────────────────────────────────────────
    // getVoteDetailById
    // ──────────────────────────────────────────────

    @Test
    @DisplayName("존재하지 않는 투표 ID 조회 시 404 예외가 발생한다")
    void 투표상세조회_없는ID() {
        when(voteRepository.findById(any())).thenReturn(Optional.empty());

        ApiException ex = assertThrows(ApiException.class, () -> voteService.getVoteDetailById(999L, null));
        assertThat(ex.getMessage()).isEqualTo("투표를 찾을 수 없습니다.");
        assertThat(ex.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    @DisplayName("비로그인 사용자는 hasVoted=false로 투표 상세를 조회할 수 있다")
    void 투표상세조회_비로그인() {
        // SecurityContext를 익명 사용자로 설정
        Authentication auth = mock(Authentication.class);
        when(auth.getName()).thenReturn("anonymousUser");
        SecurityContext ctx = mock(SecurityContext.class);
        when(ctx.getAuthentication()).thenReturn(auth);
        SecurityContextHolder.setContext(ctx);

        VoteOption option = VoteOption.builder()
                .id(1L).content("A선택지").voteCount(5).label(VoteLabel.A).build();
        Vote vote = Vote.builder()
                .id(10L).title("테스트 투표").totalVoteCount(10).build();
        vote.addVoteOption(option);

        when(voteRepository.findById(10L)).thenReturn(Optional.of(vote));

        VoteDetailResponse result = voteService.getVoteDetailById(10L, null);

        assertThat(result.getHasVoted()).isFalse();
        assertThat(result.getVotedOptionLabel()).isNull();
        assertThat(result.getOptions()).hasSize(1);
    }

    @Test
    @DisplayName("로그인 사용자가 투표한 경우 hasVoted=true와 선택지 라벨을 반환한다")
    void 투표상세조회_이미투표한경우() {
        Authentication auth = mock(Authentication.class);
        when(auth.getName()).thenReturn("1");
        SecurityContext ctx = mock(SecurityContext.class);
        when(ctx.getAuthentication()).thenReturn(auth);
        SecurityContextHolder.setContext(ctx);

        VoteOption option = VoteOption.builder()
                .id(100L).content("A선택지").voteCount(5).label(VoteLabel.A).build();
        Vote vote = Vote.builder()
                .id(10L).title("테스트 투표").totalVoteCount(10).build();
        vote.addVoteOption(option);

        MemberVoteOption mvo = MemberVoteOption.builder().voteOption(option).build();

        when(voteRepository.findById(10L)).thenReturn(Optional.of(vote));
        when(memberVoteOptionRepository.findByMemberIdAndVoteId(1L, 10L)).thenReturn(Optional.of(mvo));

        VoteDetailResponse result = voteService.getVoteDetailById(10L, null);

        assertThat(result.getHasVoted()).isTrue();
        assertThat(result.getVotedOptionLabel()).isEqualTo("A");
    }

    @Test
    @DisplayName("저장 순서가 뒤섞여 있어도 투표 상세 선택지는 A, B, C, D 순으로 반환된다")
    void 투표상세조회_선택지_라벨순정렬() {
        Authentication auth = mock(Authentication.class);
        when(auth.getName()).thenReturn("anonymousUser");
        SecurityContext ctx = mock(SecurityContext.class);
        when(ctx.getAuthentication()).thenReturn(auth);
        SecurityContextHolder.setContext(ctx);

        Vote vote = Vote.builder()
                .id(10L).title("테스트 투표").totalVoteCount(10).build();
        // 저장 순서를 C, A, D, B로 뒤섞어 구성
        vote.addVoteOption(VoteOption.builder().id(3L).content("C선택지").label(VoteLabel.C).build());
        vote.addVoteOption(VoteOption.builder().id(1L).content("A선택지").label(VoteLabel.A).build());
        vote.addVoteOption(VoteOption.builder().id(4L).content("D선택지").label(VoteLabel.D).build());
        vote.addVoteOption(VoteOption.builder().id(2L).content("B선택지").label(VoteLabel.B).build());

        when(voteRepository.findById(10L)).thenReturn(Optional.of(vote));

        VoteDetailResponse result = voteService.getVoteDetailById(10L, null);

        assertThat(result.getOptions())
                .extracting(VoteDetailResponse.VoteOptionDto::getLabel)
                .containsExactly("A", "B", "C", "D");
        assertThat(result.getOptions())
                .extracting(VoteDetailResponse.VoteOptionDto::getContent)
                .containsExactly("A선택지", "B선택지", "C선택지", "D선택지");
    }

    // ──────────────────────────────────────────────
    // getVotesByCategoryAndSort
    // ──────────────────────────────────────────────

    @Test
    @DisplayName("저장 순서가 뒤섞여 있어도 투표 목록 선택지는 label과 함께 A, B, C, D 순으로 반환된다")
    void 투표목록조회_선택지_라벨순정렬() {
        Vote vote = Vote.builder()
                .id(10L).title("테스트 투표").category(VoteCategory.ALL).totalVoteCount(0).build();
        // 저장 순서를 C, A, D, B로 뒤섞어 구성
        vote.addVoteOption(VoteOption.builder().id(3L).content("C선택지").label(VoteLabel.C).build());
        vote.addVoteOption(VoteOption.builder().id(1L).content("A선택지").label(VoteLabel.A).build());
        vote.addVoteOption(VoteOption.builder().id(4L).content("D선택지").label(VoteLabel.D).build());
        vote.addVoteOption(VoteOption.builder().id(2L).content("B선택지").label(VoteLabel.B).build());

        when(voteRepository.findVotesByCursor("ALL", "latest", null, 10, null, null))
                .thenReturn(new ArrayList<>(List.of(vote)));

        VoteListResponse result = voteService.getVotesByCategoryAndSort(
                null, "ALL", "latest", null, 10, null);

        assertThat(result.getVotes()).hasSize(1);
        assertThat(result.getVotes().get(0).getOptions())
                .extracting(VoteListResponse.VoteOptionListDto::getLabel)
                .containsExactly("A", "B", "C", "D");
        assertThat(result.getVotes().get(0).getOptions())
                .extracting(VoteListResponse.VoteOptionListDto::getContent)
                .containsExactly("A선택지", "B선택지", "C선택지", "D선택지");
    }

    // ──────────────────────────────────────────────
    // deleteVote
    // ──────────────────────────────────────────────

    @Test
    @DisplayName("본인이 만든 투표를 삭제하면 softDelete가 적용된다")
    void 본인_투표삭제_성공() {
        Member member = Member.builder().id(1L).role(Role.USER).build();
        Vote vote = Vote.builder().id(10L).member(member).build();

        when(voteRepository.findById(any())).thenReturn(Optional.of(vote));
        when(memberRepository.findByIdAndDeletedAtIsNull(any())).thenReturn(Optional.of(member));

        voteService.deleteVote(1L, 10L);

        ArgumentCaptor<Vote> captor = ArgumentCaptor.forClass(Vote.class);
        verify(voteRepository).save(captor.capture());
        assertThat(captor.getValue().getDeletedAt()).isNotNull();
    }

    @Test
    @DisplayName("투표를 삭제하면 오늘의 게임 처리를 호출한다")
    void 투표를_삭제하면_오늘의_게임_처리를_호출한다() {
        Member member = Member.builder().id(1L).role(Role.USER).build();
        Vote vote = Vote.builder().id(10L).member(member).build();

        when(voteRepository.findById(any())).thenReturn(Optional.of(vote));
        when(memberRepository.findByIdAndDeletedAtIsNull(any())).thenReturn(Optional.of(member));

        voteService.deleteVote(1L, 10L);

        verify(dailyVoteLifecycleService).onVoteDeleted(10L);
    }

    @Test
    @DisplayName("관리자는 다른 사용자의 투표를 삭제할 수 있다")
    void 관리자_타인투표_삭제성공() {
        Member admin = Member.builder().id(1L).role(Role.ADMIN).build();
        Member writer = Member.builder().id(2L).role(Role.USER).build();
        Vote vote = Vote.builder().id(10L).member(writer).build();

        when(voteRepository.findById(any())).thenReturn(Optional.of(vote));
        when(memberRepository.findByIdAndDeletedAtIsNull(any())).thenReturn(Optional.of(admin));

        voteService.deleteVote(1L, 10L);

        ArgumentCaptor<Vote> captor = ArgumentCaptor.forClass(Vote.class);
        verify(voteRepository).save(captor.capture());
        assertThat(captor.getValue().getDeletedAt()).isNotNull();
    }

    @Test
    @DisplayName("관리자 토큰 subject가 0이어도 다른 사용자의 투표를 삭제할 수 있다")
    void 관리자토큰Subject0_타인투표_삭제성공() {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(
                        "0",
                        "",
                        List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))
                )
        );
        Member writer = Member.builder().id(2L).role(Role.USER).build();
        Vote vote = Vote.builder().id(10L).member(writer).build();

        when(voteRepository.findById(any())).thenReturn(Optional.of(vote));

        voteService.deleteVote(0L, 10L);

        ArgumentCaptor<Vote> captor = ArgumentCaptor.forClass(Vote.class);
        verify(voteRepository).save(captor.capture());
        assertThat(captor.getValue().getDeletedAt()).isNotNull();
        verify(memberRepository, never()).findByIdAndDeletedAtIsNull(any());
    }

    @Test
    @DisplayName("관리자가 삭제해도 오늘의 게임 처리를 호출한다")
    void 관리자가_삭제해도_오늘의_게임_처리를_호출한다() {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("0", "", List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
        Member writer = Member.builder().id(2L).role(Role.USER).build();
        Vote vote = Vote.builder().id(10L).member(writer).build();

        when(voteRepository.findById(any())).thenReturn(Optional.of(vote));

        voteService.deleteVote(0L, 10L);

        verify(dailyVoteLifecycleService).onVoteDeleted(10L);
    }

    @Test
    @DisplayName("일반 사용자가 다른 사람의 투표를 삭제하려 하면 403 예외가 발생한다")
    void 일반사용자_타인투표_삭제실패() {
        Member user = Member.builder().id(1L).role(Role.USER).build();
        Member writer = Member.builder().id(2L).role(Role.USER).build();
        Vote vote = Vote.builder().id(10L).member(writer).build();

        when(voteRepository.findById(any())).thenReturn(Optional.of(vote));
        when(memberRepository.findByIdAndDeletedAtIsNull(any())).thenReturn(Optional.of(user));

        ApiException ex = assertThrows(ApiException.class, () -> voteService.deleteVote(1L, 10L));
        assertThat(ex.getMessage()).isEqualTo("삭제 권한이 없습니다.");
        assertThat(ex.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    // ──────────────────────────────────────────────
    // updatePinStatus
    // ──────────────────────────────────────────────

    @Test
    @DisplayName("일반 사용자가 핀 설정을 시도하면 403 예외가 발생한다")
    void 핀설정_권한없음() {
        Member user = Member.builder().id(1L).role(Role.USER).build();

        ApiException ex = assertThrows(ApiException.class,
                () -> voteService.updatePinStatus(user, 10L, PinType.TRENDING));
        assertThat(ex.getMessage()).isEqualTo("권한이 없습니다.");
        assertThat(ex.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    @DisplayName("관리자가 TRENDING 핀 설정 시 기존 TRENDING 게시물의 핀이 해제된다")
    void 트렌딩핀설정_기존핀해제() {
        Member admin = Member.builder().id(1L).role(Role.ADMIN).build();

        Vote existingTrending = Vote.builder().id(99L).build();
        existingTrending.pin(PinType.TRENDING);
        Vote newVote = Vote.builder().id(10L).build();

        when(voteRepository.findById(10L)).thenReturn(Optional.of(newVote));
        when(voteRepository.findByPinType(PinType.TRENDING)).thenReturn(Optional.of(existingTrending));

        voteService.updatePinStatus(admin, 10L, PinType.TRENDING);

        assertThat(existingTrending.getPinType()).isEqualTo(PinType.NONE);
        assertThat(newVote.getPinType()).isEqualTo(PinType.TRENDING);
        // 기존 핀 해제를 먼저 flush해 DB에 반영한 뒤 대상 투표를 고정해야
        // UNIQUE 제약이 최종 중재자 역할을 할 수 있다 (#352).
        verify(voteRepository, times(2)).saveAndFlush(any(Vote.class));
    }

    @Test
    @DisplayName("동시 고정 요청이 UNIQUE 제약을 위반하면 409로 변환된다 (#352)")
    void 트렌딩핀설정_동시충돌시_409() {
        Member admin = Member.builder().id(1L).role(Role.ADMIN).build();
        Vote newVote = Vote.builder().id(10L).build();

        when(voteRepository.findById(10L)).thenReturn(Optional.of(newVote));
        when(voteRepository.findByPinType(PinType.TRENDING)).thenReturn(Optional.empty());
        when(voteRepository.saveAndFlush(newVote)).thenThrow(new DataIntegrityViolationException("duplicate"));

        ApiException ex = assertThrows(ApiException.class,
                () -> voteService.updatePinStatus(admin, 10L, PinType.TRENDING));
        assertThat(ex.getMessage()).isEqualTo("다른 요청이 먼저 고정을 처리했습니다. 다시 시도해주세요.");
        assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    @DisplayName("관리자가 NONE으로 설정하면 핀이 해제된다")
    void 핀해제() {
        Member admin = Member.builder().id(1L).role(Role.ADMIN).build();
        Vote vote = Vote.builder().id(10L).build();
        vote.pin(PinType.TRENDING);

        when(voteRepository.findById(10L)).thenReturn(Optional.of(vote));

        voteService.updatePinStatus(admin, 10L, PinType.NONE);

        assertThat(vote.getPinType()).isEqualTo(PinType.NONE);
        verify(voteRepository, times(1)).save(vote);
    }

    // ---- SPEC-MEMBER-387 M4 (REQ-007) ----------------------------------

    @Test
    @DisplayName("AC-387-009: mine/voted 목록은 활동 중인 작성자의 프로필 닉네임을 creatorNickname으로 포함한다")
    void getMyVotedVotes_IncludesCreatorNickname_ForActiveAuthor() {
        Member me = Member.builder().id(1L).build();
        Member author = Member.builder().id(2L).build();
        Vote vote = Vote.builder().id(10L).member(author).category(VoteCategory.FOOD)
                .totalVoteCount(1).voteOptions(List.of()).build();
        Pageable pageable = PageRequest.of(0, 10);
        Slice<Vote> slice = new SliceImpl<>(List.of(vote), pageable, false);

        when(memberRepository.findByIdAndDeletedAtIsNull(1L)).thenReturn(Optional.of(me));
        when(voteRepository.findSliceByMemberVotedOrderByCreatedAtDesc(me, pageable)).thenReturn(slice);
        when(memberProfileTitleRepository.findAllEquippedWithTitleByMemberIds(List.of(2L)))
                .thenReturn(List.of());
        MemberProfile authorProfile = MemberProfile.builder().member(author).nickname("활동작성자닉").build();
        when(memberProfileRepository.findAllByMemberIdIn(List.of(2L))).thenReturn(List.of(authorProfile));

        PagedVoteResponse response = voteService.getMyVotedVotes(1L, "latest", VoteCategory.ALL, pageable);

        assertThat(response.getVotes()).hasSize(1);
        assertThat(response.getVotes().get(0).getCreatorNickname()).isEqualTo("활동작성자닉");
    }

    @Test
    @DisplayName("AC-387-010: mine/voted 목록은 탈퇴·퍼지된 작성자의 creatorNickname을 VoteDetailResponse와 동일하게 익명화한다")
    void getMyVotedVotes_AnonymizesCreatorNickname_ForWithdrawnOrPurgedAuthor() {
        Member me = Member.builder().id(1L).build();
        Member withdrawnAuthor = Member.builder().id(3L).build();
        withdrawnAuthor.softDelete();
        Vote withdrawnAuthorVote = Vote.builder().id(11L).member(withdrawnAuthor).category(VoteCategory.FOOD)
                .totalVoteCount(1).voteOptions(List.of()).build();
        Vote purgedAuthorVote = Vote.builder().id(12L).member(null).category(VoteCategory.FOOD)
                .totalVoteCount(1).voteOptions(List.of()).build();
        Pageable pageable = PageRequest.of(0, 10);
        Slice<Vote> slice = new SliceImpl<>(List.of(withdrawnAuthorVote, purgedAuthorVote), pageable, false);

        when(memberRepository.findByIdAndDeletedAtIsNull(1L)).thenReturn(Optional.of(me));
        when(voteRepository.findSliceByMemberVotedOrderByCreatedAtDesc(me, pageable)).thenReturn(slice);
        // withdrawnAuthor/purgedAuthor 모두 Member.visibleAuthorOrNull()이 null을 반환하므로
        // creatorMemberIds가 비어 있어 getEquippedTitleNamesByMemberIds/getNicknamesByMemberIds가
        // 둘 다 리포지토리 호출 없이 빈 Map으로 단락(short-circuit)된다 - 스터빙 불필요.

        PagedVoteResponse response = voteService.getMyVotedVotes(1L, "latest", VoteCategory.ALL, pageable);

        assertThat(response.getVotes()).extracting(VoteResponseDto::getCreatorNickname)
                .containsExactly(Member.WITHDRAWN_NICKNAME, Member.WITHDRAWN_NICKNAME);
    }

    @Test
    @DisplayName("AC-387-013: mine/voted 목록은 프로필을 아직 만들지 않은 활동 중인 작성자를 탈퇴 사용자로 오표시하지 않고 소셜 로그인 이름으로 대체한다")
    void getMyVotedVotes_FallsBackToMemberName_ForActiveAuthorWithoutProfile() {
        Member me = Member.builder().id(1L).build();
        // 가입은 했지만 MemberProfile 온보딩을 아직 완료하지 않은 활동 중(soft-delete 아님) 회원.
        Member authorWithoutProfile = Member.builder().id(2L).name("카카오이름").build();
        Vote vote = Vote.builder().id(10L).member(authorWithoutProfile).category(VoteCategory.FOOD)
                .totalVoteCount(1).voteOptions(List.of()).build();
        Pageable pageable = PageRequest.of(0, 10);
        Slice<Vote> slice = new SliceImpl<>(List.of(vote), pageable, false);

        when(memberRepository.findByIdAndDeletedAtIsNull(1L)).thenReturn(Optional.of(me));
        when(voteRepository.findSliceByMemberVotedOrderByCreatedAtDesc(me, pageable)).thenReturn(slice);
        when(memberProfileTitleRepository.findAllEquippedWithTitleByMemberIds(List.of(2L)))
                .thenReturn(List.of());
        // MemberProfile 행이 없으므로 getNicknamesByMemberIds는 해당 작성자 항목이 없는 빈 결과를 반환한다.
        when(memberProfileRepository.findAllByMemberIdIn(List.of(2L))).thenReturn(List.of());

        PagedVoteResponse response = voteService.getMyVotedVotes(1L, "latest", VoteCategory.ALL, pageable);

        assertThat(response.getVotes()).hasSize(1);
        assertThat(response.getVotes().get(0).getCreatorNickname())
                .isEqualTo("카카오이름")
                .isNotEqualTo(Member.WITHDRAWN_NICKNAME);
    }

    @Test
    @DisplayName("AC-387-011: mine/created 목록은 creatorNickname을 채우지 않는다(절대 null, mine/voted만 채움)")
    void getMyCreatedVotes_DoesNotPopulateCreatorNickname() {
        Member me = Member.builder().id(1L).build();
        Vote myVote = Vote.builder().id(20L).member(me).category(VoteCategory.FOOD)
                .totalVoteCount(0).voteOptions(List.of()).build();
        Pageable pageable = PageRequest.of(0, 10);
        Slice<Vote> slice = new SliceImpl<>(List.of(myVote), pageable, false);

        when(memberRepository.findByIdAndDeletedAtIsNull(1L)).thenReturn(Optional.of(me));
        when(voteRepository.findSliceByMemberAndHiddenAtIsNullOrderByCreatedAtDesc(me, pageable)).thenReturn(slice);
        when(memberProfileTitleRepository.findAllEquippedWithTitleByMemberIds(List.of(1L)))
                .thenReturn(List.of());

        PagedVoteResponse response = voteService.getMyCreatedVotes(1L, "latest", VoteCategory.ALL, pageable);

        assertThat(response.getVotes()).hasSize(1);
        assertThat(response.getVotes().get(0).getCreatorNickname()).isNull();
        verifyNoInteractions(memberProfileRepository);
    }
}
