package com.valanse.valanse.service.ContentSeedService;

import com.valanse.valanse.domain.Member;
import com.valanse.valanse.domain.MemberProfile;
import com.valanse.valanse.domain.enums.Age;
import com.valanse.valanse.domain.enums.Gender;

// 프롬프트 작성에 필요한 봇 페르소나 정보. 호출자가 Member/MemberProfile로부터 조립한다.
public record BotPersonaContext(
        String nickname,
        Gender gender,
        Age age,
        String mbti,
        String interestHint,
        String toneExample
) {

    // 관리자 수동 배치 경로와 자동 단건 경로가 같은 페르소나 규칙을 쓰도록 조립을 한곳에 둔다.
    static BotPersonaContext of(Member bot) {
        MemberProfile profile = bot.getProfile();
        if (profile == null) {
            throw new IllegalStateException("봇 회원 " + bot.getId() + "에 프로필이 없습니다.");
        }
        BotPersonaCatalog.BotPersonaTraits traits = BotPersonaCatalog.traitsFor(bot.getSocialId());
        return new BotPersonaContext(
                bot.getNickname(), profile.getGender(), profile.getAge(), profile.getMbti(),
                traits.interestHint(), traits.toneExample());
    }
}
