package com.valanse.valanse.common.moderation;

import com.valanse.valanse.common.api.ApiException;
import com.valanse.valanse.dto.Vote.VoteCreateRequest;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ForbiddenWordFilterTest {

    private final ForbiddenWordFilter filter = new ForbiddenWordFilter();

    @Test
    void spacedAndPunctuatedWordIsBlocked() {
        assertThat(filter.containsForbiddenWord("씨 발!!")).isTrue();
    }

    @Test
    void caseAndSymbolsAreIgnored() {
        assertThat(filter.containsForbiddenWord("섹.스")).isTrue();
    }

    @Test
    void normalTextPasses() {
        assertThat(filter.containsForbiddenWord("짜장면 vs 짬뽕")).isFalse();
    }

    @Test
    void allowlistedPhraseIsNotBlocked() {
        assertThat(filter.containsForbiddenWord("인생의 시발점")).isFalse();
    }

    @Test
    void nullAndBlankPass() {
        assertThat(filter.containsForbiddenWord(null)).isFalse();
        assertThat(filter.containsForbiddenWord("   ")).isFalse();
    }

    @Test
    void validateChecksTitleContentAndOptions() {
        VoteCreateRequest req = VoteCreateRequest.builder()
                .title("점심 뭐먹지")
                .content("고민이에요")
                .options(List.of(
                        VoteCreateRequest.OptionRequest.builder().key("A").content("짜장").build(),
                        VoteCreateRequest.OptionRequest.builder().key("B").content("씨발").build()))
                .build();

        assertThatThrownBy(() -> filter.validate(req))
                .isInstanceOf(ApiException.class)
                .hasMessage("올릴 수 없는 표현이 있어요")
                .extracting(e -> ((ApiException) e).getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void validatePassesCleanRequest() {
        VoteCreateRequest req = VoteCreateRequest.builder()
                .title("점심 뭐먹지")
                .options(List.of(VoteCreateRequest.OptionRequest.builder().key("A").content("짜장").build()))
                .build();
        filter.validate(req);
    }
}
