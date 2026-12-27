package com.valanse.valanse.service.AnonymousVoteService;

import com.valanse.valanse.common.api.ApiException;
import com.valanse.valanse.common.config.AnonymousVoteProperties;
import com.valanse.valanse.common.message.MemberErrorMessage;
import com.valanse.valanse.common.message.VoteErrorMessage;
import com.valanse.valanse.domain.Member;
import com.valanse.valanse.domain.Vote;
import com.valanse.valanse.domain.VoteOption;
import com.valanse.valanse.domain.mapping.AnonymousVoteOption;
import com.valanse.valanse.domain.mapping.MemberVoteOption;
import com.valanse.valanse.dto.Vote.AnonymousClaimResult;
import com.valanse.valanse.dto.Vote.VoteCancleResponseDto;
import com.valanse.valanse.repository.AnonymousVoteOptionRepository;
import com.valanse.valanse.repository.MemberRepository;
import com.valanse.valanse.repository.MemberVoteOptionRepository;
import com.valanse.valanse.repository.VoteOptionRepository;
import com.valanse.valanse.repository.VoteRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

/**
 * 비회원(익명) 투표를 처리하는 서비스 코드입니다. 카운터만 갱신하며 작성자 포인트, 오늘의 밸런스 참여·스트릭은 다루지 않습니다(claim 포함).
 */
@Service
@RequiredArgsConstructor
public class AnonymousVoteServiceImpl implements AnonymousVoteService {

    private final VoteRepository voteRepository;
    private final VoteOptionRepository voteOptionRepository;
    private final AnonymousVoteOptionRepository anonymousVoteOptionRepository;
    private final MemberVoteOptionRepository memberVoteOptionRepository;
    private final MemberRepository memberRepository;
    private final AnonymousVoteProperties properties;
    private final Clock clock;

    @Override
    @Transactional
    public VoteCancleResponseDto processAnonymousVote(String anonId, String ipHash, Long voteId, Long voteOptionId) {
        // 락 순서는 회원 경로와 같게 Vote → VoteOption 으로 유지한다.
        Vote vote = findVoteForUpdate(voteId)
                .orElseThrow(() -> new ApiException(VoteErrorMessage.VOTE_NOT_FOUND.message(), HttpStatus.NOT_FOUND));

        VoteOption newVoteOption = findVoteOptionForUpdate(voteOptionId)
                .orElseThrow(() -> new ApiException(VoteErrorMessage.VOTE_OPTION_NOT_FOUND.message(), HttpStatus.NOT_FOUND));

        if (newVoteOption.getVote() == null || !voteId.equals(newVoteOption.getVote().getId())) {
            throw new ApiException(VoteErrorMessage.VOTE_OPTION_NOT_BELONG_TO_VOTE.message(), HttpStatus.BAD_REQUEST);
        }

        Optional<AnonymousVoteOption> existingVote = anonymousVoteOptionRepository.findByAnonIdAndVoteId(anonId, voteId);

        boolean isVoted;
        int updatedOptionCount;

        if (existingVote.isPresent()) {
            AnonymousVoteOption existing = existingVote.get();
            VoteOption oldVoteOption = existing.getVoteOption();

            if (oldVoteOption.getId().equals(voteOptionId)) {
                // 같은 선택지를 다시 누르면 취소
                anonymousVoteOptionRepository.delete(existing);
                oldVoteOption.setVoteCount(decrementCount(oldVoteOption.getVoteCount()));
                vote.setTotalVoteCount(decrementCount(vote.getTotalVoteCount()));
                isVoted = false;
                updatedOptionCount = oldVoteOption.getVoteCount();
            } else {
                // 다른 선택지면 기존 행을 update (delete 후 insert 는 unique 제약 순서 문제가 생길 수 있음)
                existing.changeVoteOption(newVoteOption);
                oldVoteOption.setVoteCount(decrementCount(oldVoteOption.getVoteCount()));
                newVoteOption.setVoteCount(incrementCount(newVoteOption.getVoteCount()));
                voteOptionRepository.save(oldVoteOption);
                isVoted = true;
                updatedOptionCount = newVoteOption.getVoteCount();
            }
        } else {
            // 새 투표일 때만 IP 한도를 검사한다. 기존 기록의 취소·재선택은 막지 않는다.
            // created_at 은 JPA auditing(JVM 기본 시간대)으로 채워지므로 같은 기준으로 컷오프를 계산한다.
            LocalDateTime since = LocalDateTime.now(clock.withZone(ZoneId.systemDefault())).minusHours(24);
            if (anonymousVoteOptionRepository.countByVoteIdAndIpHashAndCreatedAtAfter(voteId, ipHash, since)
                    >= properties.getIpDailyLimit()) {
                throw new ApiException(VoteErrorMessage.ANONYMOUS_VOTE_RATE_LIMITED.message(), HttpStatus.TOO_MANY_REQUESTS);
            }
            saveAnonymousVoteOption(AnonymousVoteOption.builder()
                    .anonId(anonId).vote(vote).voteOption(newVoteOption).ipHash(ipHash).build());
            newVoteOption.setVoteCount(incrementCount(newVoteOption.getVoteCount()));
            vote.setTotalVoteCount(incrementCount(vote.getTotalVoteCount()));
            isVoted = true;
            updatedOptionCount = newVoteOption.getVoteCount();
        }

        voteRepository.save(vote);
        voteOptionRepository.save(newVoteOption);

        return new VoteCancleResponseDto(isVoted, vote.getTotalVoteCount(), voteOptionId, updatedOptionCount);
    }

    @Override
    @Transactional
    public AnonymousClaimResult claim(Long memberId, String anonId) {
        Member member = memberRepository.findByIdAndDeletedAtIsNull(memberId)
                .orElseThrow(() -> new ApiException(MemberErrorMessage.MEMBER_NOT_FOUND.message(), HttpStatus.NOT_FOUND));

        // 동시에 두 claim 이 돌아도 교착이 생기지 않도록 vote id 오름차순으로 하나씩 잠근다.
        List<Long> voteIds = anonymousVoteOptionRepository.findVoteIdsByAnonIdOrderByVoteId(anonId);

        int claimed = 0;
        int merged = 0;
        int dropped = 0;

        for (Long voteId : voteIds) {
            // 락 순서는 회원 경로와 같게 Vote → VoteOption. 삭제된 투표는 @Where 로 걸러져 비어 있다.
            Optional<Vote> lockedVote = findVoteForUpdate(voteId)
                    .filter(v -> v.getDeletedAt() == null);
            // Vote 락을 잡은 뒤 익명 행을 다시 잠가 읽는다. 그사이 취소됐거나 다른 claim 이 옮겼으면 건너뛴다.
            Optional<AnonymousVoteOption> lockedRow =
                    anonymousVoteOptionRepository.findByAnonIdAndVoteIdForUpdate(anonId, voteId);
            if (lockedRow.isEmpty()) {
                continue;
            }
            AnonymousVoteOption row = lockedRow.get();
            if (lockedVote.isEmpty()) {
                anonymousVoteOptionRepository.delete(row);
                dropped++;
                continue;
            }
            Vote vote = lockedVote.get();
            Optional<VoteOption> lockedOption = findVoteOptionForUpdate(row.getVoteOption().getId());
            if (lockedOption.isEmpty()) {
                anonymousVoteOptionRepository.delete(row);
                dropped++;
                continue;
            }
            VoteOption anonOption = lockedOption.get();

            // Vote 락 아래에서 회원 표를 잠가 최신값으로 읽는다(스냅샷 stale 로 인한 중복 insert·오삭제 방지).
            if (memberVoteOptionRepository.findByMemberIdAndVoteIdForUpdate(memberId, voteId).isPresent()) {
                // 회원 표가 우선. 익명 표는 지우고 그만큼 카운터를 뺀다.
                anonymousVoteOptionRepository.delete(row);
                anonOption.setVoteCount(decrementCount(anonOption.getVoteCount()));
                vote.setTotalVoteCount(decrementCount(vote.getTotalVoteCount()));
                voteOptionRepository.save(anonOption);
                voteRepository.save(vote);
                merged++;
            } else {
                // 같은 옵션으로 회원 표를 만든다. 카운트는 이미 익명 표로 잡혀 있으므로 그대로 둔다.
                // 익명 행을 먼저 지우고 flush 해서 (회원 표 insert 실패 시에도) 상태가 꼬이지 않게 한다.
                anonymousVoteOptionRepository.delete(row);
                anonymousVoteOptionRepository.flush();
                saveMemberVoteOption(MemberVoteOption.builder()
                        .member(member).vote(vote).voteOption(anonOption).build());
                claimed++;
            }
        }

        // 비회원 글 이전. anonymous_id 는 비우지 않는다(연결 근거). 포인트·랭킹은 소급하지 않는다.
        // 이미 다른 회원이 이 anonymous_id 로 연결돼 있으면 먼저 연결된 회원 우선이라 아무것도 옮기지 않는다.
        int votesClaimed = 0;
        boolean linkedToOther = voteRepository.findClaimedMemberIdsByAnonymousId(anonId).stream()
                .anyMatch(id -> !id.equals(memberId));
        if (!linkedToOther) {
            votesClaimed = voteRepository.assignAnonymousVotesToMember(member, anonId);
        }

        return new AnonymousClaimResult(claimed, merged, dropped, votesClaimed);
    }

    private Optional<Vote> findVoteForUpdate(Long voteId) {
        Optional<Vote> lockedVote = voteRepository.findByIdForUpdate(voteId);
        if (lockedVote != null && lockedVote.isPresent()) {
            return lockedVote;
        }
        return voteRepository.findById(voteId);
    }

    private Optional<VoteOption> findVoteOptionForUpdate(Long voteOptionId) {
        Optional<VoteOption> lockedVoteOption = voteOptionRepository.findByIdForUpdate(voteOptionId);
        if (lockedVoteOption != null && lockedVoteOption.isPresent()) {
            return lockedVoteOption;
        }
        return voteOptionRepository.findById(voteOptionId);
    }

    private void saveAnonymousVoteOption(AnonymousVoteOption option) {
        try {
            anonymousVoteOptionRepository.save(option);
            anonymousVoteOptionRepository.flush();
        } catch (DataIntegrityViolationException e) {
            throw new ApiException(VoteErrorMessage.VOTE_ALREADY_PROCESSED.message(), HttpStatus.BAD_REQUEST);
        }
    }

    private void saveMemberVoteOption(MemberVoteOption option) {
        try {
            memberVoteOptionRepository.save(option);
            memberVoteOptionRepository.flush();
        } catch (DataIntegrityViolationException e) {
            throw new ApiException(VoteErrorMessage.VOTE_ALREADY_PROCESSED.message(), HttpStatus.BAD_REQUEST);
        }
    }

    private int incrementCount(Integer count) {
        return (count == null ? 0 : count) + 1;
    }

    private int decrementCount(Integer count) {
        return Math.max(0, (count == null ? 0 : count) - 1);
    }
}
