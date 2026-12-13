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
import java.util.stream.Collectors;

/**
 * 글 생성 시 질문·선택지·썰 본문의 금칙어를 검사합니다. 공백·특수문자를 제거한 뒤 포함 여부를 봅니다.
 */
@Component
public class ForbiddenWordFilter {

    private static final String FORBIDDEN_PATH = "moderation/forbidden-words.txt";
    private static final String ALLOW_PATH = "moderation/forbidden-words-allow.txt";

    private final List<String> forbiddenWords;
    private final List<String> allowedWords;

    public ForbiddenWordFilter() {
        this.forbiddenWords = load(FORBIDDEN_PATH);
        this.allowedWords = load(ALLOW_PATH);
    }

    /** 소문자화 후 문자·숫자 외 모든 문자를 제거합니다. null 은 빈 문자열. */
    public static String normalize(String text) {
        if (text == null) {
            return "";
        }
        return text.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]", "");
    }

    public boolean containsForbiddenWord(String text) {
        String normalized = normalize(text);
        if (normalized.isEmpty()) {
            return false;
        }
        for (String allowed : allowedWords) {
            normalized = normalized.replace(allowed, "");
        }
        for (String word : forbiddenWords) {
            if (normalized.contains(word)) {
                return true;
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
