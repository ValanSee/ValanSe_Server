package com.valanse.valanse.service.TitleService;

import com.valanse.valanse.domain.Member;
import com.valanse.valanse.domain.MemberProfile;
import com.valanse.valanse.domain.MemberProfileTitle;
import com.valanse.valanse.domain.Title;
import com.valanse.valanse.repository.MemberProfileRepository;
import com.valanse.valanse.repository.MemberProfileTitleRepository;
import com.valanse.valanse.repository.TitleRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Optional;

/**
 * 업적 달성 시 칭호를 자동 지급하는 서비스입니다.
 * 호출자의 트랜잭션에 참여하므로 예외를 던지지 않도록 모든 조건을 사전 확인합니다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TitleGrantService {

    private final TitleRepository titleRepository;
    private final MemberProfileRepository memberProfileRepository;
    private final MemberProfileTitleRepository memberProfileTitleRepository;
    private final Clock clock;

    /**
     * 칭호를 아직 보유하지 않았다면 지급하고, 새로 지급한 칭호를 반환합니다. 지급하지 않으면 빈 값입니다.
     */
    @Transactional
    public Optional<Title> grantIfAbsent(Member member, String titleCode) {
        if (member == null || member.isBot() || member.getDeletedAt() != null) {
            return Optional.empty();
        }

        Optional<MemberProfile> profile = memberProfileRepository.findByMemberId(member.getId());
        if (profile.isEmpty()) {
            return Optional.empty();
        }

        Optional<Title> title = titleRepository.findByCode(titleCode);
        if (title.isEmpty() || !title.get().isActive()) {
            log.warn("지급할 칭호를 찾을 수 없거나 비활성입니다. code={}", titleCode);
            return Optional.empty();
        }

        if (memberProfileTitleRepository
                .findByMemberProfileIdAndTitleId(profile.get().getId(), title.get().getId())
                .isPresent()) {
            return Optional.empty();
        }

        memberProfileTitleRepository.save(MemberProfileTitle.builder()
                .memberProfile(profile.get())
                .title(title.get())
                .equipped(false)
                .acquiredAt(LocalDateTime.now(clock.withZone(ZoneOffset.UTC)))
                .build());
        return title;
    }
}
