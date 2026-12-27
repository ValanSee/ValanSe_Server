package com.valanse.valanse.service.VoteService;

import com.valanse.valanse.domain.Member;
import com.valanse.valanse.domain.enums.PinType;
import com.valanse.valanse.dto.Vote.*;
import com.valanse.valanse.domain.enums.VoteCategory;
import com.valanse.valanse.dto.Vote.VoteResponseDto;
import org.springframework.data.domain.Pageable;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Map;

/**
 * VoteService 기능의 비즈니스 계약을 정의하는 서비스 인터페이스 코드입니다.
 */
public interface VoteService {

    default TrendingVotesResponse getTrendingVotes(int days) {
        return getTrendingVotes(days, null);
    }

    // blockerId: 로그인 회원 id. 이 회원이 차단한 작성자의 투표는 제외한다. 비로그인이면 null.
    TrendingVotesResponse getTrendingVotes(int days, Long blockerId);
    // 사용자의 투표를 처리하는 핵심 메서드.
    // userId: 현재 로그인한 사용자의 ID
    // voteId: 사용자가 투표하려는 투표의 ID
    // voteOptionId: 사용자가 선택한 투표 옵션의 ID
    VoteCancleResponseDto processVote(Long userId, Long voteId, Long voteOptionId);

    // anonId: X-Anon-Id 헤더 원문(없거나 형식이 잘못되면 무시). 비로그인일 때만 익명 투표 여부에 쓴다.
    VoteDetailResponse getVoteDetailById(Long voteId, String anonId);
    PagedVoteResponse getMyCreatedVotes(Long memberId, String sort, VoteCategory category, Pageable pageable);
    // AI 시드 전용(ContentSeedPersistenceService). 금칙어 필터를 적용하지 않는다.
    Long createVote(Long userId, VoteCreateRequest request);
    Long createVote(Long userId, VoteCreateRequest request, Map<String, MultipartFile> optionImageFiles);
    Long createAnonymousVote(String anonId, String ipHash, VoteCreateRequest request, Map<String, MultipartFile> optionImageFiles);
    PagedVoteResponse getMyVotedVotes(Long memberId, String sort, VoteCategory category, Pageable pageable);
    // /votes get 메서드 cursor기반으로 변경
    VoteListResponse getVotesByCategoryAndSort(
            Member loginUser, String category, String sort, String cursor, int size, Boolean isBot);
    void deleteVote(Long userId, Long voteId);

    void deleteAnonymousVote(Long voteId, String anonId);
    // 관리자의 고정 기능
    void updatePinStatus(Member member, Long voteId, PinType pinType);
}
