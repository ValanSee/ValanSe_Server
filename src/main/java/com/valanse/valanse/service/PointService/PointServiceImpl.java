package com.valanse.valanse.service.PointService;

import com.valanse.valanse.common.api.ApiException;
import com.valanse.valanse.common.message.MemberErrorMessage;
import com.valanse.valanse.common.message.PointErrorMessage;
import com.valanse.valanse.common.message.ProfileErrorMessage;
import com.valanse.valanse.domain.Member;
import com.valanse.valanse.domain.MemberProfile;
import com.valanse.valanse.domain.PointHistory;
import com.valanse.valanse.domain.enums.PointType;
import com.valanse.valanse.dto.PointHistory.PointHistoryResponse;
import com.valanse.valanse.repository.MemberProfileRepository;
import com.valanse.valanse.repository.MemberRepository;
import com.valanse.valanse.repository.PointHistoryRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Service
@RequiredArgsConstructor
@Transactional
/**
 * 회원 포인트 지급, 사용 기록, 포인트 히스토리 조회를 처리하는 서비스 코드입니다.
 */
public class PointServiceImpl implements PointService {

    private final MemberRepository memberRepository;
    private final MemberProfileRepository memberProfileRepository;
    private final PointHistoryRepository pointHistoryRepository;

    // 포인트 정책
    private static final long SIGN_UP_POINT = 40L;
    private static final long POST_CREATE_POINT = 5L;
    private static final long COMMENT_CREATE_POINT = 1L;
    private static final long POST_VOTED_POINT = 1L;
    private static final long HOT_ISSUE_POINT = 50L;
    private static final long DAILY_VOTE_POINT = 3L;
    private static final long DAILY_WIN_POINT = 5L;
    private static final long DAILY_TIE_POINT = 10L;
    private static final long ATTENDANCE_POINT = 1L;
    private static final long ATTENDANCE_WEEK_POINT = 5L;
    private static final long ATTENDANCE_MONTH_POINT = 20L;
    private static final long DAILY_STREAK_3_POINT = 5L;
    private static final long DAILY_STREAK_7_POINT = 10L;
    private static final long DAILY_STREAK_30_POINT = 30L;
    private static final long WEEKLY_RANK_1_POINT = 100L;
    private static final long WEEKLY_RANK_2_POINT = 50L;
    private static final long WEEKLY_RANK_3_POINT = 30L;

    // 댓글 포인트 일일 최대 획득 횟수
    private static final long COMMENT_DAILY_LIMIT = 3L;

    // 날짜 포맷터

    /**
     * 포인트 정책에 따라 회원에게 보상 포인트를 지급하고 이력을 저장하는 메서드입니다.
     */
    @Override
    public void givePoint(Long memberId, PointType type) {
        Member member = memberRepository.findByIdAndDeletedAtIsNull(memberId)
                .orElseThrow(() -> new ApiException(MemberErrorMessage.MEMBER_NOT_FOUND.message(), HttpStatus.NOT_FOUND));

        if (member.isBot()) {
            return;
        }

        MemberProfile profile = findMemberProfileForUpdate(memberId)
                .orElseThrow(() -> new ApiException(ProfileErrorMessage.PROFILE_NOT_FOUND.message(), HttpStatus.NOT_FOUND));

        long amount = switch (type) {
            case SIGN_UP -> SIGN_UP_POINT;
            case POST_CREATE -> POST_CREATE_POINT;
            case COMMENT_CREATE -> {
                // 오늘 자정부터 현재까지 댓글 포인트 획득 횟수 체크
                LocalDateTime todayStart = LocalDate.now().atStartOfDay();
                long todayCount = pointHistoryRepository.countByMemberIdAndTypeAndCreatedAtAfter(
                        memberId, PointType.COMMENT_CREATE, todayStart
                );
                if (todayCount >= COMMENT_DAILY_LIMIT) {
                    yield 0L; // 일일 제한 초과 시 0 포인트 지급
                }
                yield COMMENT_CREATE_POINT;
            }
            case POST_VOTED -> POST_VOTED_POINT;
            case HOT_ISSUE -> HOT_ISSUE_POINT;
            case DAILY_VOTE -> DAILY_VOTE_POINT;
            case DAILY_WIN -> DAILY_WIN_POINT;
            case DAILY_TIE -> DAILY_TIE_POINT;
            case ATTENDANCE -> ATTENDANCE_POINT;
            case ATTENDANCE_WEEK -> ATTENDANCE_WEEK_POINT;
            case ATTENDANCE_MONTH -> ATTENDANCE_MONTH_POINT;
            case DAILY_STREAK_3 -> DAILY_STREAK_3_POINT;
            case DAILY_STREAK_7 -> DAILY_STREAK_7_POINT;
            case DAILY_STREAK_30 -> DAILY_STREAK_30_POINT;
            case WEEKLY_RANK_1 -> WEEKLY_RANK_1_POINT;
            case WEEKLY_RANK_2 -> WEEKLY_RANK_2_POINT;
            case WEEKLY_RANK_3 -> WEEKLY_RANK_3_POINT;
            case TITLE_PURCHASE -> throw new ApiException(PointErrorMessage.INVALID_REWARD_TYPE.message(), HttpStatus.BAD_REQUEST);
        };

        // 포인트가 0보다 클 때만 포인트 지급 및 히스토리 저장
        if (amount > 0) {
            memberProfileRepository.addPointAtomically(memberId, amount);
            MemberProfile updatedProfile = memberProfileRepository.findByMemberId(memberId)
                    .orElseThrow(() -> new ApiException(ProfileErrorMessage.PROFILE_NOT_FOUND.message(), HttpStatus.NOT_FOUND));

            PointHistory history = PointHistory.builder()
                    .member(member)
                    .amount(amount)
                    .remainingPoint(updatedProfile.getPoint())
                    .type(type)
                    .build();
            pointHistoryRepository.save(history);
        }
    }

    /**
     * 포인트 사용 내역을 음수 금액으로 기록하는 메서드입니다.
     */
    @Override
    public void recordPointUsage(Long memberId, long amount, PointType type) {
        if (amount <= 0) {
            throw new ApiException(PointErrorMessage.USAGE_POINT_INVALID.message(), HttpStatus.BAD_REQUEST);
        }

        Member member = memberRepository.findByIdAndDeletedAtIsNull(memberId)
                .orElseThrow(() -> new ApiException(MemberErrorMessage.MEMBER_NOT_FOUND.message(), HttpStatus.NOT_FOUND));

        MemberProfile profile = findMemberProfileForUpdate(memberId)
                .orElseThrow(() -> new ApiException(ProfileErrorMessage.PROFILE_NOT_FOUND.message(), HttpStatus.NOT_FOUND));

        PointHistory history = PointHistory.builder()
                .member(member)
                .amount(-amount)
                .remainingPoint(profile.getPoint())
                .type(type)
                .build();
        pointHistoryRepository.save(history);
    }

    /**
     * 회원의 포인트 변동 이력을 최신순 응답으로 조회하는 메서드입니다.
     */
    @Override
    @Transactional(readOnly = true)
    public PointHistoryResponse getPointHistory(Long memberId, Pageable pageable) {
        // 회원 존재 여부 확인
        memberRepository.findByIdAndDeletedAtIsNull(memberId)
                .orElseThrow(() -> new ApiException(MemberErrorMessage.MEMBER_NOT_FOUND.message(), HttpStatus.NOT_FOUND));

        Slice<PointHistory> histories = pointHistoryRepository.findByMemberIdOrderByCreatedAtDescIdDesc(memberId, pageable);
        Map<Long, Long> fallbackRemainingPoints = histories.getContent().stream()
                .anyMatch(history -> history.getRemainingPoint() == null)
                ? calculateRemainingPoints(pointHistoryRepository.findByMemberId(memberId))
                : Map.of();

        // DTO로 변환
        List<PointHistoryResponse.PointHistoryItem> historyItems = histories.getContent().stream()
                .map(history -> new PointHistoryResponse.PointHistoryItem(
                        history.getId(),
                        history.getAmount(),
                        history.getRemainingPoint() != null
                                ? history.getRemainingPoint()
                                : fallbackRemainingPoints.get(history.getId()),
                        history.getType(),
                        getPointTypeDescription(history.getType()),
                        history.getCreatedAt()
                ))
                .toList();

        return new PointHistoryResponse(
                historyItems,
                pageable.getPageNumber(),
                pageable.getPageSize(),
                histories.hasNext()
        );
    }

    private Map<Long, Long> calculateRemainingPoints(List<PointHistory> histories) {
        Map<Long, Long> remainingPoints = new HashMap<>();
        long balance = 0L;

        List<PointHistory> oldestFirstHistories = histories.stream()
                .sorted((h1, h2) -> {
                    if (h1.getCreatedAt() == null && h2.getCreatedAt() == null) {
                        return compareId(h1, h2);
                    }
                    if (h1.getCreatedAt() == null) return -1;
                    if (h2.getCreatedAt() == null) return 1;

                    int createdAtCompare = h1.getCreatedAt().compareTo(h2.getCreatedAt());
                    return createdAtCompare != 0 ? createdAtCompare : compareId(h1, h2);
                })
                .toList();

        for (PointHistory history : oldestFirstHistories) {
            balance += history.getAmount();
            remainingPoints.put(history.getId(), balance);
        }

        return remainingPoints;
    }

    private int compareId(PointHistory h1, PointHistory h2) {
        if (h1.getId() == null && h2.getId() == null) return 0;
        if (h1.getId() == null) return -1;
        if (h2.getId() == null) return 1;
        return h1.getId().compareTo(h2.getId());
    }

    private String getPointTypeDescription(PointType type) {
        return switch (type) {
            case SIGN_UP -> "회원가입";
            case POST_CREATE -> "게시글 작성";
            case COMMENT_CREATE -> "댓글 작성";
            case POST_VOTED -> "투표 참여";
            case HOT_ISSUE -> "핫이슈";
            case DAILY_VOTE -> "오늘의 밸런스 참여";
            case DAILY_WIN -> "오늘의 밸런스 승리";
            case DAILY_TIE -> "오늘의 밸런스 무승부";
            case ATTENDANCE -> "출석";
            case ATTENDANCE_WEEK -> "출석 7일 보너스";
            case ATTENDANCE_MONTH -> "출석 한 달 개근";
            case DAILY_STREAK_3 -> "오늘의 밸런스 3일 연속";
            case DAILY_STREAK_7 -> "오늘의 밸런스 7일 연속";
            case DAILY_STREAK_30 -> "오늘의 밸런스 30일 연속";
            case WEEKLY_RANK_1 -> "주간 랭킹 1위";
            case WEEKLY_RANK_2 -> "주간 랭킹 2위";
            case WEEKLY_RANK_3 -> "주간 랭킹 3위";
            case TITLE_PURCHASE -> "칭호 구매";
        };
    }

    private Optional<MemberProfile> findMemberProfileForUpdate(Long memberId) {
        Optional<MemberProfile> lockedProfile = memberProfileRepository.findByMemberIdForUpdate(memberId);
        if (lockedProfile != null && lockedProfile.isPresent()) {
            return lockedProfile;
        }
        return memberProfileRepository.findByMemberId(memberId);
    }
}
