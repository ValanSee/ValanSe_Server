package com.valanse.valanse.service.PointService;

import com.valanse.valanse.common.api.ApiException;
import com.valanse.valanse.common.message.MemberErrorMessage;
import com.valanse.valanse.domain.Member;
import com.valanse.valanse.domain.MemberProfile;
import com.valanse.valanse.domain.PointHistory;
import com.valanse.valanse.domain.enums.PointType;
import com.valanse.valanse.dto.PointHistory.PointHistoryResponse;
import com.valanse.valanse.repository.MemberProfileRepository;
import com.valanse.valanse.repository.MemberRepository;
import com.valanse.valanse.repository.PointHistoryRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.SliceImpl;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PointServiceImplTest {

    @Mock
    private MemberRepository memberRepository;

    @Mock
    private MemberProfileRepository memberProfileRepository;

    @Mock
    private PointHistoryRepository pointHistoryRepository;

    @InjectMocks
    private PointServiceImpl pointService;

    @Test
    @DisplayName("포인트 히스토리 조회 - 성공")
    void getPointHistory_Success() {
        // Given
        Long memberId = 1L;
        Member member = Member.builder().id(memberId).build();

        List<PointHistory> histories = Arrays.asList(
            PointHistory.builder()
                .id(1L)
                .member(member)
                .amount(40L)
                .remainingPoint(40L)
                .type(PointType.SIGN_UP)
                .build(),
            PointHistory.builder()
                .id(2L)
                .member(member)
                .amount(5L)
                .remainingPoint(45L)
                .type(PointType.POST_CREATE)
                .build(),
            PointHistory.builder()
                .id(3L)
                .member(member)
                .amount(1L)
                .remainingPoint(46L)
                .type(PointType.COMMENT_CREATE)
                .build()
        );

        when(memberRepository.findByIdAndDeletedAtIsNull(memberId))
            .thenReturn(Optional.of(member));
        when(pointHistoryRepository.findByMemberIdOrderByCreatedAtDescIdDesc(memberId, PageRequest.of(0, 10)))
            .thenReturn(new SliceImpl<>(histories, PageRequest.of(0, 10), false));

        // When
        PointHistoryResponse response = pointService.getPointHistory(memberId, PageRequest.of(0, 10));

        // Then
        assertThat(response).isNotNull();
        assertThat(response.pointHistory()).hasSize(3);

        PointHistoryResponse.PointHistoryItem firstItem = response.pointHistory().get(0);
        assertThat(firstItem.amount()).isEqualTo(40L);
        assertThat(firstItem.remainingPoint()).isEqualTo(40L);
        assertThat(firstItem.type()).isEqualTo(PointType.SIGN_UP);
        assertThat(firstItem.typeDescription()).isEqualTo("회원가입");
    }

    @Test
    @DisplayName("포인트 히스토리 조회 - 회원이 존재하지 않는 경우")
    void getPointHistory_MemberNotFound() {
        // Given
        Long memberId = 999L;
        when(memberRepository.findByIdAndDeletedAtIsNull(memberId))
            .thenReturn(Optional.empty());

        // When & Then
        assertThatThrownBy(() -> pointService.getPointHistory(memberId, PageRequest.of(0, 10)))
            .isInstanceOf(ApiException.class)
            .hasMessage(MemberErrorMessage.MEMBER_NOT_FOUND.message());
    }

    @Test
    @DisplayName("포인트 타입 설명 확인")
    void getPointTypeDescription_AllTypes() {
        // Given
        Long memberId = 1L;
        Member member = Member.builder().id(memberId).build();

        List<PointHistory> histories = Arrays.asList(
            PointHistory.builder().id(1L).member(member).amount(40L).type(PointType.SIGN_UP).build(),
            PointHistory.builder().id(2L).member(member).amount(5L).type(PointType.POST_CREATE).build(),
            PointHistory.builder().id(3L).member(member).amount(1L).type(PointType.COMMENT_CREATE).build(),
            PointHistory.builder().id(4L).member(member).amount(1L).type(PointType.POST_VOTED).build(),
            PointHistory.builder().id(5L).member(member).amount(50L).type(PointType.HOT_ISSUE).build(),
            PointHistory.builder().id(6L).member(member).amount(-300L).type(PointType.TITLE_PURCHASE).build()
        );

        when(memberRepository.findByIdAndDeletedAtIsNull(memberId))
            .thenReturn(Optional.of(member));
        when(pointHistoryRepository.findByMemberIdOrderByCreatedAtDescIdDesc(memberId, PageRequest.of(0, 10)))
            .thenReturn(new SliceImpl<>(histories, PageRequest.of(0, 10), false));
        when(pointHistoryRepository.findByMemberId(memberId))
            .thenReturn(histories);

        // When
        PointHistoryResponse response = pointService.getPointHistory(memberId, PageRequest.of(0, 10));

        // Then
        List<PointHistoryResponse.PointHistoryItem> items = response.pointHistory();
        assertThat(items.get(0).typeDescription()).isEqualTo("회원가입");
        assertThat(items.get(1).typeDescription()).isEqualTo("게시글 작성");
        assertThat(items.get(2).typeDescription()).isEqualTo("댓글 작성");
        assertThat(items.get(3).typeDescription()).isEqualTo("투표 참여");
        assertThat(items.get(4).typeDescription()).isEqualTo("핫이슈");
        assertThat(items.get(5).typeDescription()).isEqualTo("칭호 구매");
    }

    @Test
    @DisplayName("포인트 사용 내역 기록 - 칭호 구매")
    void recordPointUsage_TitlePurchase() {
        // Given
        Long memberId = 1L;
        Member member = Member.builder().id(memberId).build();
        MemberProfile profile = MemberProfile.builder()
            .member(member)
            .point(700L)
            .build();

        when(memberRepository.findByIdAndDeletedAtIsNull(memberId))
            .thenReturn(Optional.of(member));
        when(memberProfileRepository.findByMemberId(memberId))
            .thenReturn(Optional.of(profile));

        // When
        pointService.recordPointUsage(memberId, 300L, PointType.TITLE_PURCHASE);

        // Then
        verify(pointHistoryRepository).save(argThat(history ->
            history.getMember() == member &&
                history.getAmount().equals(-300L) &&
                history.getRemainingPoint().equals(700L) &&
                history.getType() == PointType.TITLE_PURCHASE
        ));
    }

    @Test
    @DisplayName("createdAt은 문자열로 미리 포맷하지 않고 LocalDateTime 그대로 내려간다 (#344)")
    void getPointHistory_DateFormatting() {
        // Given
        Long memberId = 1L;
        Member member = Member.builder().id(memberId).build();

        LocalDateTime testDateTime = LocalDateTime.of(2026, 4, 26, 15, 30, 22);

        // PointHistory 객체를 mock으로 생성
        PointHistory mockHistory = mock(PointHistory.class);
        when(mockHistory.getId()).thenReturn(1L);
        when(mockHistory.getAmount()).thenReturn(40L);
        when(mockHistory.getRemainingPoint()).thenReturn(40L);
        when(mockHistory.getType()).thenReturn(PointType.SIGN_UP);
        when(mockHistory.getCreatedAt()).thenReturn(testDateTime);

        List<PointHistory> histories = Arrays.asList(mockHistory);

        when(memberRepository.findByIdAndDeletedAtIsNull(memberId))
            .thenReturn(Optional.of(member));
        when(pointHistoryRepository.findByMemberIdOrderByCreatedAtDescIdDesc(memberId, PageRequest.of(0, 10)))
            .thenReturn(new SliceImpl<>(histories, PageRequest.of(0, 10), false));

        // When
        PointHistoryResponse response = pointService.getPointHistory(memberId, PageRequest.of(0, 10));

        // Then
        assertThat(response).isNotNull();
        assertThat(response.pointHistory()).hasSize(1);

        PointHistoryResponse.PointHistoryItem item = response.pointHistory().get(0);
        // createdAt은 DB에 저장된 LocalDateTime 그대로 내려가야 응답 경계의 전역 직렬화기가
        // +09:00 오프셋을 적용할 수 있다. 여기서 문자열로 미리 포맷해버리면 오프셋이 붙지 않는다.
        assertThat(item.createdAt()).isEqualTo(testDateTime);
        assertThat(item.amount()).isEqualTo(40L);
        assertThat(item.remainingPoint()).isEqualTo(40L);
        assertThat(item.type()).isEqualTo(PointType.SIGN_UP);
        assertThat(item.typeDescription()).isEqualTo("회원가입");
    }

    @Test
    @DisplayName("일반 회원에게는 포인트가 정상 지급되고 이력이 저장된다")
    void givePoint_NormalMember_PointGivenAndHistorySaved() {
        // Given
        Long memberId = 1L;
        Member member = Member.builder().id(memberId).isBot(false).build();
        MemberProfile profileBeforeUpdate = MemberProfile.builder().member(member).point(100L).build();
        MemberProfile profileAfterUpdate = MemberProfile.builder().member(member).point(105L).build();

        when(memberRepository.findByIdAndDeletedAtIsNull(memberId)).thenReturn(Optional.of(member));
        when(memberProfileRepository.findByMemberIdForUpdate(memberId)).thenReturn(Optional.of(profileBeforeUpdate));
        when(memberProfileRepository.findByMemberId(memberId)).thenReturn(Optional.of(profileAfterUpdate));

        // When
        pointService.givePoint(memberId, PointType.POST_CREATE);

        // Then
        verify(memberProfileRepository).addPointAtomically(memberId, 5L);
        verify(pointHistoryRepository).save(argThat(history ->
            history.getMember() == member &&
                history.getAmount().equals(5L) &&
                history.getRemainingPoint().equals(105L) &&
                history.getType() == PointType.POST_CREATE
        ));
    }

    @Test
    @DisplayName("회원가입 포인트는 일반 회원에게 40점 지급된다")
    void givePoint_SignUp_Gives40Points() {
        // Given
        Long memberId = 2L;
        Member member = Member.builder().id(memberId).isBot(false).build();
        MemberProfile profileBeforeUpdate = MemberProfile.builder().member(member).point(0L).build();
        MemberProfile profileAfterUpdate = MemberProfile.builder().member(member).point(40L).build();

        when(memberRepository.findByIdAndDeletedAtIsNull(memberId)).thenReturn(Optional.of(member));
        when(memberProfileRepository.findByMemberIdForUpdate(memberId)).thenReturn(Optional.of(profileBeforeUpdate));
        when(memberProfileRepository.findByMemberId(memberId)).thenReturn(Optional.of(profileAfterUpdate));

        // When
        pointService.givePoint(memberId, PointType.SIGN_UP);

        // Then
        verify(memberProfileRepository).addPointAtomically(memberId, 40L);
        verify(pointHistoryRepository).save(argThat(history ->
            history.getAmount().equals(40L) &&
                history.getRemainingPoint().equals(40L) &&
                history.getType() == PointType.SIGN_UP
        ));
    }

    @Test
    @DisplayName("봇 회원에게는 포인트를 지급하지 않는다")
    void givePoint_BotMember_NoPointGiven() {
        // Given
        Long botMemberId = 3L;
        Member botMember = Member.builder().id(botMemberId).isBot(true).build();

        when(memberRepository.findByIdAndDeletedAtIsNull(botMemberId))
            .thenReturn(Optional.of(botMember));

        // When
        pointService.givePoint(botMemberId, PointType.POST_CREATE);

        // Then
        verify(memberProfileRepository, never()).findByMemberIdForUpdate(botMemberId);
        verify(memberProfileRepository, never()).addPointAtomically(eq(botMemberId), anyLong());
        verify(pointHistoryRepository, never()).save(any());
    }

    @Test
    @DisplayName("오늘의 밸런스 참여 포인트는 3점 지급된다")
    void DAILY_VOTE는_3포인트() {
        assertDailyPointGiven(PointType.DAILY_VOTE, 3L);
    }

    @Test
    @DisplayName("오늘의 밸런스 승리 포인트는 5점 지급된다")
    void DAILY_WIN은_5포인트() {
        assertDailyPointGiven(PointType.DAILY_WIN, 5L);
    }

    @Test
    @DisplayName("오늘의 밸런스 무승부 포인트는 10점 지급된다")
    void DAILY_TIE는_10포인트() {
        assertDailyPointGiven(PointType.DAILY_TIE, 10L);
    }

    @Test
    @DisplayName("출석 포인트는 1점 지급된다")
    void 출석은_1포인트() {
        assertDailyPointGiven(PointType.ATTENDANCE, 1L);
    }

    @Test
    @DisplayName("출석 7일 보너스 포인트는 5점 지급된다")
    void 출석_7일_보너스는_5포인트() {
        assertDailyPointGiven(PointType.ATTENDANCE_WEEK, 5L);
    }

    @Test
    @DisplayName("출석 한 달 개근 포인트는 20점 지급된다")
    void 출석_한달_개근은_20포인트() {
        assertDailyPointGiven(PointType.ATTENDANCE_MONTH, 20L);
    }

    @Test
    @DisplayName("오늘의 밸런스 3일 연속 포인트는 5점 지급된다")
    void DAILY_STREAK_3은_5포인트() {
        assertDailyPointGiven(PointType.DAILY_STREAK_3, 5L);
    }

    @Test
    @DisplayName("오늘의 밸런스 7일 연속 포인트는 10점 지급된다")
    void DAILY_STREAK_7은_10포인트() {
        assertDailyPointGiven(PointType.DAILY_STREAK_7, 10L);
    }

    @Test
    @DisplayName("오늘의 밸런스 30일 연속 포인트는 30점 지급된다")
    void DAILY_STREAK_30은_30포인트() {
        assertDailyPointGiven(PointType.DAILY_STREAK_30, 30L);
    }

    @Test
    @DisplayName("주간 랭킹 1위 포인트는 100점 지급된다")
    void WEEKLY_RANK_1은_100포인트() {
        assertDailyPointGiven(PointType.WEEKLY_RANK_1, 100L);
    }

    @Test
    @DisplayName("주간 랭킹 2위 포인트는 50점 지급된다")
    void WEEKLY_RANK_2는_50포인트() {
        assertDailyPointGiven(PointType.WEEKLY_RANK_2, 50L);
    }

    @Test
    @DisplayName("주간 랭킹 3위 포인트는 30점 지급된다")
    void WEEKLY_RANK_3은_30포인트() {
        assertDailyPointGiven(PointType.WEEKLY_RANK_3, 30L);
    }

    @Test
    @DisplayName("주간 랭킹 포인트 유형의 설명 문구")
    void 주간랭킹_유형_설명() {
        Long memberId = 1L;
        Member member = Member.builder().id(memberId).build();
        List<PointHistory> histories = Arrays.asList(
            PointHistory.builder().id(1L).member(member).amount(100L).type(PointType.WEEKLY_RANK_1).build(),
            PointHistory.builder().id(2L).member(member).amount(50L).type(PointType.WEEKLY_RANK_2).build(),
            PointHistory.builder().id(3L).member(member).amount(30L).type(PointType.WEEKLY_RANK_3).build()
        );
        when(memberRepository.findByIdAndDeletedAtIsNull(memberId)).thenReturn(Optional.of(member));
        when(pointHistoryRepository.findByMemberIdOrderByCreatedAtDescIdDesc(memberId, PageRequest.of(0, 10)))
            .thenReturn(new SliceImpl<>(histories, PageRequest.of(0, 10), false));
        when(pointHistoryRepository.findByMemberId(memberId)).thenReturn(histories);

        List<PointHistoryResponse.PointHistoryItem> items =
            pointService.getPointHistory(memberId, PageRequest.of(0, 10)).pointHistory();

        assertThat(items.get(0).typeDescription()).isEqualTo("주간 랭킹 1위");
        assertThat(items.get(1).typeDescription()).isEqualTo("주간 랭킹 2위");
        assertThat(items.get(2).typeDescription()).isEqualTo("주간 랭킹 3위");
    }

    @Test
    @DisplayName("출석·연속 참여 포인트 유형의 설명 문구")
    void 출석_연속참여_유형_설명() {
        Long memberId = 1L;
        Member member = Member.builder().id(memberId).build();
        List<PointHistory> histories = Arrays.asList(
            PointHistory.builder().id(1L).member(member).amount(1L).type(PointType.ATTENDANCE).build(),
            PointHistory.builder().id(2L).member(member).amount(5L).type(PointType.ATTENDANCE_WEEK).build(),
            PointHistory.builder().id(3L).member(member).amount(20L).type(PointType.ATTENDANCE_MONTH).build(),
            PointHistory.builder().id(4L).member(member).amount(5L).type(PointType.DAILY_STREAK_3).build(),
            PointHistory.builder().id(5L).member(member).amount(10L).type(PointType.DAILY_STREAK_7).build(),
            PointHistory.builder().id(6L).member(member).amount(30L).type(PointType.DAILY_STREAK_30).build()
        );
        when(memberRepository.findByIdAndDeletedAtIsNull(memberId)).thenReturn(Optional.of(member));
        when(pointHistoryRepository.findByMemberIdOrderByCreatedAtDescIdDesc(memberId, PageRequest.of(0, 10)))
            .thenReturn(new SliceImpl<>(histories, PageRequest.of(0, 10), false));
        when(pointHistoryRepository.findByMemberId(memberId)).thenReturn(histories);

        List<PointHistoryResponse.PointHistoryItem> items =
            pointService.getPointHistory(memberId, PageRequest.of(0, 10)).pointHistory();

        assertThat(items.get(0).typeDescription()).isEqualTo("출석");
        assertThat(items.get(1).typeDescription()).isEqualTo("출석 7일 보너스");
        assertThat(items.get(2).typeDescription()).isEqualTo("출석 한 달 개근");
        assertThat(items.get(3).typeDescription()).isEqualTo("오늘의 밸런스 3일 연속");
        assertThat(items.get(4).typeDescription()).isEqualTo("오늘의 밸런스 7일 연속");
        assertThat(items.get(5).typeDescription()).isEqualTo("오늘의 밸런스 30일 연속");
    }

    private void assertDailyPointGiven(PointType type, long expectedAmount) {
        // Given
        Long memberId = 4L;
        Member member = Member.builder().id(memberId).isBot(false).build();
        MemberProfile profileBeforeUpdate = MemberProfile.builder().member(member).point(0L).build();
        MemberProfile profileAfterUpdate = MemberProfile.builder().member(member).point(expectedAmount).build();

        when(memberRepository.findByIdAndDeletedAtIsNull(memberId)).thenReturn(Optional.of(member));
        when(memberProfileRepository.findByMemberIdForUpdate(memberId)).thenReturn(Optional.of(profileBeforeUpdate));
        when(memberProfileRepository.findByMemberId(memberId)).thenReturn(Optional.of(profileAfterUpdate));

        // When
        pointService.givePoint(memberId, type);

        // Then
        verify(memberProfileRepository).addPointAtomically(memberId, expectedAmount);
        verify(pointHistoryRepository).save(argThat(history ->
            history.getAmount().equals(expectedAmount) &&
                history.getRemainingPoint().equals(expectedAmount) &&
                history.getType() == type
        ));
    }
}
