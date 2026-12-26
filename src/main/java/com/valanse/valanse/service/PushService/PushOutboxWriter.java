package com.valanse.valanse.service.PushService;

import com.valanse.valanse.common.push.CommentCreatedEvent;
import com.valanse.valanse.domain.Comment;
import com.valanse.valanse.domain.Member;
import com.valanse.valanse.domain.MemberPushSetting;
import com.valanse.valanse.domain.PushOutbox;
import com.valanse.valanse.domain.PushOutboxComment;
import com.valanse.valanse.domain.Vote;
import com.valanse.valanse.domain.enums.PushStatus;
import com.valanse.valanse.domain.enums.PushType;
import com.valanse.valanse.repository.CommentRepository;
import com.valanse.valanse.repository.MemberBlockRepository;
import com.valanse.valanse.repository.MemberPushSettingRepository;
import com.valanse.valanse.repository.PushOutboxCommentRepository;
import com.valanse.valanse.repository.PushOutboxRepository;
import com.valanse.valanse.repository.VoteRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.Optional;

/**
 * 댓글·답글 알림을 push_outbox 에 쌓습니다. 받는 사람 판별, 건너뜀 조건, 2분 묶기, 방해 금지 보정을 담당합니다.
 * 항상 새 트랜잭션에서 실행되어, 실패해도 호출한 쪽(댓글 저장)에 영향을 주지 않습니다.
 */
@Service
@RequiredArgsConstructor
public class PushOutboxWriter {

    static final String TITLE = "발란세";
    private static final int SNIPPET_LENGTH = 30;
    private static final Duration BUNDLE_DELAY = Duration.ofMinutes(2);
    // 발송 직전 몇 초 안의 행에도 묶지 않는다(이 트랜잭션이 커밋되기 전에 발송기가 읽는 경우 대비)
    private static final Duration BUNDLE_GUARD = Duration.ofSeconds(5);

    private final PushOutboxRepository outboxRepository;
    private final PushOutboxCommentRepository outboxCommentRepository;
    private final MemberPushSettingRepository settingRepository;
    private final MemberBlockRepository blockRepository;
    private final VoteRepository voteRepository;
    private final CommentRepository commentRepository;
    private final Clock clock;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void enqueueComment(CommentCreatedEvent event) {
        boolean reply = event.parentId() != null;
        Member receiver = reply ? findParentWriter(event.parentId()) : findVoteWriter(event.voteId());
        if (receiver == null || receiver.isBot() || receiver.getDeletedAt() != null) {
            return;
        }
        Long receiverId = receiver.getId();
        if (receiverId.equals(event.writerId())
                || blockRepository.existsByBlockerIdAndBlockedId(receiverId, event.writerId())) {
            return;
        }
        MemberPushSetting setting = settingRepository.findById(receiverId).orElse(null);
        if (setting != null && !(reply ? setting.isReplyEnabled() : setting.isCommentEnabled())) {
            return;
        }

        PushType type = reply ? PushType.REPLY : PushType.COMMENT;
        String groupKey = reply
                ? "REPLY:C" + event.parentId() + ":M" + receiverId
                : "COMMENT:V" + event.voteId() + ":M" + receiverId;
        String dedupeKey = type.name() + ":C" + event.commentId() + ":M" + receiverId;
        if (outboxRepository.existsByDedupeKey(dedupeKey)) {
            return;
        }

        // 발송 차례가 된 행은 발송기가 이미 읽어 보내는 중일 수 있어(그 뒤 저장이 묶은 내용을 덮어씀) 묶지 않고 새 행을 만든다
        LocalDateTime bundleUntil = LocalDateTime.ofInstant(clock.instant().plus(BUNDLE_GUARD), ZoneOffset.UTC);
        Optional<PushOutbox> pending = outboxRepository.findFirstByGroupKeyAndStatusAndSendAfterAfterOrderBySendAfterDesc(
                groupKey, PushStatus.PENDING, bundleUntil);
        if (pending.isPresent()) {
            PushOutbox row = pending.get();
            // 같은 댓글이 다시 이벤트로 들어와 이미 묶인 댓글이면 개수와 댓글 기록을 늘리지 않는다
            if (outboxCommentRepository.existsByOutboxIdAndCommentId(row.getId(), event.commentId())) {
                return;
            }
            row.bundle(bundledBody(reply, row.getBundleCount() + 1));
            outboxCommentRepository.save(PushOutboxComment.builder()
                    .outboxId(row.getId()).commentId(event.commentId()).build());
            return;
        }

        String snippet = snippet(event.content());
        ZonedDateTime sendAfter = QuietHours.adjust(ZonedDateTime.now(clock).plus(BUNDLE_DELAY));
        PushOutbox saved = outboxRepository.save(PushOutbox.builder()
                .type(type)
                .memberId(receiverId)
                .groupKey(groupKey)
                .title(TITLE)
                .body((reply ? "내 댓글에 답글이 달렸어요: " : "내 글에 댓글이 달렸어요: ") + snippet)
                .link("/poll/" + event.voteId() + "?from=push&type=" + (reply ? "reply" : "comment"))
                .sendAfter(LocalDateTime.ofInstant(sendAfter.toInstant(), ZoneOffset.UTC))
                .commentSnippet(snippet)
                .dedupeKey(dedupeKey)
                .build());
        // 발송 직전에 묶인 댓글이 모두 무효가 됐는지 확인할 수 있게 댓글 id 를 함께 기록한다
        outboxCommentRepository.save(PushOutboxComment.builder()
                .outboxId(saved.getId()).commentId(event.commentId()).build());
    }

    private Member findParentWriter(Long parentId) {
        return commentRepository.findById(parentId).map(Comment::getMember).orElse(null);
    }

    private Member findVoteWriter(Long voteId) {
        return voteRepository.findById(voteId).map(Vote::getMember).orElse(null);
    }

    private static String bundledBody(boolean reply, int count) {
        return reply ? "내 댓글에 답글 " + count + "개가 달렸어요" : "내 글에 댓글 " + count + "개가 달렸어요";
    }

    private static String snippet(String content) {
        String trimmed = content == null ? "" : content.trim();
        if (trimmed.codePointCount(0, trimmed.length()) <= SNIPPET_LENGTH) {
            return trimmed;
        }
        return trimmed.substring(0, trimmed.offsetByCodePoints(0, SNIPPET_LENGTH));
    }
}
