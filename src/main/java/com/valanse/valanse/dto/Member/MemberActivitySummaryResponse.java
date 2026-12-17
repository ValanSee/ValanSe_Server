package com.valanse.valanse.dto.Member;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 마이 화면 상단에 노출할 내 게임 / 투표한 게임 / 작성한 댓글 개수를 담는 응답 DTO 코드입니다.
 * 활동이 전혀 없는 항목은 null이 아니라 0으로 채워집니다.
 */
public record MemberActivitySummaryResponse(
        @Schema(description = "내가 만든 밸런스게임 개수 (소프트 삭제 제외)", example = "12")
        int createdVoteCount,
        @Schema(description = "내가 투표한 밸런스게임 개수 (게임당 1건, 차단한 작성자의 게임 제외, 소프트 삭제 제외)", example = "34")
        int votedVoteCount,
        @Schema(description = "내가 쓴 댓글(대댓글 포함) 개수 (소프트 삭제된 댓글·삭제된 게임의 댓글 제외)", example = "56")
        int commentCount
) {
}
