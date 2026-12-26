package com.valanse.valanse.service.VoteService;

import com.valanse.valanse.common.api.PaginationValidator;
import com.valanse.valanse.common.api.ApiException;
import com.valanse.valanse.common.config.AnonymousCreateProperties;
import com.valanse.valanse.common.auth.SecurityUtils;
import com.valanse.valanse.common.message.MemberErrorMessage;
import com.valanse.valanse.common.message.VoteErrorMessage;
import com.valanse.valanse.common.moderation.ForbiddenWordFilter;
import com.valanse.valanse.domain.*;
import com.valanse.valanse.domain.enums.PinType;
import com.valanse.valanse.domain.enums.PointType;
import com.valanse.valanse.domain.enums.Role;
import com.valanse.valanse.domain.enums.VoteCategory;
import com.valanse.valanse.domain.enums.VoteLabel;
import com.valanse.valanse.domain.mapping.AnonymousVoteOption;
import com.valanse.valanse.domain.mapping.MemberVoteOption;
import com.valanse.valanse.common.util.AnonymousRequestUtils;
import com.valanse.valanse.dto.DailyVote.DailyVoteReward;
import com.valanse.valanse.dto.DailyVote.DailyVoteStatus;
import com.valanse.valanse.dto.DailyVote.DailyVoteStreak;
import com.valanse.valanse.dto.DailyVote.ParticipationResult;
import com.valanse.valanse.dto.Vote.*;
import com.valanse.valanse.repository.*;
import com.valanse.valanse.service.DailyVoteService.DailyVoteLifecycleService;
import com.valanse.valanse.service.DailyVoteService.DailyVoteParticipationService;
import com.valanse.valanse.service.PointService.PointService;
import com.valanse.valanse.service.StorageService.StorageService;
import com.valanse.valanse.service.StreakService.DailyVoteStreakService;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDateTime; // 기존 코드에 있었으므로 유지
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List; // 기존 코드에 있었으므로 유지
import java.util.Map;
import java.util.Optional; // Optional 임포트 추가 (processVote 메서드에서 사용)
import java.util.Set;
import java.util.stream.Collectors; // 기존 코드에 있었으므로 유지

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true) // 클래스 레벨에서 기본적으로 읽기 전용 트랜잭션으로 설정
/**
 * 투표 생성, 참여/취소, 목록 조회, 핫이슈/트렌딩 선정, 삭제/고정 정책을 처리하는 서비스 코드입니다.
 */
public class VoteServiceImpl implements VoteService {

    private final VoteRepository voteRepository;
    private final MemberProfileRepository memberProfileRepository;
    private final MemberRepository memberRepository;
    private final VoteOptionRepository voteOptionRepository;
    private final MemberVoteOptionRepository memberVoteOptionRepository;
    private final AnonymousVoteOptionRepository anonymousVoteOptionRepository;
    private final CommentGroupRepository commentGroupRepository;
    private final MemberProfileTitleRepository memberProfileTitleRepository;
    private final MemberBlockRepository memberBlockRepository;
    private final MemberAnonymousBlockRepository memberAnonymousBlockRepository;
    private final PointService pointService;
    private final StorageService storageService;
    private final Clock clock;
    private final DailyVoteParticipationService dailyVoteParticipationService;
    private final DailyVoteLifecycleService dailyVoteLifecycleService;
    private final DailyVoteStreakService dailyVoteStreakService;
    private final ForbiddenWordFilter forbiddenWordFilter;
    private final AnonymousCreateProperties anonymousCreateProperties;

    private static final int TRENDING_LIMIT = 5;
    private static final int MIN_TRENDING_DAYS = 1;
    private static final int MAX_TRENDING_DAYS = 30;

   //작은 민지가 구현한 것
   /**
    * 사용자가 직접 생성한 투표 목록을 정렬과 카테고리 조건으로 조회하는 메서드입니다.
    */
   @Override
   public PagedVoteResponse getMyCreatedVotes(Long memberId, String sort, VoteCategory category, Pageable pageable) {
       Member member = memberRepository.findByIdAndDeletedAtIsNull(memberId)
               .orElseThrow(() -> new ApiException(MemberErrorMessage.MEMBER_NOT_FOUND.message(), HttpStatus.NOT_FOUND));

       Slice<Vote> votes;

       boolean isAllCategory = category == VoteCategory.ALL;

       if (isAllCategory) {
           votes = sort.equals("latest") ?
                   voteRepository.findSliceByMemberAndHiddenAtIsNullOrderByCreatedAtDesc(member, pageable) :
                   voteRepository.findSliceByMemberAndHiddenAtIsNullOrderByCreatedAtAsc(member, pageable);
       } else {
           if (category == null)
               throw new ApiException(VoteErrorMessage.CATEGORY_REQUIRED.message(), HttpStatus.BAD_REQUEST);

           votes = sort.equals("latest") ?
                   voteRepository.findSliceByMemberAndCategoryAndHiddenAtIsNullOrderByCreatedAtDesc(member, category, pageable) :
                   voteRepository.findSliceByMemberAndCategoryAndHiddenAtIsNullOrderByCreatedAtAsc(member, category, pageable);
       }

       return toPagedVoteResponse(votes, pageable, false);
   }

    /**
     * 사용자가 참여한 투표 목록을 정렬과 카테고리 조건으로 조회하는 메서드입니다.
     */
    @Override
    public PagedVoteResponse getMyVotedVotes(Long memberId, String sort, VoteCategory category, Pageable pageable) {
        Member member = memberRepository.findByIdAndDeletedAtIsNull(memberId)
                .orElseThrow(() -> new ApiException(MemberErrorMessage.MEMBER_NOT_FOUND.message(), HttpStatus.NOT_FOUND));

        Slice<Vote> votes;

        boolean isAllCategory = category == VoteCategory.ALL;

        if (isAllCategory) {
            votes = sort.equals("latest") ?
                    voteRepository.findSliceByMemberVotedOrderByCreatedAtDesc(member, pageable) :
                    voteRepository.findSliceByMemberVotedOrderByCreatedAtAsc(member, pageable);
        } else {
            if (category == null)
                throw new ApiException(VoteErrorMessage.CATEGORY_REQUIRED.message(), HttpStatus.BAD_REQUEST);

            votes = sort.equals("latest") ?
                    voteRepository.findSliceByMemberVotedAndCategoryOrderByCreatedAtDesc(member, category, pageable) :
                    voteRepository.findSliceByMemberVotedAndCategoryOrderByCreatedAtAsc(member, category, pageable);
        }

        return toPagedVoteResponse(votes, pageable, true);
    }

    /**
     * Slice<Vote>를 PagedVoteResponse로 변환하는 메서드입니다.
     * includeCreatorNickname이 true인 경우(mine/voted)에만 VoteResponseDto.creatorNickname을 채우고,
     * false인 경우(mine/created)에는 항상 null로 남겨 기존 응답 필드를 그대로 유지한다 (REQ-007, AC-387-011).
     */
    private PagedVoteResponse toPagedVoteResponse(Slice<Vote> votes, Pageable pageable, boolean includeCreatorNickname) {
        List<Long> creatorMemberIds = votes.getContent().stream()
                .map(vote -> Member.visibleAuthorOrNull(vote.getMember()))
                .filter(member -> member != null && member.getId() != null)
                .map(Member::getId)
                .distinct()
                .toList();
        Map<Long, String> titleNamesByMemberId = getEquippedTitleNamesByMemberIds(creatorMemberIds);
        Map<Long, String> nicknamesByMemberId = includeCreatorNickname
                ? getNicknamesByMemberIds(creatorMemberIds)
                : Map.of();

        return PagedVoteResponse.builder()
                .votes(votes.getContent().stream()
                        .map(vote -> {
                            Member author = Member.visibleAuthorOrNull(vote.getMember());
                            String creatorNickname = null;
                            if (includeCreatorNickname) {
                                // 탈퇴(soft delete)한 작성자도 퍼지된 작성자(null)와 똑같이
                                // VoteDetailResponse와 동일하게 "탈퇴한 사용자"로 익명화한다.
                                // 다만 author != null(활동 중)인데 MemberProfile을 아직 만들지 않은
                                // 회원은 닉네임이 없을 뿐 탈퇴한 것이 아니므로, 일반 투표 목록 변환과
                                // 동일한 폴백 체인(프로필 닉네임 -> 소셜 로그인 이름)을 적용한다.
                                creatorNickname = Member.WITHDRAWN_NICKNAME;
                                if (author != null) {
                                    String nickname = nicknamesByMemberId.get(author.getId());
                                    if (nickname != null) {
                                        creatorNickname = nickname;
                                    } else if (author.getName() != null) {
                                        creatorNickname = author.getName();
                                    }
                                }
                            }
                            return new VoteResponseDto(
                                    vote,
                                    author == null ? null : titleNamesByMemberId.get(author.getId()),
                                    creatorNickname
                            );
                        })
                        .collect(Collectors.toList()))
                .page(pageable.getPageNumber())
                .size(pageable.getPageSize())
                .hasNext(votes.hasNext())
                .build();
    }

    @Override
    public TrendingVotesResponse getTrendingVotes(int days, Long blockerId) {
        validateTrendingDays(days);

        LocalDateTime toInKorea = LocalDateTime.now(clock);
        LocalDateTime fromInKorea = toInKorea.minusDays(days);
        // DB의 created_at은 UTC로 저장되어 있으므로, 한국 시간으로 만든 경계값을
        // UTC로 바꿔서 조회해야 조회 기간이 응답의 표시 시각과 어긋나지 않는다.
        LocalDateTime to = toUtc(toInKorea);
        LocalDateTime from = toUtc(fromInKorea);
        List<TrendingVoteScore> periodScores = voteRepository
                .findTopTrendingVotes(from, to, TRENDING_LIMIT, blockerId);

        boolean fallbackApplied = periodScores.isEmpty();
        TrendingScoreType scoreType = fallbackApplied
                ? TrendingScoreType.ALL_TIME
                : TrendingScoreType.PERIOD;
        List<TrendingVoteScore> rankedScores = fallbackApplied
                ? voteRepository.findTopAllTimeTrendingVotes(TRENDING_LIMIT, blockerId)
                : periodScores;

        // 고정 투표라도 로그인 회원이 차단한 작성자의 투표면 노출하지 않는다.
        Optional<Vote> pinnedVote = voteRepository.findByPinType(PinType.TRENDING)
                .filter(vote -> vote.getHiddenAt() == null)
                .filter(vote -> !isAuthorBlocked(blockerId, vote));
        List<SelectedTrendingVote> selectedVotes = selectTrendingVotes(
                rankedScores,
                pinnedVote,
                scoreType,
                from,
                to
        );

        List<TrendingVoteItemResponse> voteItems = buildTrendingVoteItems(selectedVotes);
        return TrendingVotesResponse.builder()
                .requestedDays(days)
                // 응답에는 DB 조회용으로 바꾼 UTC 값이 아니라, 사용자가 보던 한국 시간
                // 그대로에 오프셋만 붙여서 보여준다.
                .from(fromInKorea.atZone(clock.getZone()).toOffsetDateTime())
                .to(toInKorea.atZone(clock.getZone()).toOffsetDateTime())
                .scoreType(scoreType)
                .fallbackApplied(fallbackApplied)
                .votes(voteItems)
                .build();
    }

    /**
     * 작성자 표시 닉네임을 한 곳에서 결정합니다. 비회원 글은 "익명", 보이는 작성자가 없으면(탈퇴·퍼지) "탈퇴한 사용자",
     * 그 외에는 호출처가 계산한 회원 닉네임(memberNickname)을 그대로 씁니다.
     */
    private String authorNickname(Vote vote, Member visibleAuthor, String memberNickname) {
        if (vote.isAnonymousAuthored()) {
            return Vote.ANONYMOUS_NICKNAME;
        }
        return visibleAuthor == null ? Member.WITHDRAWN_NICKNAME : memberNickname;
    }

    private boolean isAuthorBlocked(Long blockerId, Vote vote) {
        if (blockerId == null) {
            return false;
        }
        if (vote.getMember() == null || vote.getMember().getId() == null) {
            // 비회원 글(claim 전·후 모두 anonymous_id 가 남아 있다)은 비회원 차단으로 확인한다.
            return vote.getAnonymousId() != null
                    && memberAnonymousBlockRepository.existsByBlockerIdAndBlockedAnonymousId(blockerId, vote.getAnonymousId());
        }
        return memberBlockRepository.existsByBlockerIdAndBlockedId(blockerId, vote.getMember().getId())
                || (vote.getAnonymousId() != null
                && memberAnonymousBlockRepository.existsByBlockerIdAndBlockedAnonymousId(blockerId, vote.getAnonymousId()));
    }

    private LocalDateTime toUtc(LocalDateTime koreaWallClock) {
        return koreaWallClock.atZone(clock.getZone())
                .withZoneSameInstant(ZoneOffset.UTC)
                .toLocalDateTime();
    }

    private void validateTrendingDays(int days) {
        if (days < MIN_TRENDING_DAYS || days > MAX_TRENDING_DAYS) {
            throw new ApiException(VoteErrorMessage.TRENDING_PERIOD_INVALID.message(), HttpStatus.BAD_REQUEST);
        }
    }

    private List<SelectedTrendingVote> selectTrendingVotes(
            List<TrendingVoteScore> rankedScores,
            Optional<Vote> pinnedVote,
            TrendingScoreType scoreType,
            LocalDateTime from,
            LocalDateTime to
    ) {
        List<SelectedTrendingVote> selectedVotes = new ArrayList<>();
        Long pinnedVoteId = pinnedVote.map(Vote::getId).orElse(null);

        if (pinnedVoteId != null) {
            TrendingVoteScore pinnedScore = rankedScores.stream()
                    .filter(score -> score.voteId().equals(pinnedVoteId))
                    .findFirst()
                    .orElseGet(() -> findPinnedVoteScore(pinnedVoteId, scoreType, from, to));
            selectedVotes.add(new SelectedTrendingVote(
                    pinnedVoteId,
                    pinnedScore,
                    TrendingDisplayType.PINNED
            ));
        }

        rankedScores.stream()
                .filter(score -> !score.voteId().equals(pinnedVoteId))
                .limit(TRENDING_LIMIT - selectedVotes.size())
                .map(score -> new SelectedTrendingVote(
                        score.voteId(),
                        score,
                        TrendingDisplayType.RANKED
                ))
                .forEach(selectedVotes::add);

        return selectedVotes;
    }

    private TrendingVoteScore findPinnedVoteScore(
            Long pinnedVoteId,
            TrendingScoreType scoreType,
            LocalDateTime from,
            LocalDateTime to
    ) {
        Optional<TrendingVoteScore> score = scoreType == TrendingScoreType.PERIOD
                ? voteRepository.findTrendingScoreByVoteId(pinnedVoteId, from, to)
                : voteRepository.findAllTimeTrendingScoreByVoteId(pinnedVoteId);
        return score.orElseGet(() -> TrendingVoteScore.empty(pinnedVoteId));
    }

    private List<TrendingVoteItemResponse> buildTrendingVoteItems(
            List<SelectedTrendingVote> selectedVotes
    ) {
        if (selectedVotes.isEmpty()) {
            return List.of();
        }

        List<Long> voteIds = selectedVotes.stream()
                .map(SelectedTrendingVote::voteId)
                .toList();
        Map<Long, Vote> votesById = voteRepository.findTrendingVoteDetailsByIds(voteIds).stream()
                .collect(Collectors.toMap(Vote::getId, vote -> vote));

        List<Long> memberIds = votesById.values().stream()
                .map(vote -> Member.visibleAuthorOrNull(vote.getMember()))
                .filter(member -> member != null && member.getId() != null)
                .map(Member::getId)
                .distinct()
                .toList();
        Map<Long, String> titleNamesByMemberId = getEquippedTitleNamesByMemberIds(memberIds);
        Map<Long, String> nicknamesByMemberId = getNicknamesByMemberIds(memberIds);

        List<TrendingVoteItemResponse> responses = new ArrayList<>();
        for (SelectedTrendingVote selectedVote : selectedVotes) {
            Vote vote = votesById.get(selectedVote.voteId());
            if (vote == null) {
                continue;
            }
            responses.add(toTrendingVoteItemResponse(
                    responses.size() + 1,
                    selectedVote,
                    vote,
                    titleNamesByMemberId,
                    nicknamesByMemberId
            ));
        }
        return responses;
    }

    private TrendingVoteItemResponse toTrendingVoteItemResponse(
            int displayOrder,
            SelectedTrendingVote selectedVote,
            Vote vote,
            Map<Long, String> titleNamesByMemberId,
            Map<Long, String> nicknamesByMemberId
    ) {
        TrendingVoteScore score = selectedVote.score();
        // 탈퇴(soft delete)한 작성자도 퍼지된 작성자(null)와 똑같이 익명화해서 보여준다.
        Member creator = Member.visibleAuthorOrNull(vote.getMember());
        String memberNickname = Member.WITHDRAWN_NICKNAME;
        String creatorTitle = null;
        Boolean creatorIsBot = creator != null && creator.isBot();
        if (creator != null) {
            if (nicknamesByMemberId.get(creator.getId()) != null) {
                memberNickname = nicknamesByMemberId.get(creator.getId());
            } else if (creator.getName() != null) {
                memberNickname = creator.getName();
            }
            creatorTitle = titleNamesByMemberId.get(creator.getId());
        }
        String createdBy = authorNickname(vote, creator, memberNickname);

        List<HotIssueVoteOptionDto> options = vote.getVoteOptions().stream()
                .map(option -> HotIssueVoteOptionDto.builder()
                        .optionId(option.getId())
                        .content(option.getContent())
                        .imageUrl(option.getImageUrl())
                        .vote_count(option.getVoteCount())
                        .build())
                .toList();

        return TrendingVoteItemResponse.builder()
                .displayOrder(displayOrder)
                .displayType(selectedVote.displayType())
                .voteId(vote.getId())
                .authorId(creator != null ? creator.getId() : null)
                .title(vote.getTitle())
                .content(vote.getContent())
                .category(vote.getCategory() == null ? null : vote.getCategory().name())
                .reactivityScore(score.reactivityScore())
                .voteReactionCount(score.voteReactionCount())
                .commentReactionCount(score.commentReactionCount())
                .totalParticipants(vote.getTotalVoteCount())
                .createdBy(createdBy)
                .isBot(creatorIsBot)
                .anonymous(vote.isAnonymousAuthored())
                .creatorTitle(creatorTitle)
                .createdAt(vote.getCreatedAt())
                .options(options)
                .build();
    }

    private Map<Long, String> getNicknamesByMemberIds(List<Long> memberIds) {
        if (memberIds.isEmpty()) {
            return Map.of();
        }

        return memberProfileRepository.findAllByMemberIdIn(memberIds).stream()
                .filter(profile -> profile.getMember() != null)
                .filter(profile -> profile.getNickname() != null)
                .collect(Collectors.toMap(
                        profile -> profile.getMember().getId(),
                        MemberProfile::getNickname,
                        (existing, replacement) -> existing
                ));
    }

    private record SelectedTrendingVote(
            Long voteId,
            TrendingVoteScore score,
            TrendingDisplayType displayType
    ) {
    }

    /**
     * 사용자의 투표 선택, 취소, 재선택을 처리하고 선택지별 카운트와 전체 카운트를 갱신하는 메서드입니다.
     */
    @Override
    @Transactional // 이 메서드는 데이터를 변경하므로 읽기/쓰기 트랜잭션이 필요합니다. (클래스 레벨의 readOnly = true를 오버라이드)
    public VoteCancleResponseDto processVote(Long userId, Long voteId, Long voteOptionId) {
        // 1. 필수 엔티티들을 조회합니다. (없으면 예외 발생)
        Member member = memberRepository.findByIdAndDeletedAtIsNull(userId)
                .orElseThrow(() -> new ApiException(MemberErrorMessage.MEMBER_NOT_FOUND.message(), HttpStatus.NOT_FOUND));

        Vote vote = findVoteForUpdate(voteId)
                .orElseThrow(() -> new ApiException(VoteErrorMessage.VOTE_NOT_FOUND.message(), HttpStatus.NOT_FOUND));

        VoteOption newVoteOption = findVoteOptionForUpdate(voteOptionId)
                .orElseThrow(() -> new ApiException(VoteErrorMessage.VOTE_OPTION_NOT_FOUND.message(), HttpStatus.NOT_FOUND));

        if (newVoteOption.getVote() == null || !voteId.equals(newVoteOption.getVote().getId())) {
            throw new ApiException(VoteErrorMessage.VOTE_OPTION_NOT_BELONG_TO_VOTE.message(), HttpStatus.BAD_REQUEST);
        }

        // 2. 사용자가 이 투표에 대해 이전에 투표한 선택지가 있는지 확인합니다.
        Optional<MemberVoteOption> existingVote = memberVoteOptionRepository.findByMemberIdAndVoteId(userId, voteId);

        // 오늘의 밸런스 게임이면 오늘 참여 여부를 먼저 확인합니다. (아니면 today = null, 기존 동작 그대로)
        DailyVote today = dailyVoteParticipationService.findTodayFor(voteId).orElse(null);
        boolean participatedToday = today != null && dailyVoteParticipationService.hasParticipated(today, userId);

        boolean isVoted; // 최종적으로 투표가 되어 있는지 여부 (응답 DTO에 사용)
        Integer updatedTotalVoteCount; // 업데이트된 총 투표 수 (응답 DTO에 사용)
        Integer updatedVoteOptionCount; // 업데이트된 선택지별 투표 수 (응답 DTO에 사용)

        if (existingVote.isPresent()) {
            // 3. 이전에 투표한 기록이 있는 경우 (수정 또는 취소)
            MemberVoteOption oldMemberVoteOption = existingVote.get();
            VoteOption oldVoteOption = oldMemberVoteOption.getVoteOption(); // 이전에 투표했던 선택지

            if (today != null && !participatedToday && oldVoteOption.getId().equals(voteOptionId)) {
                // 3-0. 예전에 같은 쪽을 골랐던 사람이 오늘의 게임에 처음 누른 경우: 취소하지 않고 오늘 참여로만 기록
                isVoted = true;
                updatedTotalVoteCount = vote.getTotalVoteCount();
                updatedVoteOptionCount = oldVoteOption.getVoteCount();

            } else if (oldVoteOption.getId().equals(voteOptionId)) {
                // 3-1. 동일한 선택지를 다시 클릭한 경우: 투표 취소
                // member_vote_option에서 해당 기록을 삭제
                memberVoteOptionRepository.delete(oldMemberVoteOption);
                // 기존 선택지의 투표 수 감소
                oldVoteOption.setVoteCount(decrementCount(oldVoteOption.getVoteCount()));
                // 전체 투표 수 감소
                vote.setTotalVoteCount(decrementCount(vote.getTotalVoteCount()));

                isVoted = false; // 투표가 취소되었으므로 false
                updatedTotalVoteCount = vote.getTotalVoteCount();
                updatedVoteOptionCount = oldVoteOption.getVoteCount();

            } else {
                // 3-2. 다른 선택지를 클릭한 경우: 기존 투표 기록의 선택지만 변경 (재선택)
                // 같은 (member_id, vote_id)로 delete 후 insert하면 Hibernate의 실행 순서에 따라
                // unique 제약조건 위반이 발생할 수 있으므로 기존 행을 update합니다.
                oldMemberVoteOption.changeVoteOption(newVoteOption);
                // 기존 선택지의 투표 수 감소
                oldVoteOption.setVoteCount(decrementCount(oldVoteOption.getVoteCount()));
                // 새로운 선택지의 투표 수 증가
                newVoteOption.setVoteCount(incrementCount(newVoteOption.getVoteCount()));

                // 전체 투표수는 변동 없음 (기존 1 감소, 새로운 1 증가)
                isVoted = true; // 새로운 옵션에 투표했으므로 true
                updatedTotalVoteCount = vote.getTotalVoteCount();
                updatedVoteOptionCount = newVoteOption.getVoteCount();
            }
        } else {
            // 4. 이전에 투표한 기록이 없는 경우: 새로운 투표 기록
            MemberVoteOption newMemberVoteOption = MemberVoteOption.builder()
                    .member(member)
                    .vote(vote)
                    .voteOption(newVoteOption)
                    .build();
            saveMemberVoteOption(newMemberVoteOption);
            newVoteOption.setVoteCount(incrementCount(newVoteOption.getVoteCount()));
            vote.setTotalVoteCount(incrementCount(vote.getTotalVoteCount()));

            // 게시물 작성자에게 투표 참여 포인트 지급
            if (vote.getMember() != null && !vote.getMember().getId().equals(userId)) {
                pointService.givePoint(vote.getMember().getId(), PointType.POST_VOTED);
            }

            isVoted = true;
            updatedTotalVoteCount = vote.getTotalVoteCount();
            updatedVoteOptionCount = newVoteOption.getVoteCount();
        }

        // 5. 변경된 엔티티들을 데이터베이스에 저장합니다.
        // @Transactional 덕분에 이 변경사항들이 한 번에 커밋되거나 롤백됩니다.
        voteRepository.save(vote);
        voteOptionRepository.save(newVoteOption); // 새 투표 옵션은 항상 변경되므로 저장

        // 만약 이전 투표 옵션이 있었고, 다른 옵션으로 재선택한 경우라면, 이전 옵션의 voteCount도 저장해야 합니다.
        if (existingVote.isPresent() && !existingVote.get().getVoteOption().getId().equals(voteOptionId)) {
            voteOptionRepository.save(existingVote.get().getVoteOption());
        }

        // 6. 결과 DTO를 구성하여 반환합니다.
        VoteCancleResponseDto response = new VoteCancleResponseDto(
                isVoted,
                updatedTotalVoteCount,
                voteOptionId, // 현재 작업의 대상이 된 voteOptionId
                updatedVoteOptionCount
        );
        if (today != null) {
            response.setDaily(handleDailyVote(today, member, participatedToday, isVoted, voteOptionId));
        }
        return response;
    }

    /**
     * 오늘의 밸런스 게임 투표를 참여 기록에 반영하고 보상과 이번 요청이 반영된 오늘 표를 돌려주는 메서드입니다.
     * 오늘 처음이면 참여(날짜당 1회 포인트), 이미 참여했으면 현재 선택만 바꿉니다(취소면 null).
     */
    private DailyVoteStatus handleDailyVote(DailyVote today, Member member, boolean participatedToday,
                                            boolean isVoted, Long voteOptionId) {
        DailyVoteReward reward;
        List<DailyVoteStreak.StreakRewardItem> streakRewards;
        if (!participatedToday) {
            ParticipationResult result = dailyVoteParticipationService.participateWithStreak(today, member, voteOptionId);
            reward = result.reward();
            streakRewards = result.streakRewards();
        } else {
            dailyVoteParticipationService.updateCurrentOption(today, member.getId(), isVoted ? voteOptionId : null);
            reward = new DailyVoteReward(0, true);
            streakRewards = List.of();
        }
        // 참여/변경 이후에 집계해야 이번 요청이 오늘 표와 연속 현황에 반영됩니다.
        return new DailyVoteStatus(reward, dailyVoteParticipationService.tally(today),
                dailyVoteStreakService.status(member.getId(), today.getVoteDate(), streakRewards));
    }

    private Optional<Vote> findVoteForUpdate(Long voteId) {
        Optional<Vote> lockedVote = voteRepository.findByIdForUpdate(voteId);
        if (lockedVote != null && lockedVote.isPresent()) {
            return lockedVote;
        }
        return voteRepository.findById(voteId);
    }

    private Optional<VoteOption> findVoteOptionForUpdate(Long voteOptionId) {
        Optional<VoteOption> lockedVoteOption = voteOptionRepository.findByIdForUpdate(voteOptionId);
        if (lockedVoteOption != null && lockedVoteOption.isPresent()) {
            return lockedVoteOption;
        }
        return voteOptionRepository.findById(voteOptionId);
    }

    private void saveMemberVoteOption(MemberVoteOption memberVoteOption) {
        try {
            memberVoteOptionRepository.save(memberVoteOption);
            memberVoteOptionRepository.flush();
        } catch (DataIntegrityViolationException e) {
            throw new ApiException(VoteErrorMessage.VOTE_ALREADY_PROCESSED.message(), HttpStatus.BAD_REQUEST);
        }
    }

    private int incrementCount(Integer count) {
        return (count == null ? 0 : count) + 1;
    }

    private int decrementCount(Integer count) {
        return Math.max(0, (count == null ? 0 : count) - 1);
    }
    /**
     * 투표 상세 정보와 현재 사용자의 투표 여부를 함께 조회하는 메서드입니다.
     */
    @Override
    public VoteDetailResponse getVoteDetailById(Long voteId, String anonId) {
        Vote vote = voteRepository.findById(voteId)
                .orElseThrow(() -> new ApiException(VoteErrorMessage.VOTE_DETAIL_NOT_FOUND.message(), HttpStatus.NOT_FOUND));
        if (vote.getHiddenAt() != null) {
            throw new ApiException(VoteErrorMessage.VOTE_DETAIL_NOT_FOUND.message(), HttpStatus.NOT_FOUND);
        }
        // 로그인 회원이 이 글의 비회원 작성자를 차단했으면 상세도 404 (회원 차단은 상세를 막지 않는다).
        Long viewerId = SecurityUtils.currentMemberIdOrNull();
        if (viewerId != null && vote.getAnonymousId() != null
                && memberAnonymousBlockRepository.existsByBlockerIdAndBlockedAnonymousId(viewerId, vote.getAnonymousId())) {
            throw new ApiException(VoteErrorMessage.VOTE_DETAIL_NOT_FOUND.message(), HttpStatus.NOT_FOUND);
        }

        // 탈퇴(soft delete)한 작성자도 퍼지된 작성자(null)와 똑같이 "탈퇴한 사용자"로 익명화한다.
        Member creator = Member.visibleAuthorOrNull(vote.getMember());
        String memberNickname = Member.WITHDRAWN_NICKNAME;
        String creatorTitle = getEquippedTitleName(creator);
        Boolean creatorIsBot = creator != null && creator.isBot();
        if (creator != null && creator.getProfile() != null) {
            memberNickname = creator.getProfile().getNickname();
        }
        String creatorNickname = authorNickname(vote, creator, memberNickname);

        List<VoteDetailResponse.VoteOptionDto> optionDtos = vote.getVoteOptions().stream()
                .sorted(Comparator.comparing(VoteOption::getLabel)) // 선택지는 항상 A, B, C, D 순으로 노출
                .map(option -> VoteDetailResponse.VoteOptionDto.builder()
                        .optionId(option.getId())
                        .content(option.getContent())
                        .imageUrl(option.getImageUrl())
                        .voteCount(option.getVoteCount())
                        .label(option.getLabel().name())
                        .build())
                .collect(Collectors.toList());
        // --- 추가된 로직 시작 ---
        Boolean hasVoted = false;
        String votedOptionLabel = null;

        // 현재 로그인한 사용자 ID 가져오기
        // JwtTokenFilter에서 인증 시 SecurityContextHolder에 userId를 String으로 저장함
        Long currentUserId = null;
        boolean isMine;
        try {
            if (SecurityContextHolder.getContext().getAuthentication() != null &&
                    SecurityContextHolder.getContext().getAuthentication().getName() != null &&
                    !SecurityContextHolder.getContext().getAuthentication().getName().equals("anonymousUser")) {
                currentUserId = Long.parseLong(SecurityContextHolder.getContext().getAuthentication().getName());
            }
        } catch (NumberFormatException e) {
            currentUserId = null;
        }


        if (currentUserId != null) {
            // 로그인 상태에서는 X-Anon-Id 를 보지 않는다. 탈퇴 익명화 전의 실제 member 기준으로 본인 여부를 판단한다.
            final Long loginId = currentUserId;
            isMine = vote.getMember() != null && vote.getMember().getId().equals(loginId);
            // 사용자의 투표 기록 조회
            Optional<MemberVoteOption> userVote = memberVoteOptionRepository.findByMemberIdAndVoteId(currentUserId, voteId);
            if (userVote.isPresent()) {
                hasVoted = true;
                votedOptionLabel = userVote.get().getVoteOption().getLabel().name();
            }
        } else {
            // 비로그인일 때만 X-Anon-Id 를 본다. 형식이 잘못된 헤더는 무시한다.
            Optional<String> parsedAnonId = AnonymousRequestUtils.parseAnonId(anonId);
            isMine = vote.isAnonymousAuthored()
                    && parsedAnonId.map(id -> id.equals(vote.getAnonymousId())).orElse(false);
            Optional<AnonymousVoteOption> anonVote = parsedAnonId
                    .flatMap(id -> anonymousVoteOptionRepository.findByAnonIdAndVoteId(id, voteId));
            if (anonVote.isPresent()) {
                hasVoted = true;
                votedOptionLabel = anonVote.get().getVoteOption().getLabel().name();
            }
        }
        // --- 추가된 로직 끝 ---

        return VoteDetailResponse.builder()
                .voteId(vote.getId())
                .authorId(creator != null ? creator.getId() : null)
                .title(vote.getTitle())
                .content(vote.getContent())
                .category(vote.getCategory())
                .totalVoteCount(vote.getTotalVoteCount())
                .creatorNickname(creatorNickname) // 수정된 닉네임 사용
                .isBot(creatorIsBot)
                .anonymous(vote.isAnonymousAuthored())
                .isMine(isMine)
                .creatorTitle(creatorTitle)
                .createdAt(vote.getCreatedAt())
                .options(optionDtos)
                .hasVoted(hasVoted) // 새로운 필드 값 설정
                .votedOptionLabel(votedOptionLabel) // 새로운 필드 값 설정
                .build();
    }




    /**
     * 새 투표와 선택지, 댓글 그룹을 생성하고 작성 포인트를 지급하는 메서드입니다.
     */
    @Override
    @Transactional
    public Long createVote(Long userId, VoteCreateRequest request) {
        // AI 시드 전용: 금칙어 검사 없음
        Member member = findActiveMember(userId);
        Long voteId = persistVote(member, null, null, request, Map.of(), false);
        pointService.givePoint(userId, PointType.POST_CREATE);
        return voteId;
    }

    @Override
    @Transactional
    public Long createVote(Long userId, VoteCreateRequest request, Map<String, MultipartFile> optionImageFiles) {
        Member member = findActiveMember(userId);
        Long voteId = persistVote(member, null, null, request, optionImageFiles, true);
        pointService.givePoint(userId, PointType.POST_CREATE);
        return voteId;
    }

    /**
     * 비회원 글을 저장합니다. 24시간 한도를 업로드 전에 검사하며 포인트는 지급하지 않습니다.
     */
    @Override
    @Transactional
    public Long createAnonymousVote(String anonId, String ipHash, VoteCreateRequest request,
                                    Map<String, MultipartFile> optionImageFiles) {
        // created_at 은 JPA auditing(JVM 기본 시간대)으로 채워지므로 같은 기준으로 컷오프를 계산한다.
        LocalDateTime since = LocalDateTime.now(clock.withZone(ZoneId.systemDefault())).minusHours(24);
        if (voteRepository.countAnonymousCreatedSince(anonId, since) >= anonymousCreateProperties.getAnonDailyLimit()
                || voteRepository.countAnonymousIpCreatedSince(ipHash, since) >= anonymousCreateProperties.getIpDailyLimit()) {
            throw new ApiException(VoteErrorMessage.ANONYMOUS_CREATE_RATE_LIMITED.message(), HttpStatus.TOO_MANY_REQUESTS);
        }
        return persistVote(null, anonId, ipHash, request, optionImageFiles, true);
    }

    private Member findActiveMember(Long userId) {
        return memberRepository.findByIdAndDeletedAtIsNull(userId)
                .orElseThrow(() -> new ApiException(MemberErrorMessage.MEMBER_NOT_FOUND.message(), HttpStatus.NOT_FOUND));
    }

    /**
     * 투표·선택지·댓글 그룹을 저장합니다(제목·옵션 수·이미지 키 검증 → 금칙어 검사 → 업로드 → 저장).
     * member 가 null 이면 비회원 글(anonymousId 필수). 포인트 지급은 호출자 몫입니다.
     */
    private Long persistVote(Member member, String anonymousId, String anonymousIpHash,
                             VoteCreateRequest request, Map<String, MultipartFile> optionImageFiles,
                             boolean checkForbiddenWords) {
        String trimmedTitle = request.getTitle() != null ? request.getTitle().trim() : null;
        if (trimmedTitle == null || trimmedTitle.isEmpty() || trimmedTitle.length() > 25) {
            throw new ApiException(VoteErrorMessage.VOTE_TITLE_INVALID.message(), HttpStatus.BAD_REQUEST);
        }

        List<VoteCreateRequest.OptionRequest> options = request.getOptions();
        if (options == null || options.isEmpty() || options.size() > 4) {
            throw new ApiException(VoteErrorMessage.VOTE_OPTION_COUNT_INVALID.message(), HttpStatus.BAD_REQUEST);
        }

        validateOptionImageKeys(options);

        // 이미지 업로드 전에 금칙어를 검사해 불필요한 업로드를 막는다.
        if (checkForbiddenWords) {
            forbiddenWordFilter.validate(request);
        }

        Vote vote = Vote.builder()
                .title(request.getTitle())
                .content(request.getContent())
                .category(request.getCategory())
                .member(member)
                .anonymousId(anonymousId)
                .anonymousIpHash(anonymousIpHash)
                .pinType(PinType.NONE)
                .build();

        VoteLabel[] labels = VoteLabel.values();
        for (int i = 0; i < options.size(); i++) {
            VoteCreateRequest.OptionRequest option = options.get(i);
            String imageUrl = uploadOptionImage(option, optionImageFiles);
            VoteOption voteOption = VoteOption.builder()
                    .content(option.getContent())
                    .imageUrl(imageUrl)
                    .label(labels[i])
                    .build();
            vote.addVoteOption(voteOption);
        }

        Vote savedVote = voteRepository.save(vote);

        CommentGroup commentGroup = CommentGroup.builder()
                .vote(savedVote)
                .totalCommentCount(0)
                .build();
        commentGroupRepository.save(commentGroup);

        return savedVote.getId();
    }

    private void validateOptionImageKeys(List<VoteCreateRequest.OptionRequest> options) {
        Set<String> imageKeys = new HashSet<>();
        for (VoteCreateRequest.OptionRequest option : options) {
            String imageKey = option.getImageKey();
            if (!StringUtils.hasText(imageKey)) {
                continue;
            }
            if (!imageKeys.add(imageKey)) {
                throw new ApiException(VoteErrorMessage.VOTE_OPTION_IMAGE_KEY_DUPLICATED.message(), HttpStatus.BAD_REQUEST);
            }
        }
    }

    private String uploadOptionImage(VoteCreateRequest.OptionRequest option, Map<String, MultipartFile> optionImageFiles) {
        String imageKey = option.getImageKey();
        if (!StringUtils.hasText(imageKey)) {
            return null;
        }

        MultipartFile imageFile = optionImageFiles.get(imageKey);
        if (imageFile == null || imageFile.isEmpty()) {
            throw new ApiException(VoteErrorMessage.VOTE_OPTION_IMAGE_NOT_FOUND.message(), HttpStatus.BAD_REQUEST);
        }

        return storageService.uploadImage(imageFile, "vote-options");
    }

    /**
     * 커서 기반 페이지네이션으로 투표 목록을 조회하고 목록 응답 DTO를 구성하는 메서드입니다.
     */
    @Override
    public VoteListResponse getVotesByCategoryAndSort(
            Member loginUser, String category, String sort, String cursor, int size, Boolean isBot) {
        validateVoteListRequest(category, sort, cursor, size);

        Long blockerId = loginUser != null ? loginUser.getId() : null;
        List<Vote> votes = voteRepository.findVotesByCursor(category, sort, cursor, size, isBot, blockerId);

        boolean hasNext = votes.size() > size;
        String nextCursor = null;

        if (hasNext) {
            votes.remove(votes.size() - 1);
            Vote lastVote = votes.get(votes.size() - 1);
            if ("popular".equalsIgnoreCase(sort)) {
                nextCursor = lastVote.getTotalVoteCount() + "_" + lastVote.getCreatedAt() + "_" + lastVote.getId();
            } else { // latest
                nextCursor = lastVote.getCreatedAt() + "_" + lastVote.getId();
            }
        }

        List<Long> creatorMemberIds = votes.stream()
                .map(vote -> Member.visibleAuthorOrNull(vote.getMember()))
                .filter(member -> member != null && member.getId() != null)
                .map(Member::getId)
                .distinct()
                .collect(Collectors.toList());
        Map<Long, String> equippedTitleNamesByMemberId = getEquippedTitleNamesByMemberIds(creatorMemberIds);

        List<VoteListResponse.VoteDto> voteDtos = votes.stream()
                .map(vote -> {
                    // 탈퇴(soft delete)한 작성자도 퍼지된 작성자(null)와 똑같이 "탈퇴한 사용자"로 익명화한다.
                    // (삭제 권한 canDelete는 작성자 노출이 아니므로 실제 작성자 기준을 유지한다.)
                    Member author = Member.visibleAuthorOrNull(vote.getMember());
                    String memberNickname = Member.WITHDRAWN_NICKNAME;
                    if (author != null && author.getProfile() != null) {
                        memberNickname = author.getProfile().getNickname();
                    } else if (author != null && author.getName() != null) {
                        memberNickname = author.getName();
                    }
                    String creatorNickname = authorNickname(vote, author, memberNickname);

                    List<VoteListResponse.VoteOptionListDto> optionListDtos = vote.getVoteOptions().stream()
                            .sorted(Comparator.comparing(VoteOption::getLabel)) // 선택지는 항상 A, B, C, D 순으로 노출
                            .map(option -> VoteListResponse.VoteOptionListDto.builder()
                                    .id(option.getId())
                                    .content(option.getContent())
                                    .imageUrl(option.getImageUrl())
                                    .label(option.getLabel().name())
                                    .build())
                            .collect(Collectors.toList());

                    Integer totalCommentCount = 0;
                    if (vote.getCommentGroup() != null) {
                        totalCommentCount = vote.getCommentGroup().getTotalCommentCount();
                    }

                    boolean isAdmin = loginUser != null && loginUser.getRole() == Role.ADMIN;
                    boolean canDelete = false;
                    if (loginUser != null && vote.getMember() != null) {
                        canDelete = isAdmin || vote.getMember().getId().equals(loginUser.getId());
                    }
                    return VoteListResponse.VoteDto.builder()
                            .id(vote.getId())
                            .title(vote.getTitle())
                            .content(vote.getContent())
                            .category(vote.getCategory().name())
                            .member_id(author != null ? author.getId() : null)
                            .authorId(author != null ? author.getId() : null)
                            .nickname(creatorNickname)
                            .isBot(author != null && author.isBot())
                            .anonymous(vote.isAnonymousAuthored())
                            .member_title(author != null
                                    ? equippedTitleNamesByMemberId.get(author.getId())
                                    : null)
                            .created_at(vote.getCreatedAt())
                            .total_vote_count(vote.getTotalVoteCount())
                            .total_comment_count(totalCommentCount)
                            .options(optionListDtos)
                            .canDelete(canDelete)
                            .build();
                })
                .collect(Collectors.toList());

        return VoteListResponse.builder()
                .votes(voteDtos)
                .has_next_page(hasNext)
                .next_cursor(nextCursor)
                .build();
    }

    private void validateVoteListRequest(String category, String sort, String cursor, int size) {
        PaginationValidator.validateSize(size);

        validateCategory(category);
        validateSort(sort);
        validateCursor(sort, cursor);
    }

    private void validateCategory(String category) {
        if (category == null || category.isBlank()) {
            throw new ApiException(VoteErrorMessage.CATEGORY_INVALID.message(), HttpStatus.BAD_REQUEST);
        }

        boolean validCategory = Arrays.stream(VoteCategory.values())
                .anyMatch(voteCategory -> voteCategory.name().equalsIgnoreCase(category));
        if (!validCategory) {
            throw new ApiException(VoteErrorMessage.CATEGORY_INVALID.message(), HttpStatus.BAD_REQUEST);
        }
    }

    private void validateSort(String sort) {
        if (sort == null || sort.isBlank()) {
            throw new ApiException(VoteErrorMessage.SORT_INVALID.message(), HttpStatus.BAD_REQUEST);
        }

        if (!"latest".equalsIgnoreCase(sort) && !"popular".equalsIgnoreCase(sort)) {
            throw new ApiException(VoteErrorMessage.SORT_INVALID.message(), HttpStatus.BAD_REQUEST);
        }
    }

    private void validateCursor(String sort, String cursor) {
        if (cursor == null) {
            return;
        }

        if (cursor.isBlank()) {
            throw new ApiException(VoteErrorMessage.CURSOR_INVALID.message(), HttpStatus.BAD_REQUEST);
        }

        try {
            if ("popular".equalsIgnoreCase(sort)) {
                String[] parts = cursor.split("_");
                if (parts.length != 3) {
                    throw new ApiException(VoteErrorMessage.CURSOR_INVALID.message(), HttpStatus.BAD_REQUEST);
                }
                Integer.parseInt(parts[0]);
                LocalDateTime.parse(parts[1]);
                Long.parseLong(parts[2]);
            } else {
                String[] parts = cursor.split("_");
                if (parts.length != 2) {
                    throw new ApiException(VoteErrorMessage.CURSOR_INVALID.message(), HttpStatus.BAD_REQUEST);
                }
                LocalDateTime.parse(parts[0]);
                Long.parseLong(parts[1]);
            }
        } catch (RuntimeException e) {
            throw new ApiException(VoteErrorMessage.CURSOR_INVALID.message(), HttpStatus.BAD_REQUEST);
        }
    }

    /**
     * 투표 작성자 또는 관리자가 투표를 소프트 삭제하는 메서드입니다.
     */
    @Override
    @Transactional
    public void deleteVote(Long userId, Long voteId) {
        Vote vote = voteRepository.findById(voteId)
                .orElseThrow(() -> new ApiException(VoteErrorMessage.VOTE_DETAIL_NOT_FOUND.message(), HttpStatus.NOT_FOUND));

        boolean isAdminToken = userId != null && userId == 0L && SecurityUtils.isCurrentUserAdmin();
        Member member = isAdminToken
                ? Member.builder().id(userId).role(Role.ADMIN).build()
                : memberRepository.findByIdAndDeletedAtIsNull(userId)
                .orElseThrow(() -> new ApiException(MemberErrorMessage.MEMBER_NOT_FOUND.message(), HttpStatus.NOT_FOUND));

        // 권한 확인 - 자기 자신 혹은 관리자
        if ((vote.getMember() == null || !vote.getMember().getId().equals(userId)) && member.getRole() != Role.ADMIN) {
            throw new ApiException(VoteErrorMessage.DELETE_PERMISSION_DENIED.message(), HttpStatus.FORBIDDEN);
        }

        softDeleteVote(vote);
    }

    /**
     * 비회원이 자신이 쓴 글(claim 전)을 소프트 삭제합니다. 숨김 처리된 글도 본인은 삭제할 수 있습니다.
     */
    @Override
    @Transactional
    public void deleteAnonymousVote(Long voteId, String anonId) {
        Vote vote = voteRepository.findById(voteId)
                .orElseThrow(() -> new ApiException(VoteErrorMessage.VOTE_DETAIL_NOT_FOUND.message(), HttpStatus.NOT_FOUND));

        if (!vote.isAnonymousAuthored() || !vote.getAnonymousId().equals(anonId)) {
            throw new ApiException(VoteErrorMessage.DELETE_PERMISSION_DENIED.message(), HttpStatus.FORBIDDEN);
        }

        softDeleteVote(vote);
    }

    /**
     * 회원/비회원 삭제가 공유하는 소프트 삭제 후처리입니다.
     */
    private void softDeleteVote(Vote vote) {
        // 고정된 투표가 삭제되면 핀을 해제해, 삭제된 행이 pin_type UNIQUE 슬롯을
        // 계속 점유해 새 고정을 막는 일이 없게 한다.
        vote.unpin();
        // BaseEntity의 softDelete() 메서드 사용
        vote.softDelete();
        voteRepository.save(vote);
        // 오늘의 밸런스로 쓰이던 게임이면 교체/예약 해제
        dailyVoteLifecycleService.onVoteDeleted(vote.getId());
    }

    @Override
    @Transactional
    // 고정 , 고정 해제 기능은 vote 엔티티에 메서드로 존재
    /**
     * 관리자 권한으로 투표의 트렌딩 고정 상태를 변경하는 메서드입니다.
     */
    public void updatePinStatus(Member member, Long voteId, PinType pinType) {
        if (member.getRole() != Role.ADMIN) {
            throw new ApiException(VoteErrorMessage.PERMISSION_DENIED.message(), HttpStatus.FORBIDDEN);
        }
        if (pinType == null) {
            throw new ApiException(VoteErrorMessage.PIN_TYPE_REQUIRED.message(), HttpStatus.BAD_REQUEST);
        }
        Vote vote = voteRepository.findById(voteId)
                .orElseThrow(() -> new ApiException(VoteErrorMessage.POST_NOT_FOUND.message(), HttpStatus.NOT_FOUND));

        if (pinType == PinType.NONE) {
            vote.unpin();
            voteRepository.save(vote);
            return;
        }

        try {
            // 이미 고정된 다른 게시물이 존재한다면 먼저 해제해 DB에 반영한다.
            // 이 단계는 NULL로 바뀌므로 UNIQUE 제약과 충돌하지 않는다.
            voteRepository.findByPinType(pinType).ifPresent(existing -> {
                if (!existing.getId().equals(voteId)) {
                    existing.unpin();
                    voteRepository.saveAndFlush(existing);
                }
            });
            // 대상 투표를 고정하는 이 flush에서만 UNIQUE 제약 위반이 날 수 있다.
            // 동시에 다른 투표를 같은 pinType으로 고정하려는 요청이 먼저 커밋되면
            // 이 지점에서 DataIntegrityViolationException이 발생해 충돌을 잡아낸다.
            vote.pin(pinType);
            voteRepository.saveAndFlush(vote);
        } catch (DataIntegrityViolationException e) {
            throw new ApiException(VoteErrorMessage.PIN_CONFLICT.message(), HttpStatus.CONFLICT);
        }
    }

    private String getEquippedTitleName(Member member) {
        if (member == null || member.getId() == null) {
            return null;
        }

        return memberProfileTitleRepository.findByMemberProfileMemberIdAndEquippedTrue(member.getId())
                .map(MemberProfileTitle::getTitle)
                .map(Title::getName)
                .orElse(null);
    }

    private Map<Long, String> getEquippedTitleNamesByMemberIds(List<Long> memberIds) {
        if (memberIds.isEmpty()) {
            return Map.of();
        }

        return memberProfileTitleRepository.findAllEquippedWithTitleByMemberIds(memberIds).stream()
                .filter(memberProfileTitle -> memberProfileTitle.getMemberProfile() != null)
                .filter(memberProfileTitle -> memberProfileTitle.getMemberProfile().getMember() != null)
                .filter(memberProfileTitle -> memberProfileTitle.getTitle() != null)
                .collect(Collectors.toMap(
                        memberProfileTitle -> memberProfileTitle.getMemberProfile().getMember().getId(),
                        memberProfileTitle -> memberProfileTitle.getTitle().getName(),
                        (existing, replacement) -> existing
                ));
    }

}
