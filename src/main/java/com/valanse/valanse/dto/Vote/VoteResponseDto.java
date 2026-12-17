package com.valanse.valanse.dto.Vote;

import lombok.AllArgsConstructor;
import lombok.Getter;

import com.valanse.valanse.domain.Member;
import com.valanse.valanse.domain.Vote;
import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.Collectors;

@Getter
/**
 * VoteResponseDto API 응답 또는 계층 간 전달 값을 담는 DTO 코드입니다.
 */
public class VoteResponseDto {
    private Long voteId;
    private String title;
    private String content; // 투표 상세 내용
    private String category;
    private int totalVoteCount;
    private LocalDateTime createdAt;
    private String creatorTitle;
    // SPEC-MEMBER-387 (REQ-007): mine/voted 응답에만 채워지는 작성자 닉네임. mine/created를 포함한
    // 다른 모든 경로에서는 항상 null이며(기존 필드는 전혀 바뀌지 않음), 탈퇴·퍼지된 작성자는
    // VoteDetailResponse.creatorNickname과 동일하게 Member.WITHDRAWN_NICKNAME으로 익명화된다.
    private String creatorNickname;
    private Boolean isBot;
    private List<OptionDto> options;

    /**
     * VoteResponseDto 의존성을 주입하거나 객체를 초기화하는 생성자입니다.
     */
    public VoteResponseDto(Vote vote) {
        this(vote, null, null);
    }

    /**
     * VoteResponseDto 의존성을 주입하거나 객체를 초기화하는 생성자입니다.
     */
    public VoteResponseDto(Vote vote, String creatorTitle) {
        this(vote, creatorTitle, null);
    }

    /**
     * VoteResponseDto 의존성을 주입하거나 객체를 초기화하는 생성자입니다.
     * creatorNickname은 mine/voted 응답에서만 채워 넘기고, 그 외에는 null을 넘긴다 (REQ-007, AC-387-011).
     */
    public VoteResponseDto(Vote vote, String creatorTitle, String creatorNickname) {
        this.voteId = vote.getId();
        this.title = vote.getTitle();
        this.content = vote.getContent(); // content 필드 추가
        this.category = vote.getCategory().name(); // enum to string
        this.totalVoteCount = vote.getTotalVoteCount();
        this.createdAt = vote.getCreatedAt();
        this.creatorTitle = creatorTitle;
        this.creatorNickname = creatorNickname;
        Member author = Member.visibleAuthorOrNull(vote.getMember());
        this.isBot = author != null && author.isBot();
        this.options = vote.getVoteOptions()
                .stream()
                .map(option -> new OptionDto(option.getContent(), option.getImageUrl()))
                .collect(Collectors.toList());
    }

    @Getter
    @AllArgsConstructor
    public static class OptionDto {
        private String content;
        private String imageUrl;
    }
}
