package com.valanse.valanse.service.VoteModerationService;

import com.valanse.valanse.common.api.ApiException;
import com.valanse.valanse.common.message.VoteErrorMessage;
import com.valanse.valanse.domain.Vote;
import com.valanse.valanse.repository.ReportRepository;
import com.valanse.valanse.repository.VoteRepository;
import com.valanse.valanse.service.DailyVoteService.DailyVoteLifecycleService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;

/**
 * 신고 누적에 따른 글 자동 숨김과 관리자 숨김 해제를 처리하는 서비스 코드입니다.
 */
@Service
@RequiredArgsConstructor
public class VoteModerationService {

    public static final int AUTO_HIDE_REPORTER_THRESHOLD = 3;

    private final ReportRepository reportRepository;
    private final VoteRepository voteRepository;
    private final DailyVoteLifecycleService dailyVoteLifecycleService;
    private final Clock clock;

    /**
     * 집계 대상 신고자가 기준 이상이면 글을 숨기고, 오늘의 밸런스였다면 삭제와 같은 방식으로 교체합니다.
     * 호출자는 글 행을 비관적 락으로 잡은 상태여야 합니다.
     */
    @Transactional
    public void hideIfReportThresholdReached(Vote lockedVote) {
        if (lockedVote.getHiddenAt() != null) {
            return;
        }
        if (reportRepository.countAutoHideEligibleVoteReports(lockedVote.getId()) < AUTO_HIDE_REPORTER_THRESHOLD) {
            return;
        }
        lockedVote.hide(LocalDateTime.now(clock));
        voteRepository.saveAndFlush(lockedVote);
        dailyVoteLifecycleService.onVoteHidden(lockedVote.getId());
    }

    /**
     * 숨김을 풀고 기존 신고를 집계에서 제외해, 다시 숨기려면 새 신고자 3명이 필요하게 합니다.
     */
    @Transactional
    public void unhide(Long voteId) {
        Vote vote = voteRepository.findById(voteId)
                .orElseThrow(() -> new ApiException(VoteErrorMessage.VOTE_DETAIL_NOT_FOUND.message(), HttpStatus.NOT_FOUND));
        if (vote.getHiddenAt() == null) {
            return;
        }
        vote.unhide();
        voteRepository.saveAndFlush(vote);
        reportRepository.resetAutoHideEligibility(voteId);
    }
}
