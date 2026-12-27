package com.valanse.valanse.common.moderation;

import com.valanse.valanse.common.api.ApiException;
import com.valanse.valanse.dto.Vote.VoteCreateRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ForbiddenWordFilterTest {

    private final ForbiddenWordFilter filter = new ForbiddenWordFilter();

    @ParameterizedTest
    @ValueSource(strings = {"씨발!!", "시발", "씨발놈", "병신같은", "s.h.i.t", "시1발", "ㅅㅂ"})
    void profanityInOneTokenIsBlocked(String text) {
        assertThat(filter.containsForbiddenWord(text)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"출시 발표", "도시 발전", "전염병 걸리기 vs 굶기", "감염병", "한강 간식", "이야 동물원",
            "아니 미국", "어느 금요일", "질병 신고", "A조 까지", "정보 지식", "홍보 지출", "가자지구", "전자지갑",
            "남자 지갑", "여자 지인", "수박 씨 바로 삼키기", "12시 팔굽혀펴기", "개 새끼 입양", "먹어보지 않은 음식",
            "밤새 자지 않기", "보지 말아야 할 영화", "쳐다보지 마", "해보지 그랬어", "English it",
            "연봉 1조까지", "아마존나무", "유니섹스 의류", "질병신고 의무", "한강간 다리", "수시발표 날짜",
            "서울시발 부산행", "니미츠 항공모함"})
    void everydayPhrasesAreNotBlocked(String text) {
        assertThat(filter.containsForbiddenWord(text)).isFalse();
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
