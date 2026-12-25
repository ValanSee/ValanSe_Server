package com.valanse.valanse.service.VoteModerationService;

import com.valanse.valanse.domain.DailyVote;
import com.valanse.valanse.domain.Member;
import com.valanse.valanse.domain.Report;
import com.valanse.valanse.domain.Vote;
import com.valanse.valanse.domain.VoteOption;
import com.valanse.valanse.domain.enums.DailyVoteSource;
import com.valanse.valanse.domain.enums.PinType;
import com.valanse.valanse.domain.enums.ReportReason;
import com.valanse.valanse.domain.enums.ReportType;
import com.valanse.valanse.domain.enums.Role;
import com.valanse.valanse.domain.enums.SocialType;
import com.valanse.valanse.domain.enums.VoteCategory;
import com.valanse.valanse.domain.enums.VoteLabel;
import com.valanse.valanse.dto.Report.ReportDetailResponse;
import com.valanse.valanse.repository.DailyVoteRepository;
import com.valanse.valanse.repository.MemberRepository;
import com.valanse.valanse.repository.ReportRepository;
import com.valanse.valanse.repository.VoteRepository;
import com.valanse.valanse.service.ReportService.ReportService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 서로 다른 신고자 3명 자동 숨김과 관리자 숨김 해제를 H2 로 검증합니다. 시계는 2026-11-26 10:00 KST 로 고정합니다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class VoteAutoHideIntegrationTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 26);

    @TestConfiguration
    static class FixedClockConfig {
        @Bean
        @Primary
        Clock fixedClock() {
            return Clock.fixed(Instant.parse("2026-11-26T01:00:00Z"), ZoneId.of("Asia/Seoul"));
        }
    }

    @Autowired private ReportService reportService;
    @Autowired private ReportRepository reportRepository;
    @Autowired private MemberRepository memberRepository;
    @Autowired private VoteRepository voteRepository;
    @Autowired private DailyVoteRepository dailyVoteRepository;
    @Autowired private EntityManager entityManager;
    @Autowired private MockMvc mockMvc;

    @Test
    @DisplayName("서로 다른 회원 3명이 신고하면 글이 숨겨진다")
    void threeDistinctReportersHideVote() {
        Vote vote = saveVote("hide-me");
        reportBy(3, vote);
        assertThat(reload(vote).getHiddenAt()).isNotNull();
    }

    @Test
    @DisplayName("2명만 신고하면 숨겨지지 않는다")
    void twoReportersDoNotHide() {
        Vote vote = saveVote("not-yet");
        reportBy(2, vote);
        assertThat(reload(vote).getHiddenAt()).isNull();
    }

    @Test
    @DisplayName("비회원 글도 3명이면 숨겨진다")
    void anonymousVoteHiddenAtThreeToo() {
        Vote vote = Vote.builder().member(null).anonymousId("11111111-1111-1111-1111-111111111111")
                .title("anon").content("c").category(VoteCategory.ALL)
                .totalVoteCount(0).reactivityScore(0).pinType(PinType.NONE).build();
        vote.addVoteOption(VoteOption.builder().content("A").label(VoteLabel.A).voteCount(0).build());
        vote.addVoteOption(VoteOption.builder().content("B").label(VoteLabel.B).voteCount(0).build());
        vote = voteRepository.saveAndFlush(vote);

        reportBy(2, vote);
        assertThat(reload(vote).getHiddenAt()).isNull();
        reportBy(1, vote);
        assertThat(reload(vote).getHiddenAt()).isNotNull();
    }

    @Test
    @DisplayName("배포 이전 신고(countsTowardAutoHide=false)는 세지 않는다")
    void preDeployReportsDoNotCount() {
        Vote vote = saveVote("old-reports");
        for (int i = 0; i < 2; i++) {
            reportRepository.saveAndFlush(Report.builder().member(saveMember()).reportType(ReportType.VOTE)
                    .targetId(vote.getId()).reason(ReportReason.ETC).countsTowardAutoHide(false).build());
        }
        reportBy(1, vote);
        assertThat(reload(vote).getHiddenAt()).isNull();
        reportBy(2, vote);
        assertThat(reload(vote).getHiddenAt()).isNotNull();
    }

    @Test
    @DisplayName("숨김 해제 후에는 새 신고자 3명이 있어야 다시 숨겨진다")
    @WithMockUser(roles = "ADMIN")
    void unhideResetsReporterCount() {
        Vote vote = saveVote("unhide-reset");
        reportBy(3, vote);
        assertThat(reload(vote).getHiddenAt()).isNotNull();

        moderation().unhide(vote.getId());
        assertThat(reload(vote).getHiddenAt()).isNull();

        reportBy(1, vote);
        assertThat(reload(vote).getHiddenAt()).isNull();
        reportBy(2, vote);
        assertThat(reload(vote).getHiddenAt()).isNotNull();
    }

    @Test
    @DisplayName("숨겨지지 않은 글을 unhide 해도 기존 신고 집계는 그대로다")
    @WithMockUser(roles = "ADMIN")
    void unhideOfVisibleVoteKeepsReportCount() {
        Vote vote = saveVote("unhide-noop");
        reportBy(2, vote);

        moderation().unhide(vote.getId());

        reportBy(1, vote);
        assertThat(reload(vote).getHiddenAt()).isNotNull();
    }

    @Test
    @DisplayName("오늘의 밸런스 글이 숨겨지면 삭제와 같이 교체된다")
    void hiddenDailyVoteIsReplaced() {
        Vote today = saveVote("오늘 게임");
        Vote replacement = saveVote("교체될 게임");
        DailyVote row = DailyVote.builder().voteDate(TODAY).build();
        row.assign(today, DailyVoteSource.RESERVED);
        dailyVoteRepository.saveAndFlush(row);

        reportBy(3, today);

        DailyVote after = dailyVoteRepository.findById(TODAY).orElseThrow();
        assertThat(after.getVoteId()).isEqualTo(replacement.getId());
        assertThat(after.getSource()).isEqualTo(DailyVoteSource.AUTO);
    }

    @Test
    @DisplayName("관리자 unhide 엔드포인트는 200, 일반 회원은 403")
    void adminUnhideEndpoint() throws Exception {
        Vote vote = saveVote("endpoint");
        reportBy(3, vote);
        entityManager.flush();

        mockMvc.perform(patch("/admin/votes/{id}/unhide", vote.getId())
                        .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors
                                .user("u").roles("USER")))
                .andExpect(status().isForbidden());
        assertThat(reload(vote).getHiddenAt()).isNotNull();

        mockMvc.perform(patch("/admin/votes/{id}/unhide", vote.getId())
                        .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors
                                .user("a").roles("ADMIN")))
                .andExpect(status().isOk());
        assertThat(reload(vote).getHiddenAt()).isNull();
    }

    @Test
    @DisplayName("CMS 신고 상세에서 숨김 시각을 확인할 수 있다")
    void reportedVoteResponseShowsHiddenAt() {
        Member admin = memberRepository.saveAndFlush(Member.builder().socialId("adm-" + System.nanoTime())
                .nickname("adm").role(Role.ADMIN).socialType(SocialType.KAKAO).build());
        Vote vote = saveVote("detail");
        reportBy(3, vote);

        ReportDetailResponse detail = reportService.getReportDetail(admin, ReportType.VOTE, vote.getId());
        assertThat(detail.getVote().getHiddenAt()).isNotNull();
    }

    @Autowired private VoteModerationService moderationService;

    private VoteModerationService moderation() {
        return moderationService;
    }

    private void reportBy(int count, Vote vote) {
        for (int i = 0; i < count; i++) {
            reportService.report(saveMember(), vote.getId(), ReportType.VOTE, ReportReason.ETC, null);
        }
    }

    private Vote reload(Vote vote) {
        entityManager.flush();
        entityManager.clear();
        return voteRepository.findById(vote.getId()).orElseThrow();
    }

    private Member saveMember() {
        String id = "vah-" + System.nanoTime();
        return memberRepository.saveAndFlush(Member.builder().socialId(id).email(id + "@example.com").name(id)
                .nickname(id).role(Role.USER).socialType(SocialType.KAKAO).build());
    }

    private Vote saveVote(String title) {
        Vote vote = Vote.builder().member(saveMember()).title(title).content("c").category(VoteCategory.ALL)
                .totalVoteCount(0).reactivityScore(0).pinType(PinType.NONE).build();
        vote.addVoteOption(VoteOption.builder().content("A").label(VoteLabel.A).voteCount(0).build());
        vote.addVoteOption(VoteOption.builder().content("B").label(VoteLabel.B).voteCount(0).build());
        return voteRepository.saveAndFlush(vote);
    }
}
