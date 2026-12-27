package com.valanse.valanse.service.ReportService;

import com.valanse.valanse.common.api.ApiException;
import com.valanse.valanse.common.message.ReportErrorMessage;
import com.valanse.valanse.common.message.VoteErrorMessage;
import com.valanse.valanse.domain.Comment;
import com.valanse.valanse.domain.Member;
import com.valanse.valanse.domain.Report;
import com.valanse.valanse.domain.Vote;
import com.valanse.valanse.domain.enums.ReportReason;
import com.valanse.valanse.domain.enums.ReportType;
import com.valanse.valanse.domain.enums.Role;
import com.valanse.valanse.domain.enums.VoteCategory;
import com.valanse.valanse.dto.Report.ReportDetailResponse;
import com.valanse.valanse.repository.CommentRepository;
import com.valanse.valanse.repository.ReportRepository;
import com.valanse.valanse.repository.VoteRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ReportServiceImplTest {

    @InjectMocks private ReportServiceImpl reportService;

    @Mock private ReportRepository reportRepository;
    @Mock private VoteRepository voteRepository;
    @Mock private com.valanse.valanse.service.VoteModerationService.VoteModerationService voteModerationService;
    @Mock private CommentRepository commentRepository;

    // ──────────────────────────────────────────────
    // 정상 신고
    // ──────────────────────────────────────────────

    @Test
    @DisplayName("타인의 댓글을 신고하면 Report가 저장된다")
    void 댓글_신고_성공() {
        Member reporter = Member.builder().id(1L).build();
        Member writer = Member.builder().id(2L).build();
        Comment comment = Comment.builder().member(writer).build();

        when(commentRepository.findById(any())).thenReturn(Optional.of(comment));
        when(reportRepository.existsByMemberAndReportTypeAndTargetId(any(), any(), any())).thenReturn(false);

        reportService.report(reporter, 1L, ReportType.COMMENT);

        ArgumentCaptor<Report> captor = ArgumentCaptor.forClass(Report.class);
        verify(reportRepository).save(captor.capture());
        assertThat(captor.getValue().getMember()).isEqualTo(reporter);
    }

    @Test
    @DisplayName("타인의 투표를 신고하면 Report가 저장된다")
    void 게임_신고_성공() {
        Member reporter = Member.builder().id(1L).build();
        Member writer = Member.builder().id(2L).build();
        Vote vote = Vote.builder().member(writer).build();

        when(voteRepository.findByIdForUpdate(any())).thenReturn(Optional.of(vote));
        when(reportRepository.existsByMemberAndReportTypeAndTargetId(any(), any(), any())).thenReturn(false);

        reportService.report(reporter, 1L, ReportType.VOTE);

        ArgumentCaptor<Report> captor = ArgumentCaptor.forClass(Report.class);
        verify(reportRepository).save(captor.capture());
        assertThat(captor.getValue().getMember()).isEqualTo(reporter);
    }

    @Test
    @DisplayName("신고 사유와 내용을 함께 저장한다")
    void 신고_사유_내용_저장() {
        Member reporter = Member.builder().id(1L).build();
        Member writer = Member.builder().id(2L).build();
        Vote vote = Vote.builder().member(writer).build();

        when(voteRepository.findByIdForUpdate(any())).thenReturn(Optional.of(vote));
        when(reportRepository.existsByMemberAndReportTypeAndTargetId(any(), any(), any())).thenReturn(false);

        reportService.report(reporter, 1L, ReportType.VOTE, ReportReason.COMMERCIAL_OR_PROMOTIONAL, "반복 광고성 게시물입니다.");

        ArgumentCaptor<Report> captor = ArgumentCaptor.forClass(Report.class);
        verify(reportRepository).save(captor.capture());
        assertThat(captor.getValue().getReason()).isEqualTo(ReportReason.COMMERCIAL_OR_PROMOTIONAL);
        assertThat(captor.getValue().getContent()).isEqualTo("반복 광고성 게시물입니다.");
    }

    @Test
    @DisplayName("신고 사유가 없으면 예외가 발생한다")
    void 신고_사유_검증() {
        Member reporter = Member.builder().id(1L).build();

        ApiException ex = assertThrows(ApiException.class,
                () -> reportService.report(reporter, 1L, ReportType.VOTE, null, "내용"));

        assertThat(ex.getMessage()).isEqualTo(ReportErrorMessage.REPORT_REASON_REQUIRED.message());
        verify(reportRepository, never()).save(any());
        verify(voteRepository, never()).findByIdForUpdate(any());
        verify(commentRepository, never()).findById(any());
    }

    @Test
    @DisplayName("신고 대상 유형이 없으면 예외가 발생한다")
    void 신고_대상_유형_검증() {
        Member reporter = Member.builder().id(1L).build();

        ApiException ex = assertThrows(ApiException.class,
                () -> reportService.report(reporter, 1L, null, ReportReason.SPAM, "내용"));

        assertThat(ex.getMessage()).isEqualTo(ReportErrorMessage.REPORT_TYPE_REQUIRED.message());
        verify(reportRepository, never()).save(any());
        verify(voteRepository, never()).findByIdForUpdate(any());
        verify(commentRepository, never()).findById(any());
    }

    @Test
    @DisplayName("신고 상세 내용은 비어 있어도 저장할 수 있다")
    void 신고_내용_선택값() {
        Member reporter = Member.builder().id(1L).build();
        Member writer = Member.builder().id(2L).build();
        Vote vote = Vote.builder().member(writer).build();

        when(voteRepository.findByIdForUpdate(any())).thenReturn(Optional.of(vote));
        when(reportRepository.existsByMemberAndReportTypeAndTargetId(any(), any(), any())).thenReturn(false);

        reportService.report(reporter, 1L, ReportType.VOTE, ReportReason.FLOODING_POLITICS_OR_OTHER, "");

        ArgumentCaptor<Report> captor = ArgumentCaptor.forClass(Report.class);
        verify(reportRepository).save(captor.capture());
        assertThat(captor.getValue().getContent()).isNull();
    }

    // ──────────────────────────────────────────────
    @Test
    @DisplayName("신고 상세 내용이 1,000자를 초과하면 예외가 발생한다")
    void 신고_내용_길이_검증() {
        Member reporter = Member.builder().id(1L).build();

        ApiException ex = assertThrows(ApiException.class,
                () -> reportService.report(
                        reporter,
                        1L,
                        ReportType.VOTE,
                        ReportReason.SPAM,
                        "a".repeat(1001)));

        assertThat(ex.getMessage()).isEqualTo(ReportErrorMessage.REPORT_CONTENT_TOO_LONG.message());
        verify(reportRepository, never()).save(any());
        verify(voteRepository, never()).findByIdForUpdate(any());
        verify(commentRepository, never()).findById(any());
    }

    // 자기 자신 신고 불가
    // ──────────────────────────────────────────────

    @Test
    @DisplayName("본인 댓글은 신고할 수 없다")
    void 본인_댓글_신고_불가() {
        Member writer = Member.builder().id(2L).build();
        Comment comment = Comment.builder().member(writer).build();

        when(commentRepository.findById(any())).thenReturn(Optional.of(comment));

        ApiException ex = assertThrows(ApiException.class,
                () -> reportService.report(writer, 1L, ReportType.COMMENT));
        assertThat(ex.getMessage()).isEqualTo(ReportErrorMessage.OWN_COMMENT_REPORT_NOT_ALLOWED.message());
    }

    @Test
    @DisplayName("본인 투표는 신고할 수 없다")
    void 본인_게임_신고_불가() {
        Member writer = Member.builder().id(2L).build();
        Vote vote = Vote.builder().member(writer).build();

        when(voteRepository.findByIdForUpdate(any())).thenReturn(Optional.of(vote));

        ApiException ex = assertThrows(ApiException.class,
                () -> reportService.report(writer, 1L, ReportType.VOTE));
        assertThat(ex.getMessage()).isEqualTo(ReportErrorMessage.OWN_VOTE_REPORT_NOT_ALLOWED.message());
    }

    // ──────────────────────────────────────────────
    // 중복 신고 방지
    // ──────────────────────────────────────────────

    @Test
    @DisplayName("같은 댓글을 두 번 신고하면 예외가 발생한다")
    void 중복_신고_불가() {
        Member reporter = Member.builder().id(1L).build();
        Member writer = Member.builder().id(2L).build();
        Comment comment = Comment.builder().member(writer).build();

        when(commentRepository.findById(any())).thenReturn(Optional.of(comment));
        when(reportRepository.existsByMemberAndReportTypeAndTargetId(any(), any(), any())).thenReturn(true);

        ApiException ex = assertThrows(ApiException.class,
                () -> reportService.report(reporter, 1L, ReportType.COMMENT));
        assertThat(ex.getMessage()).isEqualTo(ReportErrorMessage.ALREADY_REPORTED.message());
    }

    @Test
    @DisplayName("같은 투표를 두 번 신고하면 예외가 발생한다")
    void 중복_게임_신고_불가() {
        Member reporter = Member.builder().id(1L).build();
        Member writer = Member.builder().id(2L).build();
        Vote vote = Vote.builder().member(writer).build();

        when(voteRepository.findByIdForUpdate(any())).thenReturn(Optional.of(vote));
        when(reportRepository.existsByMemberAndReportTypeAndTargetId(any(), any(), any())).thenReturn(true);

        ApiException ex = assertThrows(ApiException.class,
                () -> reportService.report(reporter, 1L, ReportType.VOTE));
        assertThat(ex.getMessage()).isEqualTo(ReportErrorMessage.ALREADY_REPORTED.message());
    }

    // ──────────────────────────────────────────────
    @Test
    @DisplayName("신고 저장 중 unique 제약 충돌이 발생하면 중복 신고 예외로 변환한다")
    void 신고_unique제약충돌_중복신고예외() {
        Member reporter = Member.builder().id(1L).build();
        Member writer = Member.builder().id(2L).build();
        Vote vote = Vote.builder().member(writer).build();

        when(voteRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(vote));
        when(reportRepository.existsByMemberAndReportTypeAndTargetId(reporter, ReportType.VOTE, 1L))
                .thenReturn(false);
        when(reportRepository.save(any(Report.class)))
                .thenThrow(new DataIntegrityViolationException("duplicate"));

        ApiException ex = assertThrows(ApiException.class,
                () -> reportService.report(reporter, 1L, ReportType.VOTE));

        assertThat(ex.getMessage()).isEqualTo(ReportErrorMessage.ALREADY_REPORTED.message());
    }

    @Test
    @DisplayName("관리자는 대상의 개별 신고 상세를 조회한다")
    void 관리자_신고_상세_조회() {
        Member admin = Member.builder().id(1L).role(Role.ADMIN).build();
        Member reporter = Member.builder().id(2L).nickname("신고자").build();
        Vote vote = mock(Vote.class);
        Report report = Report.builder()
                .member(reporter)
                .reportType(ReportType.VOTE)
                .targetId(10L)
                .reason(ReportReason.SPAM)
                .content("신고 내용")
                .build();

        when(vote.getId()).thenReturn(10L);
        when(vote.getCategory()).thenReturn(VoteCategory.ETC);
        when(vote.getCreatedAt()).thenReturn(LocalDateTime.of(2026, 7, 6, 12, 0));
        when(vote.getTotalVoteCount()).thenReturn(0);
        when(voteRepository.findByIdAndDeletedAtIsNull(10L)).thenReturn(Optional.of(vote));
        when(reportRepository.findDetailsByTarget(ReportType.VOTE, 10L)).thenReturn(List.of(report));

        ReportDetailResponse response = reportService.getReportDetail(admin, ReportType.VOTE, 10L);

        assertThat(response.getTargetId()).isEqualTo(10L);
        assertThat(response.getReportCount()).isEqualTo(1);
        assertThat(response.getReports().get(0).getReporterNickname()).isEqualTo("신고자");
        assertThat(response.getReports().get(0).getReason()).isEqualTo(ReportReason.SPAM);
        assertThat(response.getReports().get(0).getContent()).isEqualTo("신고 내용");
    }

    // 존재하지 않는 대상 신고
    // ──────────────────────────────────────────────

    @Test
    @DisplayName("존재하지 않는 댓글을 신고하면 예외가 발생한다")
    void 존재하지않는_댓글_신고() {
        Member reporter = Member.builder().id(1L).build();
        when(commentRepository.findById(any())).thenReturn(Optional.empty());

        ApiException ex = assertThrows(ApiException.class, () -> reportService.report(reporter, 999L, ReportType.COMMENT));
        assertThat(ex.getMessage()).isEqualTo(ReportErrorMessage.COMMENT_NOT_FOUND.message());
        verify(reportRepository, never()).save(any());
    }

    @Test
    @DisplayName("존재하지 않는 투표를 신고하면 예외가 발생한다")
    void 존재하지않는_투표_신고() {
        Member reporter = Member.builder().id(1L).build();
        when(voteRepository.findByIdForUpdate(any())).thenReturn(Optional.empty());

        ApiException ex = assertThrows(ApiException.class, () -> reportService.report(reporter, 999L, ReportType.VOTE));
        assertThat(ex.getMessage()).isEqualTo(VoteErrorMessage.VOTE_DETAIL_NOT_FOUND.message());
        verify(reportRepository, never()).save(any());
    }
}
