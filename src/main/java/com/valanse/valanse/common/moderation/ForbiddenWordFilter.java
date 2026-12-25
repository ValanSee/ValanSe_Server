package com.valanse.valanse.common.moderation;

import com.valanse.valanse.common.api.ApiException;
import com.valanse.valanse.common.message.VoteErrorMessage;
import com.valanse.valanse.dto.Vote.VoteCreateRequest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 글 생성 시 질문·선택지·썰 본문의 금칙어를 검사합니다. 공백으로 나눈 토큰마다 특수문자를 제거한 뒤 포함 여부를 봅니다.
 * 토큰끼리 이어 붙이지 않으므로 띄어쓰기로 쪼갠 우회("시 발")는 잡지 않습니다.
 */
@Component
public class ForbiddenWordFilter {

    private static final String FORBIDDEN_PATH = "moderation/forbidden-words.txt";
    private static final String ALLOW_PATH = "moderation/forbidden-words-allow.txt";

    private static final Pattern NON_LETTER = Pattern.compile("[^\\p{L}]");
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    private final List<String> forbiddenWords;
    private final List<String> allowedWords;

    public ForbiddenWordFilter() {
        this.forbiddenWords = load(FORBIDDEN_PATH);
        this.allowedWords = load(ALLOW_PATH);
    }

    /** 소문자화 후 글자(한글·영문 등) 외 모든 문자(숫자·기호·이모지·공백)를 제거합니다. null 은 빈 문자열. */
    public static String normalize(String text) {
        if (text == null) {
            return "";
        }
        return NON_LETTER.matcher(text.toLowerCase(Locale.ROOT)).replaceAll("");
    }

    /** 공백으로 나눈 토큰 단위로 검사한다(토큰끼리 이어 붙이지 않는다). */
    public boolean containsForbiddenWord(String text) {
        if (text == null || text.isBlank()) {
            return false;
        }
        for (String rawToken : WHITESPACE.split(text.trim())) {
            String token = normalize(rawToken);
            if (token.isEmpty()) {
                continue;
            }
            for (String allowed : allowedWords) {
                token = token.replace(allowed, "");
            }
            for (String word : forbiddenWords) {
                if (token.contains(word)) {
                    return true;
                }
            }
        }
        return false;
    }

    public void validate(VoteCreateRequest request) {
        if (containsForbiddenWord(request.getTitle()) || containsForbiddenWord(request.getContent())) {
            throw forbidden();
        }
        if (request.getOptions() != null) {
            for (VoteCreateRequest.OptionRequest option : request.getOptions()) {
                if (option != null && containsForbiddenWord(option.getContent())) {
                    throw forbidden();
                }
            }
        }
    }

    private static ApiException forbidden() {
        return new ApiException(VoteErrorMessage.FORBIDDEN_WORD.message(), HttpStatus.BAD_REQUEST);
    }

    private static List<String> load(String path) {
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(new ClassPathResource(path).getInputStream(), StandardCharsets.UTF_8))) {
            return reader.lines()
                    .map(String::trim)
                    .filter(line -> !line.isEmpty() && !line.startsWith("#"))
                    .map(ForbiddenWordFilter::normalize)
                    .filter(line -> !line.isEmpty())
                    .distinct()
                    .collect(Collectors.toUnmodifiableList());
        } catch (IOException e) {
            throw new UncheckedIOException("금칙어 리소스를 읽을 수 없습니다: " + path, e);
        }
    }
}
