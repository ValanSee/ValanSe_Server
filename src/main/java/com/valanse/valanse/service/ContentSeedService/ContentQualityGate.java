package com.valanse.valanse.service.ContentSeedService;

import org.springframework.stereotype.Component;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

// 구조화 출력 성공 여부와 별개로, 저장 전 반드시 통과해야 하는 서버 품질 게이트.
// "금지 주제" 중 정치·종교·혐오 등 의미 판단이 필요한 항목은 프롬프트 지시(item4)와
// 운영자 수동 검수에 맡기고, 이 클래스는 기계적으로 정확히 판별 가능한 개인정보(PII)
// 패턴만 차단한다.
@Component
public class ContentQualityGate {

    private static final int TITLE_MAX_LENGTH = 25;
    private static final int BODY_MAX_LENGTH = 100;
    private static final int COMMENT_MAX_LENGTH = 80;

    // 제목 정규화 시 공백과 함께 제거할 특수문자 범위(ASCII 구두점 + CJK 기호/구두점 블록).
    private static final Pattern NORMALIZE_STRIP_PATTERN =
            Pattern.compile("[\\s\\p{Punct}\\u3000-\\u303F]");

    // 선택지 조합 키의 구분자. 정규화가 공백을 제거하므로 정규화 결과에는 절대 나타나지 않는다.
    private static final String OPTION_PAIR_SEPARATOR = " ";

    private static final Pattern EMAIL_PATTERN =
            Pattern.compile("[\\w.+-]+@[\\w-]+\\.[\\w.-]+");
    // 010 등 휴대전화, 02/031 등 일반전화, +82 국제표기를 모두 포함한다.
    // 앞자리에 0 또는 +82가 없는 임의의 숫자열까지 번호로 오인하지 않도록,
    // 둘 중 하나가 반드시 있어야 매칭되게 한다.
    private static final Pattern PHONE_PATTERN = Pattern.compile(
            "(?:\\+82[-.\\s]?0?|0)(?:1[016789]|[2-6]\\d?)[-.\\s]?\\d{3,4}[-.\\s]?\\d{4}");

    // 공백, 특수문자, 대소문자 차이를 정리해 완전 동일 제목 비교용 키를 만든다.
    public String normalizeTitle(String title) {
        if (title == null) {
            return "";
        }
        String normalized = Normalizer.normalize(title, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        return NORMALIZE_STRIP_PATTERN.matcher(normalized).replaceAll("");
    }

    public boolean isDuplicateTitle(String candidateTitle, Collection<String> existingTitles) {
        String normalizedCandidate = normalizeTitle(candidateTitle);
        return existingTitles.stream()
                .map(this::normalizeTitle)
                .anyMatch(normalizedCandidate::equals);
    }

    // A/B 선택지를 순서 무시 비교용 키로 만든다. 각 선택지를 제목과 같은 방식으로 정규화한 뒤
    // 사전순으로 이어 붙이므로, A와 B가 뒤바뀐 같은 조합은 같은 키가 된다.
    public String normalizeOptionPair(String optionA, String optionB) {
        String a = normalizeTitle(optionA);
        String b = normalizeTitle(optionB);
        // 구분자 없이 이어 붙이면 ("ab","c")와 ("a","bc")가 같은 키가 된다. 정규화가 공백을 모두
        // 제거하므로 공백은 정규화 결과에 나타날 수 없어, 구분자로 쓰면 충돌이 생기지 않는다.
        return a.compareTo(b) <= 0
                ? a + OPTION_PAIR_SEPARATOR + b
                : b + OPTION_PAIR_SEPARATOR + a;
    }

    public boolean isDuplicateOptionPair(
            String optionA, String optionB, Collection<RecentPost> recentPosts) {
        String candidateKey = normalizeOptionPair(optionA, optionB);
        return recentPosts.stream()
                // 선택지가 정확히 2개(A, B)가 아닌 과거 게시글은 조합을 만들 수 없어 비교 대상이 아니다.
                .filter(recent -> recent.optionA() != null && recent.optionB() != null)
                .anyMatch(recent -> normalizeOptionPair(recent.optionA(), recent.optionB()).equals(candidateKey));
    }

    public QualityCheckResult validatePost(GeneratedPost post, Collection<String> recentTitles) {
        return validatePost(post, recentTitles, List.of());
    }

    /**
     * 선택지 조합 중복까지 함께 검사하는 진입점입니다(D11).
     *
     * <p>{@code recentTitles} 는 제목 중복 비교에, {@code recentPosts} 는 A/B 순서 무시 선택지 조합
     * 비교에만 씁니다 - 제목 목록만 들고 있는 기존 호출자가 2-인자 진입점을 그대로 쓸 수 있도록
     * 두 자료를 분리해 받습니다.
     */
    public QualityCheckResult validatePost(
            GeneratedPost post, Collection<String> recentTitles, Collection<RecentPost> recentPosts) {
        List<String> reasons = new ArrayList<>();

        String title = post.title() == null ? "" : post.title().trim();
        if (title.isEmpty() || title.length() > TITLE_MAX_LENGTH) {
            reasons.add("제목 길이 위반(1~" + TITLE_MAX_LENGTH + "자)");
        } else if (isDuplicateTitle(title, recentTitles)) {
            reasons.add("최근 활성 게시글과 중복된 제목");
        }

        if (post.body() == null || post.body().isBlank() || post.body().length() > BODY_MAX_LENGTH) {
            reasons.add("본문 길이 위반(1~" + BODY_MAX_LENGTH + "자)");
        }

        validateOptions(post.optionA(), post.optionB(), reasons, recentPosts);

        if (post.category() == null) {
            reasons.add("카테고리 누락");
        }

        if (containsPersonalInformation(title) || containsPersonalInformation(post.body())
                || containsPersonalInformation(post.optionA()) || containsPersonalInformation(post.optionB())) {
            reasons.add("개인정보로 추정되는 문자열 포함");
        }

        return reasons.isEmpty() ? QualityCheckResult.pass() : QualityCheckResult.reject(reasons);
    }

    public QualityCheckResult validateInteraction(GeneratedInteraction interaction) {
        List<String> reasons = new ArrayList<>();

        if (interaction.targetPostId() == null) {
            reasons.add("대상 게시글 id 누락");
        }
        if (interaction.selectedOption() == null) {
            reasons.add("선택 옵션 누락");
        }

        String comment = interaction.comment();
        if (comment == null || comment.isBlank() || comment.length() > COMMENT_MAX_LENGTH) {
            reasons.add("댓글 길이 위반(1~" + COMMENT_MAX_LENGTH + "자)");
        } else if (containsPersonalInformation(comment)) {
            reasons.add("개인정보로 추정되는 문자열 포함");
        }

        return reasons.isEmpty() ? QualityCheckResult.pass() : QualityCheckResult.reject(reasons);
    }

    private void validateOptions(
            String optionA, String optionB, List<String> reasons, Collection<RecentPost> recentPosts) {
        boolean aBlank = optionA == null || optionA.isBlank();
        boolean bBlank = optionB == null || optionB.isBlank();
        if (aBlank || bBlank) {
            reasons.add("선택지에 공백 존재");
        } else if (optionA.trim().equals(optionB.trim())) {
            reasons.add("선택지 중복");
        } else if (isDuplicateOptionPair(optionA, optionB, recentPosts)) {
            reasons.add("최근 활성 게시글과 중복된 선택지 조합");
        }
    }

    // 이메일·전화번호처럼 보이는 문자열이 포함되어 있는지 검사한다.
    public boolean containsPersonalInformation(String text) {
        if (text == null) {
            return false;
        }
        return EMAIL_PATTERN.matcher(text).find() || PHONE_PATTERN.matcher(text).find();
    }

    // 이메일·전화번호처럼 보이는 문자열을 마스킹한다.
    public String maskPersonalInformation(String text) {
        if (text == null) {
            return null;
        }
        String masked = EMAIL_PATTERN.matcher(text).replaceAll("[masked-email]");
        return PHONE_PATTERN.matcher(masked).replaceAll("[masked-phone]");
    }

    // 로그·Discord 알림용 짧은 요약. 개인정보를 마스킹하고 길이를 제한해
    // 품질 미달 원문 전체가 그대로 로그에 남지 않도록 한다.
    public String toLogSafeSummary(String text, int maxLength) {
        if (text == null) {
            return "";
        }
        String masked = maskPersonalInformation(text);
        return masked.length() <= maxLength ? masked : masked.substring(0, maxLength) + "...";
    }
}
