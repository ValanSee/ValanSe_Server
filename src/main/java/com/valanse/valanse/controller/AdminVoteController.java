package com.valanse.valanse.controller;

import com.valanse.valanse.service.VoteModerationService.VoteModerationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * CMS 에서 신고 누적으로 숨겨진 글의 숨김을 해제하는 관리자 전용 컨트롤러 코드입니다.
 */
@Tag(name = "관리자 투표 API", description = "관리자 전용 투표 숨김 해제 API")
@RestController
@RequestMapping("/admin/votes")
@RequiredArgsConstructor
public class AdminVoteController {

    private final VoteModerationService voteModerationService;

    @Operation(summary = "글 숨김 해제", description = "신고 누적으로 숨겨진 글을 다시 노출합니다. 기존 신고는 집계에서 제외됩니다.")
    @PatchMapping("/{voteId}/unhide")
    public ResponseEntity<Void> unhide(@PathVariable Long voteId) {
        voteModerationService.unhide(voteId);
        return ResponseEntity.ok().build();
    }
}
