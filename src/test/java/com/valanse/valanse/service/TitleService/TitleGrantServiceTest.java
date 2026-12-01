package com.valanse.valanse.service.TitleService;

import com.valanse.valanse.domain.Member;
import com.valanse.valanse.domain.MemberProfile;
import com.valanse.valanse.domain.MemberProfileTitle;
import com.valanse.valanse.domain.Title;
import com.valanse.valanse.repository.MemberProfileRepository;
import com.valanse.valanse.repository.MemberProfileTitleRepository;
import com.valanse.valanse.repository.TitleRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TitleGrantServiceTest {

    private static final String CODE = "STREAK_DAILY_VOTE_7";

    @Mock
    private TitleRepository titleRepository;
    @Mock
    private MemberProfileRepository memberProfileRepository;
    @Mock
    private MemberProfileTitleRepository memberProfileTitleRepository;

    private TitleGrantService service;
    private Member member;
    private MemberProfile profile;
    private Title title;

    @BeforeEach
    void setUp() {
        // 2026-11-29 12:00 KST = 03:00 UTC
        Clock clock = Clock.fixed(Instant.parse("2026-11-29T03:00:00Z"), ZoneId.of("Asia/Seoul"));
        service = new TitleGrantService(titleRepository, memberProfileRepository, memberProfileTitleRepository, clock);
        member = Member.builder().id(1L).build();
        profile = MemberProfile.builder().id(10L).member(member).build();
        title = Title.builder().id(100L).code(CODE).build();
    }

    @Test
    @DisplayName("처음이면 칭호를 부여한다")
    void 처음이면_칭호를_부여한다() {
        when(memberProfileRepository.findByMemberId(1L)).thenReturn(Optional.of(profile));
        when(titleRepository.findByCode(CODE)).thenReturn(Optional.of(title));
        when(memberProfileTitleRepository.findByMemberProfileIdAndTitleId(10L, 100L)).thenReturn(Optional.empty());

        Optional<Title> result = service.grantIfAbsent(member, CODE);

        assertThat(result).containsSame(title);
        ArgumentCaptor<MemberProfileTitle> captor = ArgumentCaptor.forClass(MemberProfileTitle.class);
        verify(memberProfileTitleRepository).save(captor.capture());
        assertThat(captor.getValue().isEquipped()).isFalse();
        assertThat(captor.getValue().getAcquiredAt()).isEqualTo(LocalDateTime.of(2026, 11, 29, 3, 0));
    }

    @Test
    @DisplayName("이미 있으면 다시 주지 않는다")
    void 이미_있으면_다시_주지_않는다() {
        when(memberProfileRepository.findByMemberId(1L)).thenReturn(Optional.of(profile));
        when(titleRepository.findByCode(CODE)).thenReturn(Optional.of(title));
        when(memberProfileTitleRepository.findByMemberProfileIdAndTitleId(10L, 100L))
                .thenReturn(Optional.of(MemberProfileTitle.builder().build()));

        assertThat(service.grantIfAbsent(member, CODE)).isEmpty();
        verify(memberProfileTitleRepository, never()).save(any());
    }

    @Test
    @DisplayName("프로필이 없으면 주지 않는다")
    void 프로필이_없으면_주지_않는다() {
        when(memberProfileRepository.findByMemberId(1L)).thenReturn(Optional.empty());

        assertThat(service.grantIfAbsent(member, CODE)).isEmpty();
        verify(memberProfileTitleRepository, never()).save(any());
    }

    @Test
    @DisplayName("봇이면 주지 않는다")
    void 봇이면_주지_않는다() {
        Member bot = Member.builder().id(2L).isBot(true).build();

        assertThat(service.grantIfAbsent(bot, CODE)).isEmpty();
        verify(memberProfileTitleRepository, never()).save(any());
    }

    @Test
    @DisplayName("칭호 코드가 없으면 빈값")
    void 칭호_코드가_없으면_빈값() {
        when(memberProfileRepository.findByMemberId(1L)).thenReturn(Optional.of(profile));
        when(titleRepository.findByCode(CODE)).thenReturn(Optional.empty());

        assertThat(service.grantIfAbsent(member, CODE)).isEmpty();
        verify(memberProfileTitleRepository, never()).save(any());
    }

    @Test
    @DisplayName("비활성 칭호면 빈값")
    void 비활성_칭호면_빈값() {
        Title inactive = Title.builder().id(100L).code(CODE).active(false).build();
        when(memberProfileRepository.findByMemberId(1L)).thenReturn(Optional.of(profile));
        when(titleRepository.findByCode(CODE)).thenReturn(Optional.of(inactive));

        assertThat(service.grantIfAbsent(member, CODE)).isEmpty();
        verify(memberProfileTitleRepository, never()).save(any());
    }
}
