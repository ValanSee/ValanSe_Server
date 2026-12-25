package com.valanse.valanse.dto.Comment;

import com.valanse.valanse.domain.Comment;
import com.valanse.valanse.domain.CommentGroup;
import com.valanse.valanse.domain.Member;
import com.valanse.valanse.domain.Vote;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

class MyCommentResponseDtoTest {

    @Test
    @DisplayName("fromEntity - 작성자 없는 글(비회원/퍼지)이어도 NPE 없이 voteOwnerId 는 null")
    void fromEntity_voteWithoutMember_doesNotThrow() {
        Member commenter = Member.builder().id(1L).socialId("s").email("e@e.com").name("n").build();
        Vote vote = Vote.builder().id(10L).title("t").member(null).anonymousId("a").build();
        CommentGroup group = CommentGroup.builder().vote(vote).totalCommentCount(0).build();
        Comment comment = Comment.builder().member(commenter).commentGroup(group).content("c").build();

        assertThatCode(() -> MyCommentResponseDto.fromEntity(comment)).doesNotThrowAnyException();
        MyCommentResponseDto dto = MyCommentResponseDto.fromEntity(comment);
        assertThat(dto.getVoteOwnerId()).isNull();
        assertThat(dto.getVoteOwnerAnonymous()).isTrue();
        assertThat(dto.getVoteOwnerNickname()).isEqualTo("익명");
    }
}
