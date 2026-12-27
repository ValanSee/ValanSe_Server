package com.valanse.valanse.dto.Vote;

import com.valanse.valanse.domain.enums.VoteCategory;
import lombok.Builder;
import lombok.Getter;

import java.time.LocalDateTime;
import java.util.List;

@Getter
@Builder
/**
 * VoteDetailResponse API 응답 또는 계층 간 전달 값을 담는 DTO 코드입니다.
 */
public class VoteDetailResponse {
    private Long voteId;
    private Long authorId; // 작성자 회원 id (차단하기용). 퍼지된 작성자면 null
    private String title;
    private String content; // 투표 상세 내용
    private VoteCategory category;
    private Integer totalVoteCount;
    private String creatorNickname; // 생성자의 닉네임을 원한다고 가정
    private Boolean isBot;
    private Boolean anonymous; // 비회원(claim 전) 글 여부
    private Boolean isMine; // 현재 요청자가 작성자인지 (JSON 키 isMine 유지를 위해 래퍼 Boolean)
    private String creatorTitle;
    private LocalDateTime createdAt;
    private List<VoteOptionDto> options; // 투표 옵션을 위한 DTO
    // --- 추가될 필드 ---
    private Boolean hasVoted; // 사용자가 이 투표에 투표했는지 여부
    private String votedOptionLabel; // 사용자가 투표한 선택지의 라벨 (예: "A", "B")
    // --- 추가될 필드 끝 ---

    @Getter
    @Builder
    public static class VoteOptionDto {
        private Long optionId;
        private String content;
        private String imageUrl;
        private Integer voteCount;
        private String label;
    }
}
