package com.valanse.valanse.service.ContentSeedService;

// 게시글 생성 프롬프트에 참고 자료로 제공하는 최근 활성 게시글 정보.
// 제목만으로는 Claude가 "최근 생성 내역 기준으로 카테고리를 고르게 배분"할 수
// 없으므로 카테고리를 함께 전달한다.
//
// optionA/optionB는 품질 게이트의 A/B 순서 무시 선택지 조합 비교(D11)에 쓴다.
// 선택지가 정확히 2개(A, B)가 아닌 과거 게시글은 조합을 만들 수 없으므로 null이 들어올 수 있고,
// 비교하는 쪽이 null을 건너뛴다.
public record RecentPost(String title, GeneratableVoteCategory category, String optionA, String optionB) {

    // 선택지 조합이 필요 없는 호출자(프롬프트 참고 목록 등)를 위한 생성자.
    public RecentPost(String title, GeneratableVoteCategory category) {
        this(title, category, null, null);
    }
}
