package com.valanse.valanse.dto.MemberProfile;

import com.valanse.valanse.domain.enums.Age;
import com.valanse.valanse.domain.enums.Gender;
import com.valanse.valanse.domain.enums.MbtiIe;
import com.valanse.valanse.common.message.MemberErrorMessage;
import com.valanse.valanse.domain.enums.MbtiTf;

/**
 * MemberProfileRequest API 요청 값을 전달하는 DTO 코드입니다.
 * 닉네임만 필수이고 성별·나이·MBTI는 선택 입력이다 (App Store 5.1.1(v): 핵심 기능에 필요 없는 개인정보를 필수로 받지 않음).
 */
public record MemberProfileRequest(
        String nickname,
        Gender gender,
        Age age,
        MbtiIe mbtiIe,
        MbtiTf mbtiTf,
        String mbti
) {
    /** MBTI 를 하나도 입력하지 않았는지 (mbtiIe·mbtiTf·mbti 모두 비어 있음) */
    public boolean hasNoMbti() {
        return mbtiIe == null && mbtiTf == null && (mbti == null || mbti.isBlank());
    }

    /**
     * MBTI 는 비워 두거나, 입력하려면 IE·TF·4자리 MBTI 를 모두 채워야 한다.
     * 문제가 없으면 null, 있으면 해당 에러 메시지를 돌려준다.
     */
    public MemberErrorMessage mbtiError() {
        if (hasNoMbti()) {
            return null;
        }
        if (mbtiIe == null || mbtiTf == null) {
            return MemberErrorMessage.MBTI_REQUIRED;
        }
        if (mbti == null || mbti.length() != 4) {
            return MemberErrorMessage.MBTI_INVALID_LENGTH;
        }
        return null;
    }
}