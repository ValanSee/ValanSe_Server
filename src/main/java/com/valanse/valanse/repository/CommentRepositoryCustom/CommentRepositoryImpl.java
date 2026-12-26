package com.valanse.valanse.repository.CommentRepositoryCustom;

//import com.querydsl.core.types.dsl.CaseBuilder;
//import static com.querydsl.core.types.dsl.Expressions.constant;
import com.querydsl.core.BooleanBuilder;
import com.querydsl.core.types.dsl.BooleanExpression;
import com.querydsl.core.types.dsl.Expressions;
import com.querydsl.core.types.dsl.NumberTemplate;
import com.querydsl.jpa.impl.JPAQueryFactory;
import com.valanse.valanse.domain.*;
import com.valanse.valanse.domain.enums.Role;
import com.valanse.valanse.domain.mapping.QMemberVoteOption;
import com.valanse.valanse.dto.Comment.CommentReplyResponseDto;
import com.valanse.valanse.dto.Comment.CommentResponseDto;
import com.valanse.valanse.dto.Comment.MyCommentResponseDto;
import com.valanse.valanse.dto.Comment.AdminCommentResponseDto;
import com.valanse.valanse.dto.Comment.QAdminCommentResponseDto;
import com.valanse.valanse.dto.Comment.QCommentReplyResponseDto;
import com.valanse.valanse.dto.Comment.QCommentResponseDto;
import com.valanse.valanse.dto.Comment.QMyCommentResponseDto;
import com.valanse.valanse.repository.BlockedAuthorPredicates;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.domain.SliceImpl;
import org.springframework.stereotype.Repository;
import java.util.List;
import java.util.Optional;

@Repository
@RequiredArgsConstructor
/**
 * CommentRepositoryImpl의 커스텀 조회 로직을 QueryDSL로 구현하는 레포지토리 코드입니다.
 */
public class CommentRepositoryImpl implements CommentRepositoryCustom {

    private final JPAQueryFactory queryFactory;

    /**
     * CommentsByVoteIdSlice 조건에 맞는 데이터를 찾는 메서드입니다.
     */
    @Override
    public Slice<CommentResponseDto> findCommentsByVoteIdSlice(Long voteId, String sort, Pageable pageable, Long loginId,boolean isAdmin) {
        QComment comment = QComment.comment;
        QMember member = QMember.member;
        QVote vote = QVote.vote;
        QMemberVoteOption mvo = QMemberVoteOption.memberVoteOption;
        QVoteOption voteOption = QVoteOption.voteOption;
        QMemberProfile profile = QMemberProfile.memberProfile;
        QMemberProfileTitle memberProfileTitle = QMemberProfileTitle.memberProfileTitle;
        QTitle title = QTitle.title;

        NumberTemplate<Long> totalHoursAgo = Expressions.numberTemplate(
                Long.class,
                "timestampdiff(hour, {0}, current_timestamp)",
                comment.createdAt
        );

        NumberTemplate<Long> daysAgo = Expressions.numberTemplate(
                Long.class,
                "floor(timestampdiff(hour, {0}, current_timestamp) / 24)",
                comment.createdAt
        );

        NumberTemplate<Long> hoursAgo = Expressions.numberTemplate(
                Long.class,
                "mod(timestampdiff(hour, {0}, current_timestamp), 24)",
                comment.createdAt
        );

        BooleanExpression canDelete = Expressions.asBoolean(false);
        if (loginId != null) {
            canDelete = isAdmin
                    ? Expressions.asBoolean(true)  // 관리자면 무조건 true
                    : comment.member.id.eq(loginId);

        }


        List<CommentResponseDto> result = queryFactory
                .select(new QCommentResponseDto(
                        comment.id,
                        vote.id,
                        member.id,
                        profile.nickname,
                        member.isBot,
                        title.name,
                        comment.createdAt,
                        vote.createdAt,
                        comment.content,
                        comment.likeCount,
                        comment.replyCount,
                        comment.deletedAt,
                        voteOption.label.stringValue(),
                        daysAgo,
                        hoursAgo,
                        canDelete
                        ))
                .from(comment)
                // 탈퇴(soft delete)한 작성자는 조인하지 않아 퍼지된 댓글(member null)과 똑같이
                // 닉네임 "탈퇴한 사용자", authorId/칭호 null, isBot false로 익명화된다.
                .leftJoin(comment.member, member).on(member.deletedAt.isNull())
                .leftJoin(member.profile, profile)
                .leftJoin(profile.memberProfileTitles, memberProfileTitle).on(memberProfileTitle.equipped.isTrue())
                .leftJoin(memberProfileTitle.title, title)
                .join(comment.commentGroup.vote, vote)
                // 작성자가 고른 선택지 라벨은 작성자 익명화와 무관하게 유지한다.
                .leftJoin(mvo).on(mvo.member.id.eq(comment.member.id).and(mvo.vote.eq(vote)))
                .leftJoin(mvo.voteOption, voteOption)
                .where(
                        vote.id.eq(voteId),
                        comment.parent.isNull(),
                        BlockedAuthorPredicates.authorNotBlockedBy(loginId, comment.member.id)
                )
                .orderBy(sort.equals("latest") ? comment.createdAt.desc() : comment.likeCount.desc())
                .offset(pageable.getOffset())
                .limit(pageable.getPageSize() + 1)
                .fetch();

        boolean hasNext = result.size() > pageable.getPageSize();
        if (hasNext) {
            result.remove(result.size() - 1);
        }

        return new SliceImpl<>(result, pageable, hasNext);
    }

    /**
     * MyCommentsSlice 조건에 맞는 데이터를 찾는 메서드입니다.
     */
    @Override
    public Slice<MyCommentResponseDto> findMyCommentsSlice(Long memberId, String sort, Pageable pageable) {
        QComment comment = QComment.comment;
        QMember member = QMember.member;
        QVote vote = QVote.vote;
        QMember voteOwner = new QMember("voteOwner");
        QMemberProfile voteOwnerProfile = new QMemberProfile("voteOwnerProfile");
        QVoteOption voteOption = QVoteOption.voteOption;

        List<MyCommentResponseDto> result = queryFactory
                .select(new QMyCommentResponseDto(
                        comment.id,
                        comment.title,
                        comment.content,
                        member.id,
                        member.name,
                        member.isBot,
                        comment.parent.isNotNull(),
                        comment.createdAt,
                        vote.createdAt,
                        voteOwner.id,
                        voteOwnerProfile.nickname,
                        vote.title,
                        voteOption.label.stringValue(),
                        vote.member.isNull().and(vote.anonymousId.isNotNull())
                ))
                .from(comment)
                .join(comment.member, member)
                .join(comment.commentGroup.vote, vote)
                // 탈퇴(soft delete)한 투표 작성자는 조인하지 않아 퍼지된 투표(vote.member null)와
                // 똑같이 익명화된다 - inner join이면 둘 다 내 댓글 목록에서 누락되거나
                // 탈퇴 작성자 정보가 그대로 노출된다.
                .leftJoin(vote.member, voteOwner).on(voteOwner.deletedAt.isNull())
                .leftJoin(voteOwner.profile, voteOwnerProfile)
                .leftJoin(comment.voteOption, voteOption)
                .where(
                        member.id.eq(memberId),
                        comment.deletedAt.isNull()
                )
                .orderBy("oldest".equalsIgnoreCase(sort) ? comment.createdAt.asc() : comment.createdAt.desc())
                .offset(pageable.getOffset())
                .limit(pageable.getPageSize() + 1)
                .fetch();

        boolean hasNext = result.size() > pageable.getPageSize();
        if (hasNext) {
            result.remove(result.size() - 1);
        }

        return new SliceImpl<>(result, pageable, hasNext);
    }

    /**
     * RepliesByParentIdSlice 조건에 맞는 데이터를 찾는 메서드입니다.
     */
    @Override
    public Slice<CommentReplyResponseDto> findRepliesByParentIdSlice(Long voteId, Long parentCommentId, Pageable pageable, Long loginId, boolean isAdmin) {
        QComment reply = QComment.comment;
        QMember member = QMember.member;
        QVote vote = QVote.vote;
        QMemberVoteOption mvo = QMemberVoteOption.memberVoteOption;
        QVoteOption voteOption = QVoteOption.voteOption;
        QMemberProfile profile = QMemberProfile.memberProfile;
        QMemberProfileTitle memberProfileTitle = QMemberProfileTitle.memberProfileTitle;
        QTitle title = QTitle.title;

        NumberTemplate<Long> daysAgo = Expressions.numberTemplate(
                Long.class,
                "floor(timestampdiff(hour, {0}, current_timestamp) / 24)",
                reply.createdAt
        );

        NumberTemplate<Long> hoursAgo = Expressions.numberTemplate(
                Long.class,
                "mod(timestampdiff(hour, {0}, current_timestamp), 24)",
                reply.createdAt
        );

        BooleanExpression canDelete = Expressions.asBoolean(false);
        if (loginId != null) {
            canDelete = isAdmin
                    ? Expressions.asBoolean(true)
                    : reply.member.id.eq(loginId);
        }

        List<CommentReplyResponseDto> result = queryFactory
                .select(new QCommentReplyResponseDto(
                        reply.id,
                        member.id,
                        profile.nickname,
                        member.isBot,
                        title.name,
                        reply.createdAt,
                        reply.content,
                        reply.likeCount,
                        reply.replyCount,
                        reply.deletedAt.isNotNull(),
                        reply.deletedAt,
                        voteOption.label,
                        daysAgo,
                        hoursAgo,
                        canDelete
                ))
                .from(reply)
                // 탈퇴(soft delete)한 작성자는 조인하지 않아 퍼지된 대댓글(member null)과 똑같이 익명화된다.
                .leftJoin(reply.member, member).on(member.deletedAt.isNull())
                .leftJoin(member.profile, profile)
                .leftJoin(profile.memberProfileTitles, memberProfileTitle).on(memberProfileTitle.equipped.isTrue())
                .leftJoin(memberProfileTitle.title, title)
                .join(reply.commentGroup.vote, vote)
                // 작성자가 고른 선택지 라벨은 작성자 익명화와 무관하게 유지한다.
                .leftJoin(mvo).on(mvo.member.id.eq(reply.member.id).and(mvo.vote.eq(vote)))
                .leftJoin(mvo.voteOption, voteOption)
                .where(
                        vote.id.eq(voteId),
                        reply.parent.id.eq(parentCommentId),
                        BlockedAuthorPredicates.authorNotBlockedBy(loginId, reply.member.id)
                )
                .orderBy(reply.createdAt.asc())
                .offset(pageable.getOffset())
                .limit(pageable.getPageSize() + 1)
                .fetch();

        boolean hasNext = result.size() > pageable.getPageSize();
        if (hasNext) {
            result.remove(result.size() - 1);
        }

        return new SliceImpl<>(result, pageable, hasNext);
    }

    /**
     * MostLikedCommentByVoteId 조건에 맞는 데이터를 찾는 메서드입니다.
     * blockerId가 있으면 그 회원이 차단한 작성자의 댓글은 후보에서 제외합니다.
     */
    @Override
    public Optional<Comment> findMostLikedCommentByVoteId(Long voteId, Long blockerId) {
        QComment comment = QComment.comment;
        QCommentGroup group = QCommentGroup.commentGroup;

        return Optional.ofNullable(
                queryFactory
                        .selectFrom(comment)
                        .join(comment.commentGroup, group)
                        .where(
                                group.vote.id.eq(voteId),
                                comment.deletedAt.isNull(),
                                BlockedAuthorPredicates.authorNotBlockedBy(blockerId, comment.member.id)
                        )
                        .orderBy(comment.likeCount.desc())
                        .fetchFirst()
        );
    }

    /**
     * 관리자(CMS) 콘텐츠 검수용 댓글 통합 목록(부모+대댓글, 최신순)을 조회하는 메서드입니다.
     * 삭제된 댓글과 삭제된 투표(Vote의 @Where 전역 필터)에 속한 댓글은 제외된다.
     */
    @Override
    public Slice<AdminCommentResponseDto> findAdminCommentsSlice(Boolean isBot, Pageable pageable) {
        QComment comment = QComment.comment;
        QMember member = QMember.member;
        QMemberProfile profile = QMemberProfile.memberProfile;
        QVote vote = QVote.vote;

        BooleanBuilder where = new BooleanBuilder();
        where.and(comment.deletedAt.isNull());
        if (Boolean.TRUE.equals(isBot)) {
            where.and(member.isBot.isTrue());
        } else if (Boolean.FALSE.equals(isBot)) {
            // 퍼지(SoftDeletePurgeService)로 member_id가 null이 된 댓글은 일반 회원
            // 작성 댓글로 취급한다 - member가 없으면(leftJoin 매칭 없음) isBot도 제외하지 않는다.
            where.and(member.isNull().or(member.isBot.isFalse()));
        }

        List<AdminCommentResponseDto> result = queryFactory
                .select(new QAdminCommentResponseDto(
                        comment.id,
                        comment.content,
                        profile.nickname,
                        member.isBot,
                        comment.createdAt,
                        comment.parent.id.isNotNull(),
                        comment.parent.id,
                        vote.id,
                        vote.title
                ))
                .from(comment)
                .leftJoin(comment.member, member)
                .leftJoin(member.profile, profile)
                .join(comment.commentGroup.vote, vote)
                .where(where)
                .orderBy(comment.createdAt.desc(), comment.id.desc())
                .offset(pageable.getOffset())
                .limit(pageable.getPageSize() + 1)
                .fetch();

        boolean hasNext = result.size() > pageable.getPageSize();
        if (hasNext) {
            result.remove(result.size() - 1);
        }

        return new SliceImpl<>(result, pageable, hasNext);
    }

    /**
     * CommentRepositoryImpl의 countActiveCommentsByVoteId 기능을 수행하는 메서드입니다.
     */
    @Override
    public Long countActiveCommentsByVoteId(Long voteId) {
        QComment comment = QComment.comment;
        QCommentGroup group = QCommentGroup.commentGroup;

        return queryFactory
                .select(comment.count())
                .from(comment)
                .join(comment.commentGroup, group)
                .where(
                        group.vote.id.eq(voteId),
                        comment.deletedAt.isNull(),
                        comment.parent.isNull()  // 최상위 댓글만 카운트
                )
                .fetchOne();
    }
}
