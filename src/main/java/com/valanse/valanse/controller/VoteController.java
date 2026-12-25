// src/main/java/com/valanse/valanse/controller/VoteController.java
package com.valanse.valanse.controller;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.valanse.valanse.common.api.ApiException;
import com.valanse.valanse.common.api.PaginationValidator;
import com.valanse.valanse.common.auth.SecurityUtils;
import com.valanse.valanse.common.config.AnonymousCreateProperties;
import com.valanse.valanse.common.message.VoteErrorMessage;
import com.valanse.valanse.common.util.AnonymousCreateLock;
import com.valanse.valanse.common.util.AnonymousIpHasher;
import com.valanse.valanse.common.util.AnonymousRequestUtils;
import com.valanse.valanse.service.AnonymousVoteService.AnonymousVoteService;
import jakarta.servlet.http.HttpServletRequest;
import com.valanse.valanse.domain.Member;
import com.valanse.valanse.domain.enums.PinType;
import com.valanse.valanse.domain.enums.Role;
import com.valanse.valanse.service.MemberService.MemberService;
import com.valanse.valanse.service.VoteService.VoteService;
import com.valanse.valanse.dto.Vote.*;
import com.valanse.valanse.dto.Vote.VoteResponseDto;
import io.swagger.v3.oas.annotations.Hidden;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Encoding;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;
import com.valanse.valanse.domain.enums.VoteCategory;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.multipart.MultipartHttpServletRequest;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

@Slf4j
@Tag(name = "투표 API", description = "투표 관련 API")
@RestController
@RequestMapping("/votes") // 투표 관련 API의 기본 경로
@RequiredArgsConstructor
/**
 * 투표 생성, 목록 조회, 상세 조회, 참여, 삭제, 고정 요청을 처리하는 컨트롤러 코드입니다.
 */
public class VoteController {

    private final VoteService voteService;
    private final MemberService memberService;
    private final ObjectMapper objectMapper;
    private final AnonymousVoteService anonymousVoteService;
    private final AnonymousIpHasher anonymousIpHasher;
    private final AnonymousCreateProperties anonymousCreateProperties;
    private final AnonymousCreateLock anonymousCreateLock;

    @GetMapping("/mine/created")
    @Operation(
            summary = "내가 만든 밸런스게임 목록 가져오기",
            description = "내가 만든 밸런스게임 목록을 시간순(latest/oldest)으로 반환합니다."
    )
    /**
     * 사용자가 직접 생성한 투표 목록을 정렬과 카테고리 조건으로 조회하는 메서드입니다.
     */
    public ResponseEntity<PagedVoteResponse> getMyCreatedVotes(
            @AuthenticationPrincipal UserDetails userDetails,
            @RequestParam(required = false) String category,       // 추가
            @RequestParam(defaultValue = "latest") String sort,
            @RequestParam(name = "page", defaultValue = "0") int page,
            @RequestParam(name = "size", defaultValue = "10") int size
    ) {
        PaginationValidator.validatePageAndSize(page, size);
        Long memberId = Long.parseLong(userDetails.getUsername());
        VoteCategory voteCategory = null;

        if (category != null && !category.isEmpty()) {
            voteCategory = convertCategory(category);
        }

        Pageable pageable = PageRequest.of(page, size);
        PagedVoteResponse votes = voteService.getMyCreatedVotes(memberId, sort, voteCategory, pageable);
        return ResponseEntity.ok(votes);
    }

    @GetMapping("/mine/voted")
    @Operation(
            summary = "내가 투표한 밸런스게임 목록 가져오기",
            description = "내가 투표한 밸런스게임 목록을 시간순(latest/oldest)으로 반환합니다."
    )
    /**
     * 사용자가 참여한 투표 목록을 정렬과 카테고리 조건으로 조회하는 메서드입니다.
     */
    public ResponseEntity<PagedVoteResponse> getMyVotedVotes(
            @AuthenticationPrincipal UserDetails userDetails,
            @RequestParam(required = false) String category,       // 추가
            @RequestParam(defaultValue = "latest") String sort,
            @RequestParam(name = "page", defaultValue = "0") int page,
            @RequestParam(name = "size", defaultValue = "10") int size
    ) {
        PaginationValidator.validatePageAndSize(page, size);
        Long memberId = Long.parseLong(userDetails.getUsername());
        VoteCategory voteCategory = null;

        if (category != null && !category.isEmpty()) {
            voteCategory = convertCategory(category);
        }

        Pageable pageable = PageRequest.of(page, size);
        PagedVoteResponse votes = voteService.getMyVotedVotes(memberId, sort, voteCategory, pageable);
        return ResponseEntity.ok(votes);
    }

    private VoteCategory convertCategory(String category) {
        return Arrays.stream(VoteCategory.values())
                .filter(voteCategory -> voteCategory.name().equalsIgnoreCase(category))
                .findFirst()
                .orElseThrow(() -> new ApiException(VoteErrorMessage.CATEGORY_INVALID.message(), HttpStatus.BAD_REQUEST));
    }

    @Operation(
            summary = "기간별 인기 급상승 밸런스 게임 반환",
            description = "최근 days일 동안 생성된 유효 투표 참여와 삭제되지 않은 댓글/대댓글을 합산해 " +
                    "반응성이 높은 투표를 최대 5개 반환합니다. 기간 내 반응이 없으면 전체 누적 반응성으로 조회합니다. " +
                    "관리자 고정 투표가 있으면 첫 번째에 배치하고 나머지를 반응성 순위로 채웁니다."
    )
    @GetMapping("/trending")
    public ResponseEntity<TrendingVotesResponse> getTrendingVotes(
            @RequestParam(name = "days") int days
    ) {
        TrendingVotesResponse response = voteService.getTrendingVotes(days, SecurityUtils.currentMemberIdOrNull());
        return ResponseEntity.ok(response);
    }


    @Operation(
            summary = "투표 선택, 취소, 재선택",
            description = "사용자가 투표 선택지를 클릭했을 때 호출됩니다. URL 경로에 있는 {voteId}와 {voteOptionId}를 통해 어떤 투표의 어떤 선택지를 조작하는지 명확히 전달합니다. 이미 투표한 선택지를 다시 클릭하면 투표가 취소되고, 다른 선택지를 클릭하면 기존 투표를 취소하고 새로운 선택지에 투표합니다." +
                        "  isVoted -> 투표를 취소한 요청인지 투표를 추가한 요청인지 구분\n" +
                    " totalVoteCount -> POST 요청 후 업데이트 된 총 투표 수\n" +
                    " voteOptionId -> POST 요청 후 업데이트 된 선택지의 id\n" +
                    " voteOptionCount -> POST 요청 후 업데이트 된 선택지 별 투표 수"
    )
    /**
     * 사용자의 투표 선택, 취소, 재선택을 처리하고 선택지별 카운트와 전체 카운트를 갱신하는 메서드입니다.
     */
    @PostMapping("/{voteId}/vote-options/{voteOptionId}") // Path Variable 사용
    public ResponseEntity<VoteCancleResponseDto> processVote(
            @PathVariable("voteId") Long voteId, // URL 경로에서 voteId를 추출
            @PathVariable("voteOptionId") Long voteOptionId) { // URL 경로에서 voteOptionId를 추출
        // 현재 로그인한 사용자의 ID를 SecurityContextHolder에서 가져옵니다.
        // Spring Security를 통해 인증된 사용자의 ID는 String 형태로 저장되어 있으므로 Long으로 변환합니다.
        Long userId = Long.parseLong(SecurityContextHolder.getContext().getAuthentication().getName());

        // 서비스 계층의 processVote 메서드를 호출하여 실제 비즈니스 로직을 수행합니다.
        VoteCancleResponseDto response = voteService.processVote(userId, voteId, voteOptionId);

        // 서비스의 처리 결과를 HTTP 200 OK 상태 코드와 함께 클라이언트에게 반환합니다.
        return ResponseEntity.ok(response);
    }

    @Operation(
            summary = "비회원 투표 선택, 취소, 재선택",
            description = "로그인 없이 투표합니다. X-Anon-Id 헤더에 클라이언트가 발급한 UUID 를 넣어야 하며 형식이 아니면 400 입니다. " +
                    "같은 투표에서 같은 IP 로 24시간 안에 새로 투표할 수 있는 수는 제한되며 초과하면 429 입니다. " +
                    "응답 형식은 회원 투표와 같고 daily 는 항상 null 입니다."
    )
    /**
     * 비회원의 투표 선택, 취소, 재선택을 처리하는 메서드입니다.
     */
    @PostMapping("/{voteId}/vote-options/{voteOptionId}/anonymous")
    public ResponseEntity<VoteCancleResponseDto> processAnonymousVote(
            @PathVariable("voteId") Long voteId,
            @PathVariable("voteOptionId") Long voteOptionId,
            @RequestHeader(value = "X-Anon-Id", required = false) String anonId,
            HttpServletRequest request) {
        String validAnonId = AnonymousRequestUtils.requireAnonId(anonId);
        String ipHash = anonymousIpHasher.hash(AnonymousRequestUtils.clientIp(request));
        return ResponseEntity.ok(anonymousVoteService.processAnonymousVote(validAnonId, ipHash, voteId, voteOptionId));
    }

    @Operation(
            summary = "익명 투표를 로그인 회원 표로 이전",
            description = "로그인 직후 호출합니다. X-Anon-Id 헤더(UUID, 형식이 아니면 400)의 익명 투표를 현재 회원에게 옮깁니다. " +
                    "회원 표가 없으면 같은 선택지로 회원 표를 만들고(claimed), 이미 있으면 회원 표를 유지하고 익명 표를 빼며(merged), " +
                    "삭제된 투표의 익명 표는 지우기만 합니다(dropped). 다시 호출하면 (0,0,0) 입니다. 포인트·오늘의 밸런스 참여는 소급하지 않습니다. " +
                    "같은 X-Anon-Id 로 올린 비회원 글도 회원 글로 옮기고 그 수를 votesClaimed 로 돌려줍니다(anonymous_id 는 유지, 포인트·랭킹 소급 없음, " +
                    "이미 다른 회원이 연결한 anonymous_id 면 0)."
    )
    /**
     * 이 브라우저의 익명 투표를 로그인한 회원에게 이전하는 메서드입니다.
     */
    @PostMapping("/anonymous/claim")
    public ResponseEntity<AnonymousClaimResult> claimAnonymousVotes(
            @RequestHeader(value = "X-Anon-Id", required = false) String anonId) {
        String validAnonId = AnonymousRequestUtils.requireAnonId(anonId);
        Long userId = Long.parseLong(SecurityContextHolder.getContext().getAuthentication().getName());
        return ResponseEntity.ok(anonymousVoteService.claim(userId, validAnonId));
    }

    @Operation(
            summary = "밸런스 게임 클릭했을 때 화면 불러오기",
            description = "ID를 통해 특정 투표의 상세 정보(제목, 옵션, 카테고리 등)를 조회합니다. 카테고리는 ENUM타입으로 LOVE, FOOD, ETC 만 존재합니다."
    )
    /**
     * VoteDetail 정보를 조회하는 메서드입니다.
     */
    @GetMapping("/{voteId}")
    public ResponseEntity<VoteDetailResponse> getVoteDetail(
            @PathVariable("voteId") Long voteId,
            @RequestHeader(value = "X-Anon-Id", required = false) String anonId) {
        VoteDetailResponse response = voteService.getVoteDetailById(voteId, anonId);
        return ResponseEntity.ok(response);
    }


    @Hidden
    /**
     * 새 투표와 선택지, 댓글 그룹을 생성하고 작성 포인트를 지급하는 메서드입니다.
     */
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<VoteCreateResponse> createVote(
            @RequestBody VoteCreateRequest request
    ) {
        Long userId = Long.parseLong(SecurityContextHolder.getContext().getAuthentication().getName());
        Long voteId = voteService.createVote(userId, request, Map.of());
        return ResponseEntity.ok(new VoteCreateResponse(voteId));
    }

    @Operation(
            summary = "투표 생성",
            description = "새로운 투표와 해당 투표의 옵션을 생성합니다. 각 투표는 최대 4개의 옵션을 가질 수 있습니다. \n" +
                    "Category에는 FOOD, LOVE, BUY, SPORT, WORRY, ETC 이 6가지만 올 수 있습니다. 내부에서 ENUM으로 처리됩니다.\n" +
                    "request 파트에 JSON을 넣고, options[].imageKey와 같은 이름의 파일 파트를 첨부하세요. " +
                    "예: imageKey가 option-a-image이면 option-a-image 파일 칸에 이미지를 첨부합니다. 이미지가 없는 옵션은 imageKey를 생략하세요.",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(
                    required = true,
                    content = @Content(
                            mediaType = MediaType.MULTIPART_FORM_DATA_VALUE,
                            schema = @Schema(implementation = VoteCreateMultipartRequest.class),
                            encoding = @Encoding(
                                    name = "request",
                                    contentType = MediaType.APPLICATION_JSON_VALUE
                            )
                    )
            )
    )
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<VoteCreateResponse> createVoteWithImages(
            @RequestParam("request") String requestJson,
            MultipartHttpServletRequest multipartRequest
    ) {
        VoteCreateRequest request = parseVoteCreateRequest(requestJson);
        Long userId = Long.parseLong(SecurityContextHolder.getContext().getAuthentication().getName());
        Map<String, MultipartFile> optionImageFiles = multipartRequest.getFileMap();
        Long voteId = voteService.createVote(userId, request, optionImageFiles);
        return ResponseEntity.ok(new VoteCreateResponse(voteId));
    }

    @Operation(
            summary = "비회원 투표 생성",
            description = "로그인 없이 투표를 생성합니다. X-Anon-Id 헤더(UUID, 형식이 아니면 400)가 필요하며, 로그인 토큰이 함께 와도 비회원 글로 저장합니다. " +
                    "request 파트에 JSON을 넣고, options[].imageKey와 같은 이름의 파일 파트를 첨부하세요. " +
                    "예: imageKey가 option-a-image이면 option-a-image 파일 칸에 이미지를 첨부합니다. 이미지가 없는 옵션은 imageKey를 생략하세요. " +
                    "같은 X-Anon-Id 는 24시간에 3개, 같은 IP 는 10개까지 올릴 수 있고 넘으면 429 입니다. " +
                    "비상 스위치(anonymous-create.enabled)가 꺼져 있으면 403 입니다. 금칙어가 있으면 400 입니다. 포인트는 지급하지 않습니다.",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(
                    required = true,
                    content = @Content(
                            mediaType = MediaType.MULTIPART_FORM_DATA_VALUE,
                            schema = @Schema(implementation = VoteCreateMultipartRequest.class),
                            encoding = @Encoding(
                                    name = "request",
                                    contentType = MediaType.APPLICATION_JSON_VALUE
                            )
                    )
            )
    )
    @PostMapping(value = "/anonymous", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<VoteCreateResponse> createAnonymousVoteWithImages(
            @RequestParam("request") String requestJson,
            MultipartHttpServletRequest multipartRequest,
            @RequestHeader(value = "X-Anon-Id", required = false) String anonId,
            HttpServletRequest request
    ) {
        if (!anonymousCreateProperties.isEnabled()) {
            throw new ApiException(VoteErrorMessage.ANONYMOUS_CREATE_DISABLED.message(), HttpStatus.FORBIDDEN);
        }
        String validAnonId = AnonymousRequestUtils.requireAnonId(anonId);
        VoteCreateRequest voteRequest = parseVoteCreateRequest(requestJson);
        String ipHash = anonymousIpHasher.hash(AnonymousRequestUtils.clientIp(request));
        // 서비스 트랜잭션(커밋)이 끝난 뒤에 락을 풀어야 다음 요청이 저장된 글을 보고 24시간 한도를 센다. 단일 인스턴스 보호.
        Long voteId = anonymousCreateLock.withLocks(validAnonId, ipHash,
                () -> voteService.createAnonymousVote(validAnonId, ipHash, voteRequest, multipartRequest.getFileMap()));
        return ResponseEntity.ok(new VoteCreateResponse(voteId));
    }

    private VoteCreateRequest parseVoteCreateRequest(String requestJson) {
        try {
            return objectMapper.readValue(requestJson, VoteCreateRequest.class);
        } catch (JsonProcessingException e) {
            throw new ApiException("request JSON 형식이 올바르지 않습니다.", HttpStatus.BAD_REQUEST);
        }
    }

@Operation(
        summary = "카테고리별/정렬 방식별 투표 목록 조회",
        description = "카테고리와 정렬 기준에 따라 투표 목록을 조회합니다. 'category' 파라미터는 'ALL', 'FOOD', 'LOVE', 'BUY', 'SPORT', 'WORRY', 'ETC' 중 하나를 받을 수 있으며, 'sort' 파라미터는 'popular' (인기순) 또는 'latest' (최신순) 중 하나를 받습니다. 페이징을 지원합니다. \n" +
                " ALL은 대소문자 구분없이 String으로 내부에서 처리합니다. FOOD, LOVE, BUY, SPORT, WORRY, ETC는 enum 타입으로 내부에서 처리됩니다. 만약에 category와 sort 파라미터가 없다면 모두 기본값인 ALL 과 latest로 자동 처리됩니다.\n" +
                " 그러나 category = , sort= 와 같이 =뒤에 비어있는 경우는 불가능합니다. 아예 존재하지 않을 경우만 기본값으로 설정됩니다.\n" +
                " 'isBot' 파라미터를 지정하지 않으면 봇/일반 회원 게시글을 모두 조회하고, true/false로 지정하면 해당 작성자 유형만 조회합니다."
)
/**
 * Votes 정보를 조회하는 메서드입니다.
 */
@GetMapping
public ResponseEntity<VoteListResponse> getVotes(
        @RequestParam(value = "category", required = false, defaultValue = "ALL") String category,
        @RequestParam(value = "sort", required = false, defaultValue = "latest") String sort,
        @RequestParam(value = "cursor", required = false) String cursor, // 변경된 파라미터
        @RequestParam(value = "size", defaultValue = "10") int size,
        @RequestParam(value = "isBot", required = false) Boolean isBot
) {
    // Pageable 객체 대신 cursor, size를 직접 전달
    Authentication auth = SecurityContextHolder.getContext().getAuthentication();
    Member member = null;
    if (auth != null && auth.isAuthenticated() && !"anonymousUser".equals(auth.getName())) {
        if (SecurityUtils.isCurrentUserAdmin()) {
            member = Member.builder()
                    .id(0L)
                    .role(Role.ADMIN)
                    .build();
        } else {
            Long loginId = Long.parseLong(auth.getName());
            member = memberService.findById(loginId);
        }
    }

    VoteListResponse response = voteService.getVotesByCategoryAndSort(member, category, sort, cursor, size, isBot);
    return ResponseEntity.ok(response);
}

    // sort 문자열에 따라 실제 정렬 속성을 반환하는 헬퍼 메서드 (필요시 VoteServiceImpl에서 가져올 수 있음)
    private String getSortProperty(String sort) {
        if ("popular".equalsIgnoreCase(sort)) {
            return "totalVoteCount"; // 또는 "totalVoteCount,createdAt" 등으로 복합 정렬 지정
        }
        return "createdAt"; // 기본은 최신순
    }

    /**
     * 투표 작성자 또는 관리자가 투표를 소프트 삭제하는 메서드입니다.
     */
    @DeleteMapping("/{voteId}")
    @Operation(summary = "투표 삭제", description = "내가 작성한 투표를 삭제합니다.")
    public ResponseEntity<Void> deleteVote(@PathVariable("voteId") Long voteId) {
        Long userId = Long.parseLong(SecurityContextHolder.getContext().getAuthentication().getName());
        voteService.deleteVote(userId, voteId);
        return ResponseEntity.ok().build();
    }

    /**
     * 비회원이 자신이 쓴 글을 삭제합니다. X-Anon-Id 가 글의 anonymous_id 와 같아야 합니다.
     */
    @DeleteMapping("/{voteId}/anonymous")
    @Operation(summary = "비회원 투표 삭제", description = "X-Anon-Id 로 식별되는 비회원이 자신이 쓴 글을 삭제합니다.")
    public ResponseEntity<Void> deleteAnonymousVote(
            @PathVariable("voteId") Long voteId,
            @RequestHeader(value = "X-Anon-Id", required = false) String anonId) {
        String validAnonId = AnonymousRequestUtils.requireAnonId(anonId);
        voteService.deleteAnonymousVote(voteId, validAnonId);
        return ResponseEntity.ok().build();
    }

    /**
     * 관리자 권한으로 투표의 트렌딩 고정 상태를 변경하는 메서드입니다.
     */
    @PatchMapping("/{voteId}/pin")
    @Operation(summary = "고정", description = "관리자 권한으로 게시물을 고정합니다.")
    public ResponseEntity<Void> updatePinStatus(
            @PathVariable Long voteId,
            @RequestBody PinRequest request)
    {
        Member member = Member.builder()
                .role(SecurityUtils.isCurrentUserAdmin() ? Role.ADMIN : Role.USER)
                .build();
        voteService.updatePinStatus(member, voteId, request.getPinType());
        return ResponseEntity.ok().build();
    }

}
