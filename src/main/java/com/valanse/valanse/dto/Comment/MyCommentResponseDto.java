package com.valanse.valanse.dto.Comment;
// com.valanse.valanse.dto.Comment.MyCommentResponseDto.java

import lombok.Builder;
import lombok.Getter;
import com.valanse.valanse.domain.Comment;
import com.valanse.valanse.domain.Member;
import com.valanse.valanse.domain.Vote;
import com.querydsl.core.annotations.QueryProjection;

import java.time.LocalDateTime;

@Getter
@Builder
/**
 * MyCommentResponseDto API 응답 또는 계층 간 전달 값을 담는 DTO 코드입니다.
 */
public class MyCommentResponseDto {

    private Long id;
    private String title;
    private String content;
    private Long memberId;
    private String memberName;
    private Boolean isBot;
    private boolean isReply;
    private LocalDateTime createdAt;
    private LocalDateTime voteCreatedAt;    // 투표 생성 시간 추가
    private Long voteOwnerId;
    private String voteOwnerNickname;     // 추가
    private String voteTitle;         // 추가
    private String voteOptionLabel;   // 추가
    private Boolean voteOwnerAnonymous; // 투표 작성자가 비회원(claim 전)인지 여부

    /**
     * MyCommentResponseDto 의존성을 주입하거나 객체를 초기화하는 생성자입니다.
     */
    @QueryProjection
    public MyCommentResponseDto(Long id, String title, String content, Long memberId, String memberName,
                                Boolean isBot, Boolean isReply, LocalDateTime createdAt, LocalDateTime voteCreatedAt,
                                Long voteOwnerId, String voteOwnerNickname, String voteTitle,
                                String voteOptionLabel, Boolean voteOwnerAnonymous) {
        this.id = id;
        this.title = title;
        this.content = content;
        this.memberId = memberId;
        this.memberName = memberName;
        this.isBot = isBot != null && isBot;
        this.isReply = Boolean.TRUE.equals(isReply);
        this.createdAt = createdAt;
        this.voteCreatedAt = voteCreatedAt;
        this.voteOwnerId = voteOwnerId;
        // 투표 작성자가 탈퇴(soft delete)했거나 퍼지돼 조인되지 않으면(voteOwnerId null) 공용 익명 닉네임을 적용한다.
        // 비회원 글(claim 전)이면 "익명", 그 외 작성자 없음은 "탈퇴한 사용자".
        this.voteOwnerAnonymous = Boolean.TRUE.equals(voteOwnerAnonymous);
        if (this.voteOwnerAnonymous) {
            this.voteOwnerNickname = Vote.ANONYMOUS_NICKNAME;
        } else {
            this.voteOwnerNickname = voteOwnerId != null ? voteOwnerNickname : Member.WITHDRAWN_NICKNAME;
        }
        this.voteTitle = voteTitle;
        this.voteOptionLabel = voteOptionLabel;
    }

    /**
     * MyCommentResponseDto의 fromEntity 기능을 수행하는 메서드입니다.
     */
    public static MyCommentResponseDto fromEntity(Comment comment) {
        // 비회원 글·퍼지된 글은 작성자(member)가 없으므로 null 안전하게 다룬다.
        Member voteOwner = comment.getCommentGroup().getVote().getMember();
        return MyCommentResponseDto.builder()
                .id(comment.getId())
                .title(comment.getTitle())
                .content(comment.getContent())
                .memberId(comment.getMember().getId())
                .memberName(comment.getMember().getName())
                .isBot(comment.getMember().isBot())
                .isReply(comment.getParent() != null)
                .createdAt(comment.getCreatedAt())  // 댓글 생성 시간
                .voteCreatedAt(comment.getCommentGroup().getVote().getCreatedAt())  // 투표 생성 시간
                .voteOwnerId(voteOwner != null ? voteOwner.getId() : null)
                .voteOwnerNickname(
                        voteOwner != null && voteOwner.getProfile() != null
                                ? voteOwner.getProfile().getNickname()
                                : null
                )
                .voteTitle(comment.getCommentGroup().getVote().getTitle())
                .voteOptionLabel(
                        comment.getVoteOption() != null
                                ? comment.getVoteOption().getLabel().name()
                                : null
                )
                .voteOwnerAnonymous(comment.getCommentGroup().getVote().isAnonymousAuthored())
                .build();
    }
}





