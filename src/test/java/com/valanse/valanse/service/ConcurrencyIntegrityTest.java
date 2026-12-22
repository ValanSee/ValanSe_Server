package com.valanse.valanse.service;

import com.valanse.valanse.common.api.ApiException;
import com.valanse.valanse.domain.Comment;
import com.valanse.valanse.domain.CommentGroup;
import com.valanse.valanse.domain.Member;
import com.valanse.valanse.domain.MemberProfile;
import com.valanse.valanse.domain.MemberProfileTitle;
import com.valanse.valanse.domain.PointHistory;
import com.valanse.valanse.domain.Title;
import com.valanse.valanse.domain.Vote;
import com.valanse.valanse.domain.VoteOption;
import com.valanse.valanse.domain.enums.PointType;
import com.valanse.valanse.domain.enums.PinType;
import com.valanse.valanse.domain.enums.Role;
import com.valanse.valanse.domain.enums.SocialType;
import com.valanse.valanse.domain.enums.TitleAcquisitionType;
import com.valanse.valanse.domain.enums.TitleTier;
import com.valanse.valanse.domain.enums.VoteCategory;
import com.valanse.valanse.domain.enums.VoteLabel;
import com.valanse.valanse.domain.mapping.CommentLike;
import com.valanse.valanse.domain.mapping.MemberVoteOption;
import com.valanse.valanse.dto.Comment.CommentPostRequest;
import com.valanse.valanse.repository.CommentGroupRepository;
import com.valanse.valanse.repository.CommentLikeRepository;
import com.valanse.valanse.repository.CommentRepository;
import com.valanse.valanse.repository.MemberProfileRepository;
import com.valanse.valanse.repository.MemberProfileTitleRepository;
import com.valanse.valanse.repository.MemberRepository;
import com.valanse.valanse.repository.MemberVoteOptionRepository;
import com.valanse.valanse.repository.PointHistoryRepository;
import com.valanse.valanse.repository.TitleRepository;
import com.valanse.valanse.repository.VoteOptionRepository;
import com.valanse.valanse.repository.VoteRepository;
import com.valanse.valanse.service.CommentLikeService.CommentLikeService;
import com.valanse.valanse.service.CommentService.CommentService;
import com.valanse.valanse.service.ContentSeedService.ContentSeedPersistenceService;
import com.valanse.valanse.service.ContentSeedService.GeneratedInteraction;
import com.valanse.valanse.service.PointService.PointService;
import com.valanse.valanse.service.TitleService.TitleService;
import com.valanse.valanse.service.VoteService.VoteService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ActiveProfiles("test")
class ConcurrencyIntegrityTest {

    @Autowired private VoteService voteService;
    @Autowired private ContentSeedPersistenceService persistenceService;
    @Autowired private CommentService commentService;
    @Autowired private CommentLikeService commentLikeService;
    @Autowired private PointService pointService;
    @Autowired private TitleService titleService;

    @Autowired private MemberRepository memberRepository;
    @Autowired private MemberProfileRepository memberProfileRepository;
    @Autowired private VoteRepository voteRepository;
    @Autowired private VoteOptionRepository voteOptionRepository;
    @Autowired private MemberVoteOptionRepository memberVoteOptionRepository;
    @Autowired private CommentGroupRepository commentGroupRepository;
    @Autowired private CommentRepository commentRepository;
    @Autowired private CommentLikeRepository commentLikeRepository;
    @Autowired private PointHistoryRepository pointHistoryRepository;
    @Autowired private TitleRepository titleRepository;
    @Autowired private MemberProfileTitleRepository memberProfileTitleRepository;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private EntityManager entityManager;

    @BeforeEach
    void cleanUpBefore() {
        cleanUp();
    }

    @AfterEach
    void cleanUpAfter() {
        SecurityContextHolder.clearContext();
        cleanUp();
    }

    @Test
    @DisplayName("MemberVoteOption, CommentLike, MemberProfileTitle unique 제약이 중복 저장을 막는다")
    void uniqueConstraintsPreventDuplicateRows() {
        Member member = saveMember("unique-user");
        MemberProfile profile = saveProfile(member, 0L);
        Vote vote = saveVoteWithOptions(member);
        VoteOption option = vote.getVoteOptions().get(0);
        CommentGroup group = saveCommentGroup(vote, 1);
        Comment comment = saveComment(member, group, null, 0);
        Title title = saveTitle("UNIQUE_TITLE", 100L);

        saveMemberVoteOption(member.getId(), vote.getId(), option.getId());
        assertThatThrownBy(() -> saveMemberVoteOption(member.getId(), vote.getId(), option.getId()))
                .isInstanceOf(DataIntegrityViolationException.class);

        saveCommentLike(member.getId(), comment.getId());
        assertThatThrownBy(() -> saveCommentLike(member.getId(), comment.getId()))
                .isInstanceOf(DataIntegrityViolationException.class);

        saveMemberProfileTitle(profile.getId(), title.getId());
        assertThatThrownBy(() -> saveMemberProfileTitle(profile.getId(), title.getId()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @DisplayName("서로 다른 투표를 동시에 TRENDING으로 고정해도 최종적으로 하나만 고정된다 (#352)")
    void concurrentPinRequestsKeepAtMostOneTrendingVote() throws Exception {
        Member admin = saveAdminMember("pin-admin");
        Member creator = saveMember("pin-creator");
        Vote voteA = saveVoteWithOptions(creator);
        Vote voteB = saveVoteWithOptions(creator);

        List<ApiException> conflicts = new CopyOnWriteArrayList<>();
        List<Callable<Void>> tasks = List.of(
                pinTask(admin, voteA.getId(), conflicts),
                pinTask(admin, voteB.getId(), conflicts)
        );

        runConcurrently(tasks);

        long trendingCount = voteRepository.findAll().stream()
                .filter(vote -> vote.getPinType() == PinType.TRENDING)
                .count();

        // 스레드 스케줄링에 따라 두 요청이 실제로 겹치지 않고 순차적으로
        // 처리될 수도 있다(두 번째 요청이 첫 번째가 커밋한 핀을 그대로 보고
        // 정상적으로 해제 후 재고정). 그 경우 충돌은 발생하지 않는다. 두 요청이
        // 겹쳐서 UNIQUE 제약 위반이 나더라도 패자는 409로만 끝나야 한다. 어느
        // 경로든 최종적으로 TRENDING은 하나만 남아야 한다(#352 핵심 불변식).
        assertThat(trendingCount).isEqualTo(1);
        assertThat(conflicts.size()).isLessThanOrEqualTo(1);
        conflicts.forEach(e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT));
    }

    @Test
    @DisplayName("고정된 투표를 삭제하면 핀이 해제되어 다른 투표를 고정할 수 있다 (#352)")
    void deletingPinnedVoteReleasesTheUniquePinSlot() {
        Member admin = saveAdminMember("delete-pin-admin");
        Member creator = saveMember("delete-pin-creator");
        Vote pinnedVote = saveVoteWithOptions(creator);
        Vote otherVote = saveVoteWithOptions(creator);

        voteService.updatePinStatus(admin, pinnedVote.getId(), PinType.TRENDING);
        voteService.deleteVote(creator.getId(), pinnedVote.getId());

        // 삭제된 행이 pin_type UNIQUE 슬롯을 계속 점유하면 여기서 충돌이 난다.
        voteService.updatePinStatus(admin, otherVote.getId(), PinType.TRENDING);

        Vote reloadedOther = voteRepository.findById(otherVote.getId()).orElseThrow();
        assertThat(reloadedOther.getPinType()).isEqualTo(PinType.TRENDING);
    }

    private Callable<Void> pinTask(Member admin, Long voteId, List<ApiException> conflicts) {
        return () -> {
            try {
                voteService.updatePinStatus(admin, voteId, PinType.TRENDING);
            } catch (ApiException e) {
                conflicts.add(e);
            }
            return null;
        };
    }

    @Test
    @DisplayName("같은 사용자의 동시 투표 요청은 row 중복 없이 카운트와 실제 row 수를 일치시킨다")
    void concurrentVoteRequestsKeepRowsAndCountsConsistent() throws Exception {
        Member member = saveMember("vote-user");
        saveProfile(member, 0L);
        Vote vote = saveVoteWithOptions(member);
        VoteOption option = vote.getVoteOptions().get(0);

        runConcurrently(5, () -> {
            voteService.processVote(member.getId(), vote.getId(), option.getId());
            return null;
        });

        long voteRows = memberVoteOptionRepository.findAll().stream()
                .filter(row -> row.getMember().getId().equals(member.getId()))
                .filter(row -> row.getVote().getId().equals(vote.getId()))
                .count();
        Vote reloadedVote = voteRepository.findById(vote.getId()).orElseThrow();
        VoteOption reloadedOption = voteOptionRepository.findById(option.getId()).orElseThrow();

        assertThat(voteRows).isLessThanOrEqualTo(1);
        assertThat(reloadedVote.getTotalVoteCount()).isEqualTo((int) voteRows);
        assertThat(reloadedOption.getVoteCount()).isEqualTo((int) voteRows);
        assertThat(reloadedVote.getTotalVoteCount()).isGreaterThanOrEqualTo(0);
        assertThat(reloadedOption.getVoteCount()).isGreaterThanOrEqualTo(0);
    }

    @Test
    @DisplayName("사용자 투표와 봇 상호작용 저장이 동시에 실행돼도 카운트에 Lost Update가 발생하지 않는다")
    void concurrentUserVoteAndBotInteractionKeepCountsConsistent() throws Exception {
        Member creator = saveMember("race-creator");
        saveProfile(creator, 0L);
        Vote vote = saveVoteWithOptions(creator);
        VoteOption option = vote.getVoteOptions().get(0);

        int userCount = 4;
        int botCount = 4;

        // ContentSeedPersistenceService.saveBotInteraction()을 직접 호출해야
        // 실제 운영 경로(Vote를 먼저 잠금 없이 읽은 뒤 saveVote를 같은 트랜잭션
        // 안에서 호출하는 순서)를 그대로 검증한다. ContentSeedVotePersister
        // .saveVote()를 테스트에서 바로 호출하면 매번 새 트랜잭션에서 시작해
        // Vote가 영속성 컨텍스트에 미리 캐시돼 있지 않으므로, saveBotInteraction
        // 쪽의 "먼저 읽은 캐시가 락을 무력화하는" 버그를 잡아내지 못한다(#351).
        List<Callable<Void>> tasks = new ArrayList<>();
        for (int i = 0; i < userCount; i++) {
            Member user = saveMember("race-user-" + i);
            tasks.add(() -> {
                voteService.processVote(user.getId(), vote.getId(), option.getId());
                return null;
            });
        }
        for (int i = 0; i < botCount; i++) {
            Member bot = saveBotMember("race-bot-" + i);
            GeneratedInteraction interaction = new GeneratedInteraction(
                    vote.getId(), GeneratedInteraction.SelectedOption.A, "저는 A가 좋아요");
            tasks.add(() -> {
                persistenceService.saveBotInteraction(bot.getId(), interaction);
                return null;
            });
        }

        runConcurrently(tasks);

        long rowCount = memberVoteOptionRepository.findAll().stream()
                .filter(row -> row.getVote().getId().equals(vote.getId()))
                .count();
        Vote reloadedVote = voteRepository.findById(vote.getId()).orElseThrow();
        VoteOption reloadedOption = voteOptionRepository.findById(option.getId()).orElseThrow();

        assertThat(rowCount).isEqualTo(userCount + botCount);
        assertThat(reloadedVote.getTotalVoteCount()).isEqualTo(userCount + botCount);
        assertThat(reloadedOption.getVoteCount()).isEqualTo(userCount + botCount);
    }

    @Test
    @DisplayName("다른 선택지로 재투표하면 기존 투표 행을 유지한 채 선택지만 변경한다")
    void changingVoteOptionUpdatesExistingRow() {
        Member member = saveMember("vote-change-user");
        saveProfile(member, 0L);
        Vote vote = saveVoteWithOptions(member);
        VoteOption optionA = vote.getVoteOptions().get(0);
        VoteOption optionB = vote.getVoteOptions().get(1);

        voteService.processVote(member.getId(), vote.getId(), optionA.getId());
        voteService.processVote(member.getId(), vote.getId(), optionB.getId());

        MemberVoteOption changedVote = memberVoteOptionRepository
                .findByMemberIdAndVoteId(member.getId(), vote.getId())
                .orElseThrow();
        Vote reloadedVote = voteRepository.findById(vote.getId()).orElseThrow();
        VoteOption reloadedOptionA = voteOptionRepository.findById(optionA.getId()).orElseThrow();
        VoteOption reloadedOptionB = voteOptionRepository.findById(optionB.getId()).orElseThrow();

        assertThat(changedVote.getVoteOption().getId()).isEqualTo(optionB.getId());
        assertThat(memberVoteOptionRepository.count()).isEqualTo(1);
        assertThat(reloadedVote.getTotalVoteCount()).isEqualTo(1);
        assertThat(reloadedOptionA.getVoteCount()).isZero();
        assertThat(reloadedOptionB.getVoteCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("댓글 중복 삭제는 totalCommentCount와 replyCount를 음수로 만들지 않는다")
    void duplicateCommentDeleteDoesNotMakeCountsNegative() throws Exception {
        Member member = saveMember("comment-delete-user");
        Vote vote = saveVoteWithOptions(member);
        CommentGroup group = saveCommentGroup(vote, 1);
        Comment parent = saveComment(member, group, null, 0);

        runConcurrently(2, () -> {
            commentService.deleteMyComment(member, parent.getId());
            return null;
        });

        CommentGroup reloadedGroup = commentGroupRepository.findById(group.getId()).orElseThrow();
        assertThat(reloadedGroup.getTotalCommentCount()).isZero();

        Comment replyParent = saveComment(member, group, null, 1);
        Comment reply = saveComment(member, group, replyParent, 0);
        runConcurrently(2, () -> {
            commentService.deleteMyComment(member, reply.getId());
            return null;
        });

        Comment reloadedParent = commentRepository.findById(replyParent.getId()).orElseThrow();
        assertThat(reloadedParent.getReplyCount()).isZero();
    }

    @Test
    @DisplayName("같은 사용자의 동시 좋아요 요청은 row 중복 없이 likeCount와 실제 row 수를 일치시킨다")
    void concurrentLikeRequestsKeepRowsAndCountsConsistent() throws Exception {
        Member member = saveMember("like-user");
        Vote vote = saveVoteWithOptions(member);
        CommentGroup group = saveCommentGroup(vote, 1);
        Comment comment = saveComment(member, group, null, 0);

        runConcurrently(5, () -> {
            setAuthentication(member.getId());
            commentLikeService.likeComment(vote.getId(), comment.getId());
            SecurityContextHolder.clearContext();
            return null;
        });

        long likeRows = commentLikeRepository.findAll().stream()
                .filter(row -> row.getUser().getId().equals(member.getId()))
                .filter(row -> row.getComment().getId().equals(comment.getId()))
                .count();
        Comment reloadedComment = commentRepository.findById(comment.getId()).orElseThrow();

        assertThat(likeRows).isLessThanOrEqualTo(1);
        assertThat(reloadedComment.getLikeCount()).isEqualTo((int) likeRows);
        assertThat(reloadedComment.getLikeCount()).isGreaterThanOrEqualTo(0);
    }

    @Test
    @DisplayName("댓글 작성 포인트 일일 제한은 동시 요청에서도 초과 지급되지 않는다")
    void concurrentCommentCreatePointDailyLimitIsNotExceeded() throws Exception {
        Member member = saveMember("point-user");
        saveProfile(member, 0L);

        runConcurrently(10, () -> {
            pointService.givePoint(member.getId(), PointType.COMMENT_CREATE);
            return null;
        });

        MemberProfile profile = memberProfileRepository.findByMemberId(member.getId()).orElseThrow();
        long commentPointHistories = pointHistoryRepository.findByMemberId(member.getId()).stream()
                .filter(history -> history.getType() == PointType.COMMENT_CREATE)
                .count();

        assertThat(commentPointHistories).isEqualTo(3);
        assertThat(profile.getPoint()).isEqualTo(3L);
    }

    @Test
    @DisplayName("칭호 동시 구매는 중복 소유와 중복 차감을 만들지 않는다")
    void concurrentTitlePurchaseDoesNotDuplicateOwnershipOrCharge() throws Exception {
        Member member = saveMember("title-user");
        saveProfile(member, 500L);
        Title title = saveTitle("POINT_TITLE", 300L);

        runConcurrently(5, () -> {
            try {
                titleService.purchaseTitle(member.getId(), title.getId());
            } catch (ApiException ignored) {
            }
            return null;
        });

        MemberProfile profile = memberProfileRepository.findByMemberId(member.getId()).orElseThrow();
        long ownedRows = memberProfileTitleRepository.findAll().stream()
                .filter(row -> row.getMemberProfile().getId().equals(profile.getId()))
                .filter(row -> row.getTitle().getId().equals(title.getId()))
                .count();
        long purchaseHistories = pointHistoryRepository.findByMemberId(member.getId()).stream()
                .filter(history -> history.getType() == PointType.TITLE_PURCHASE)
                .filter(history -> history.getAmount().equals(-300L))
                .count();

        assertThat(ownedRows).isEqualTo(1);
        assertThat(profile.getPoint()).isEqualTo(200L);
        assertThat(purchaseHistories).isEqualTo(1);
    }

    @Test
    @DisplayName("대댓글 동시 작성은 replyCount를 실제 대댓글 수와 일치시킨다")
    void concurrentReplyCreateKeepsReplyCountConsistent() throws Exception {
        Member member = saveMember("reply-user");
        Vote vote = saveVoteWithOptions(member);
        CommentGroup group = saveCommentGroup(vote, 1);
        Comment parent = saveComment(member, group, null, 0);

        runConcurrently(8, () -> {
            commentService.createComment(vote.getId(), member.getId(), CommentPostRequest.builder()
                    .content("reply")
                    .parentId(parent.getId())
                    .build());
            return null;
        });

        Comment reloadedParent = commentRepository.findById(parent.getId()).orElseThrow();
        long replyRows = commentRepository.findAll().stream()
                .filter(comment -> comment.getParent() != null)
                .filter(comment -> comment.getParent().getId().equals(parent.getId()))
                .filter(comment -> comment.getDeletedAt() == null)
                .count();

        assertThat(reloadedParent.getReplyCount()).isEqualTo((int) replyRows);
        assertThat(reloadedParent.getReplyCount()).isEqualTo(8);
    }

    private void runConcurrently(int times, Callable<Void> task) throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(times);
        CountDownLatch ready = new CountDownLatch(times);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Void>> futures = new ArrayList<>();

        for (int i = 0; i < times; i++) {
            futures.add(executor.submit(() -> {
                ready.countDown();
                start.await();
                return task.call();
            }));
        }

        ready.await();
        start.countDown();
        for (Future<Void> future : futures) {
            future.get();
        }
        executor.shutdownNow();
    }

    // 사용자 투표(processVote)와 봇 투표(saveVote)처럼 서로 다른 작업을 한 번에
    // 동시 실행해야 할 때 쓰는 버전. 위 runConcurrently(int, Callable)는 같은
    // 작업을 N번 반복할 때만 쓸 수 있어 따로 둔다.
    private void runConcurrently(List<Callable<Void>> tasks) throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(tasks.size());
        CountDownLatch ready = new CountDownLatch(tasks.size());
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Void>> futures = new ArrayList<>();

        for (Callable<Void> task : tasks) {
            futures.add(executor.submit(() -> {
                ready.countDown();
                start.await();
                return task.call();
            }));
        }

        ready.await();
        start.countDown();
        for (Future<Void> future : futures) {
            future.get();
        }
        executor.shutdownNow();
    }

    private Member saveMember(String socialId) {
        return inTransaction(() -> memberRepository.save(Member.builder()
                .socialId(socialId)
                .email(socialId + "@example.com")
                .name(socialId)
                .nickname(socialId)
                .role(Role.USER)
                .socialType(SocialType.KAKAO)
                .build()));
    }

    private Member saveAdminMember(String socialId) {
        return inTransaction(() -> memberRepository.save(Member.builder()
                .socialId(socialId)
                .email(socialId + "@example.com")
                .name(socialId)
                .nickname(socialId)
                .role(Role.ADMIN)
                .socialType(SocialType.KAKAO)
                .build()));
    }

    private Member saveBotMember(String socialId) {
        return inTransaction(() -> memberRepository.save(Member.builder()
                .socialId(socialId)
                .email(socialId + "@example.com")
                .name(socialId)
                .nickname(socialId)
                .role(Role.USER)
                .socialType(SocialType.KAKAO)
                .isBot(true)
                .build()));
    }

    private MemberProfile saveProfile(Member member, long point) {
        return inTransaction(() -> {
            Member managedMember = memberRepository.findById(member.getId()).orElseThrow();
            return memberProfileRepository.save(MemberProfile.builder()
                    .member(managedMember)
                    .nickname(managedMember.getNickname())
                    .point(point)
                    .build());
        });
    }

    private Vote saveVoteWithOptions(Member member) {
        return inTransaction(() -> {
            Member managedMember = memberRepository.findById(member.getId()).orElseThrow();
            Vote vote = Vote.builder()
                    .member(managedMember)
                    .title("vote")
                    .content("content")
                    .category(VoteCategory.ALL)
                    .totalVoteCount(0)
                    .pinType(PinType.NONE)
                    .build();
            vote.addVoteOption(VoteOption.builder()
                    .content("A")
                    .label(VoteLabel.A)
                    .voteCount(0)
                    .build());
            vote.addVoteOption(VoteOption.builder()
                    .content("B")
                    .label(VoteLabel.B)
                    .voteCount(0)
                    .build());
            return voteRepository.saveAndFlush(vote);
        });
    }

    private CommentGroup saveCommentGroup(Vote vote, int totalCommentCount) {
        return inTransaction(() -> {
            Vote managedVote = voteRepository.findById(vote.getId()).orElseThrow();
            return commentGroupRepository.saveAndFlush(CommentGroup.builder()
                    .vote(managedVote)
                    .totalCommentCount(totalCommentCount)
                    .build());
        });
    }

    private Comment saveComment(Member member, CommentGroup group, Comment parent, int replyCount) {
        return inTransaction(() -> {
            Member managedMember = memberRepository.findById(member.getId()).orElseThrow();
            CommentGroup managedGroup = commentGroupRepository.findById(group.getId()).orElseThrow();
            Comment managedParent = parent == null ? null : commentRepository.findById(parent.getId()).orElseThrow();
            return commentRepository.saveAndFlush(Comment.builder()
                    .content("comment")
                    .member(managedMember)
                    .commentGroup(managedGroup)
                    .parent(managedParent)
                    .likeCount(0)
                    .replyCount(replyCount)
                    .build());
        });
    }

    private Title saveTitle(String code, long price) {
        return inTransaction(() -> titleRepository.saveAndFlush(Title.builder()
                .code(code)
                .name(code)
                .tier(TitleTier.BASIC)
                .acquisitionType(TitleAcquisitionType.POINT_PURCHASE)
                .price(price)
                .active(true)
                .build()));
    }

    private void saveMemberVoteOption(Long memberId, Long voteId, Long optionId) {
        inTransaction(() -> {
            memberVoteOptionRepository.saveAndFlush(MemberVoteOption.builder()
                    .member(memberRepository.findById(memberId).orElseThrow())
                    .vote(voteRepository.findById(voteId).orElseThrow())
                    .voteOption(voteOptionRepository.findById(optionId).orElseThrow())
                    .build());
            return null;
        });
    }

    private void saveCommentLike(Long memberId, Long commentId) {
        inTransaction(() -> {
            commentLikeRepository.saveAndFlush(CommentLike.builder()
                    .user(memberRepository.findById(memberId).orElseThrow())
                    .comment(commentRepository.findById(commentId).orElseThrow())
                    .build());
            return null;
        });
    }

    private void saveMemberProfileTitle(Long profileId, Long titleId) {
        inTransaction(() -> {
            memberProfileTitleRepository.saveAndFlush(MemberProfileTitle.builder()
                    .memberProfile(memberProfileRepository.findById(profileId).orElseThrow())
                    .title(titleRepository.findById(titleId).orElseThrow())
                    .build());
            return null;
        });
    }

    private void setAuthentication(Long memberId) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(memberId.toString(), "")
        );
    }

    private void cleanUp() {
        inTransaction(() -> {
            commentLikeRepository.deleteAllInBatch();
            memberVoteOptionRepository.deleteAllInBatch();
            memberProfileTitleRepository.deleteAllInBatch();
            pointHistoryRepository.deleteAllInBatch();
            commentRepository.deleteAllInBatch();
            commentGroupRepository.deleteAllInBatch();
            voteOptionRepository.deleteAllInBatch();
            // Vote의 @SQLRestriction(deleted_at IS NULL)이 deleteAllInBatch()의 벌크 삭제에도
            // 적용돼 소프트 삭제된 행을 남긴다(#352 핀 해제 테스트에서 발견). 네이티브
            // 쿼리로 우회해 소프트 삭제 여부와 무관하게 모두 지운다.
            entityManager.createNativeQuery("DELETE FROM vote").executeUpdate();
            titleRepository.deleteAllInBatch();
            memberProfileRepository.deleteAllInBatch();
            memberRepository.deleteAllInBatch();
            return null;
        });
    }

    private <T> T inTransaction(Supplier<T> supplier) {
        return new TransactionTemplate(transactionManager).execute(status -> supplier.get());
    }
}
