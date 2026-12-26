package com.valanse.valanse.controller;

import com.valanse.valanse.domain.Member;
import com.valanse.valanse.domain.MemberPushSetting;
import com.valanse.valanse.domain.PushDevice;
import com.valanse.valanse.domain.enums.PushPlatform;
import com.valanse.valanse.domain.enums.Role;
import com.valanse.valanse.domain.enums.SocialType;
import com.valanse.valanse.repository.MemberPushSettingRepository;
import com.valanse.valanse.repository.MemberRepository;
import com.valanse.valanse.repository.PushDeviceRepository;
import com.valanse.valanse.repository.PushOutboxRepository;
import com.valanse.valanse.service.MemberService.MemberService;
import com.valanse.valanse.service.PushService.DailyPushService;
import com.valanse.valanse.service.RefreshTokenService.RefreshTokenServiceImpl;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 푸시 기기 등록·알림 설정 API 를 H2 + MockMvc 로 검증합니다. 시계는 2026-12-13 10:00 KST(= 01:00 UTC)로 고정합니다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class PushControllerTest {

    private static final LocalDateTime NOW_UTC = LocalDateTime.of(2026, 12, 13, 1, 0, 0);

    @TestConfiguration
    static class FixedClockConfig {
        @Bean
        @Primary
        Clock fixedClock() {
            return Clock.fixed(Instant.parse("2026-12-13T01:00:00Z"), ZoneId.of("Asia/Seoul"));
        }
    }

    @Autowired private MockMvc mockMvc;
    @Autowired private MemberRepository memberRepository;
    @Autowired private PushDeviceRepository deviceRepository;
    @Autowired private MemberPushSettingRepository settingRepository;
    @Autowired private MemberService memberService;
    @Autowired private PushOutboxRepository outboxRepository;
    @Autowired private DailyPushService dailyPushService;
    @MockitoBean private RefreshTokenServiceImpl refreshTokenService;

    private Member saveMember() {
        String id = "push-" + System.nanoTime();
        return memberRepository.saveAndFlush(Member.builder().socialId(id).email(id + "@example.com")
                .name(id).nickname("n" + System.nanoTime() % 100000).role(Role.USER).socialType(SocialType.KAKAO).build());
    }

    private MockHttpServletRequestBuilder withUser(MockHttpServletRequestBuilder builder, Member member) {
        return member == null ? builder : builder.with(user(member.getId().toString()));
    }

    private void register(Member member, String token) throws Exception {
        mockMvc.perform(withUser(put("/push/devices"), member)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"" + token + "\",\"platform\":\"ANDROID\",\"appVersion\":25}"))
                .andExpect(status().isOk());
    }

    private PushDevice saveDevice(String token, Long memberId, boolean daily, LocalDateTime consentedAt) {
        return deviceRepository.saveAndFlush(PushDevice.builder().token(token).platform(PushPlatform.ANDROID)
                .memberId(memberId).dailyEnabled(daily).dailyConsentedAt(consentedAt)
                .lastSeenAt(NOW_UTC.minusDays(3)).build());
    }

    @Test
    @DisplayName("비로그인_등록은_회원연결_없이_저장된다")
    void 비로그인_등록은_회원연결_없이_저장된다() throws Exception {
        mockMvc.perform(put("/push/devices").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"tok-anon\",\"platform\":\"IOS\",\"appVersion\":3}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deviceId").isNumber());

        PushDevice device = deviceRepository.findByToken("tok-anon").orElseThrow();
        assertThat(device.getMemberId()).isNull();
        assertThat(device.getPlatform()).isEqualTo(PushPlatform.IOS);
        assertThat(device.getAppVersion()).isEqualTo(3);
        assertThat(device.getLastSeenAt()).isEqualTo(NOW_UTC);
    }

    @Test
    @DisplayName("로그인_등록은_회원에_연결된다")
    void 로그인_등록은_회원에_연결된다() throws Exception {
        Member me = saveMember();
        register(me, "tok-me");

        assertThat(deviceRepository.findByToken("tok-me").orElseThrow().getMemberId()).isEqualTo(me.getId());
    }

    @Test
    @DisplayName("같은_토큰을_다른_회원이_등록하면_소유가_바뀐다")
    void 같은_토큰을_다른_회원이_등록하면_소유가_바뀐다() throws Exception {
        Member first = saveMember();
        Member second = saveMember();
        register(first, "tok-shared");
        register(second, "tok-shared");

        assertThat(deviceRepository.findAll().stream().filter(d -> d.getToken().equals("tok-shared"))).hasSize(1);
        assertThat(deviceRepository.findByToken("tok-shared").orElseThrow().getMemberId()).isEqualTo(second.getId());
    }

    @Test
    @DisplayName("처음_로그인하면_기기의_매일설정을_회원설정으로_가져온다")
    void 처음_로그인하면_기기의_매일설정을_회원설정으로_가져온다() throws Exception {
        Member me = saveMember();
        LocalDateTime consented = NOW_UTC.minusDays(2);
        saveDevice("tok-had-daily", null, true, consented);

        register(me, "tok-had-daily");

        MemberPushSetting setting = settingRepository.findById(me.getId()).orElseThrow();
        assertThat(setting.isDailyEnabled()).isTrue();
        assertThat(setting.getDailyConsentedAt()).isEqualTo(consented);
        assertThat(setting.isCommentEnabled()).isTrue();
        assertThat(setting.isReplyEnabled()).isTrue();
    }

    @Test
    @DisplayName("daily_켜면_동의시각_끄면_철회시각")
    void daily_켜면_동의시각_끄면_철회시각() throws Exception {
        Member me = saveMember();

        mockMvc.perform(withUser(put("/push/settings"), me).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"daily\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.daily").value(true))
                .andExpect(jsonPath("$.comment").value(true))
                .andExpect(jsonPath("$.reply").value(true))
                .andExpect(jsonPath("$.dailyChangedAt").value("2026-12-13T10:00:00+09:00"));
        MemberPushSetting on = settingRepository.findById(me.getId()).orElseThrow();
        assertThat(on.getDailyConsentedAt()).isEqualTo(NOW_UTC);

        mockMvc.perform(withUser(put("/push/settings"), me).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"daily\":true}"))
                .andExpect(jsonPath("$.dailyChangedAt").value(nullValue()));

        mockMvc.perform(withUser(put("/push/settings"), me).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"daily\":false,\"comment\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.daily").value(false))
                .andExpect(jsonPath("$.comment").value(false))
                .andExpect(jsonPath("$.dailyChangedAt").value("2026-12-13T10:00:00+09:00"));
        MemberPushSetting off = settingRepository.findById(me.getId()).orElseThrow();
        assertThat(off.getDailyWithdrawnAt()).isEqualTo(NOW_UTC);
        assertThat(off.isCommentEnabled()).isFalse();

        mockMvc.perform(withUser(get("/push/settings"), me))
                .andExpect(jsonPath("$.daily").value(false))
                .andExpect(jsonPath("$.comment").value(false))
                .andExpect(jsonPath("$.reply").value(true));
    }

    @Test
    @DisplayName("비회원 설정은 기기에 저장되고 daily만 응답한다")
    void 비회원_설정은_기기에_저장된다() throws Exception {
        saveDevice("tok-guest", null, false, null);

        mockMvc.perform(put("/push/settings").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"tok-guest\",\"daily\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.daily").value(true))
                .andExpect(jsonPath("$.comment").doesNotExist())
                .andExpect(jsonPath("$.dailyChangedAt").value("2026-12-13T10:00:00+09:00"));
        PushDevice device = deviceRepository.findByToken("tok-guest").orElseThrow();
        assertThat(device.isDailyEnabled()).isTrue();
        assertThat(device.getDailyConsentedAt()).isEqualTo(NOW_UTC);

        mockMvc.perform(get("/push/settings").param("token", "tok-guest"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.daily").value(true))
                .andExpect(jsonPath("$.comment").doesNotExist());
        mockMvc.perform(get("/push/settings").param("token", "unknown"))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/push/settings"))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("회원 설정 행이 없으면 GET 은 기본값을 돌려준다")
    void 설정_행이_없으면_기본값() throws Exception {
        Member me = saveMember();

        mockMvc.perform(withUser(get("/push/settings"), me))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.daily").value(false))
                .andExpect(jsonPath("$.comment").value(true))
                .andExpect(jsonPath("$.reply").value(true));
        assertThat(settingRepository.findById(me.getId())).isEmpty();
    }

    @Test
    @DisplayName("비회원은_댓글설정을_바꿀_수_없다")
    void 비회원은_댓글설정을_바꿀_수_없다() throws Exception {
        saveDevice("tok-guest2", null, false, null);

        mockMvc.perform(put("/push/settings").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"tok-guest2\",\"comment\":false}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(put("/push/settings").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"tok-guest2\",\"reply\":false}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("탈퇴하면_기기연결과_설정이_지워진다")
    void 탈퇴하면_기기연결과_설정이_지워진다() throws Exception {
        Member me = saveMember();
        register(me, "tok-withdraw");
        settingRepository.saveAndFlush(MemberPushSetting.builder().memberId(me.getId()).build());

        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(me.getId().toString(), "dummy"));
        try {
            memberService.deleteMemberById();
        } finally {
            SecurityContextHolder.clearContext();
        }

        assertThat(deviceRepository.findByToken("tok-withdraw").orElseThrow().getMemberId()).isNull();
        assertThat(settingRepository.findById(me.getId())).isEmpty();
    }

    @Test
    @DisplayName("비로그인으로_다시_등록하면_회원연결이_끊긴다")
    void 비로그인으로_다시_등록하면_회원연결이_끊긴다() throws Exception {
        Member me = saveMember();
        register(me, "tok-relogout");
        register(null, "tok-relogout");

        assertThat(deviceRepository.findByToken("tok-relogout").orElseThrow().getMemberId()).isNull();
    }

    @Test
    @DisplayName("DELETE /push/devices/member 는 연결을 끊고 204")
    void 로그아웃_연결해제() throws Exception {
        Member me = saveMember();
        register(me, "tok-logout");

        mockMvc.perform(delete("/push/devices/member").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"tok-logout\"}"))
                .andExpect(status().isNoContent());
        assertThat(deviceRepository.findByToken("tok-logout").orElseThrow().getMemberId()).isNull();
    }

    @Test
    @DisplayName("토큰이나 플랫폼이 없으면 400")
    void 필수값_검증() throws Exception {
        mockMvc.perform(put("/push/devices").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"\",\"platform\":\"IOS\"}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(put("/push/devices").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"x\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("다른 회원이 보낸 해제 요청은 연결을 끊지 못한다")
    void 다른_회원의_기기는_해제할_수_없다() throws Exception {
        Member owner = saveMember();
        Member other = saveMember();
        register(owner, "tok-owned");

        mockMvc.perform(delete("/push/devices/member").with(user(other.getId().toString()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"tok-owned\"}"))
                .andExpect(status().isNoContent());
        assertThat(deviceRepository.findByToken("tok-owned").orElseThrow().getMemberId()).isEqualTo(owner.getId());

        mockMvc.perform(delete("/push/devices/member").with(user(owner.getId().toString()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"tok-owned\"}"))
                .andExpect(status().isNoContent());
        assertThat(deviceRepository.findByToken("tok-owned").orElseThrow().getMemberId()).isNull();
    }

    @Test
    @DisplayName("비로그인은 회원 소유 기기의 설정을 조회·변경할 수 없다")
    void 비로그인은_회원_기기_설정에_접근할_수_없다() throws Exception {
        Member owner = saveMember();
        saveDevice("tok-member-device", owner.getId(), false, null);

        mockMvc.perform(get("/push/settings").param("token", "tok-member-device"))
                .andExpect(status().isForbidden());
        mockMvc.perform(put("/push/settings").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"tok-member-device\",\"daily\":true}"))
                .andExpect(status().isForbidden());
        assertThat(deviceRepository.findByToken("tok-member-device").orElseThrow().isDailyEnabled()).isFalse();
    }

    private void withdraw(Member member) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(member.getId().toString(), "dummy"));
        try {
            memberService.deleteMemberById();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    @DisplayName("회원이 매일 알림을 끄면 토큰으로 준 그 기기의 비회원 동의도 꺼진다")
    void 회원이_매일알림을_끄면_그_기기의_비회원동의도_꺼진다() throws Exception {
        Member me = saveMember();
        Member other = saveMember();
        saveDevice("tok-mine", null, true, NOW_UTC.minusDays(1));
        register(me, "tok-mine");
        saveDevice("tok-others", other.getId(), true, NOW_UTC.minusDays(1));

        mockMvc.perform(withUser(put("/push/settings"), me).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"tok-mine\",\"daily\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.daily").value(false));
        PushDevice mine = deviceRepository.findByToken("tok-mine").orElseThrow();
        assertThat(mine.isDailyEnabled()).isFalse();
        assertThat(mine.getDailyWithdrawnAt()).isEqualTo(NOW_UTC);

        // 다른 회원 소유 기기 토큰은 건드리지 않는다
        mockMvc.perform(withUser(put("/push/settings"), me).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"tok-others\",\"daily\":false}"))
                .andExpect(status().isOk());
        assertThat(deviceRepository.findByToken("tok-others").orElseThrow().isDailyEnabled()).isTrue();
    }

    @Test
    @DisplayName("탈퇴하면 그 회원 기기의 매일 알림 동의도 꺼진다")
    void 탈퇴하면_기기의_매일동의도_꺼진다() throws Exception {
        Member me = saveMember();
        saveDevice("tok-leaving", null, true, NOW_UTC.minusDays(1));
        register(me, "tok-leaving");

        withdraw(me);

        PushDevice device = deviceRepository.findByToken("tok-leaving").orElseThrow();
        assertThat(device.getMemberId()).isNull();
        assertThat(device.isDailyEnabled()).isFalse();
        assertThat(device.getDailyWithdrawnAt()).isEqualTo(NOW_UTC);
    }

    @Test
    @DisplayName("매일 알림을 끈 회원이 로그아웃해도 그 기기로 매일 알림이 쌓이지 않는다")
    void 로그아웃후에도_끈_사람에게는_매일알림이_쌓이지_않는다() throws Exception {
        Member me = saveMember();
        saveDevice("tok-optout", null, true, NOW_UTC.minusDays(1));
        register(me, "tok-optout");
        mockMvc.perform(withUser(put("/push/settings"), me).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"tok-optout\",\"daily\":false}"))
                .andExpect(status().isOk());
        mockMvc.perform(delete("/push/devices/member").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"tok-optout\"}"))
                .andExpect(status().isNoContent());

        dailyPushService.enqueueToday();

        Long deviceId = deviceRepository.findByToken("tok-optout").orElseThrow().getId();
        assertThat(outboxRepository.findAll()).noneMatch(row -> deviceId.equals(row.getDeviceId()));
    }

    @Test
    @DisplayName("토큰이 255자를 넘으면 설정 변경·연결 해제는 400")
    void 토큰_길이_검증() throws Exception {
        String longToken = "t".repeat(256);

        mockMvc.perform(put("/push/settings").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"" + longToken + "\",\"daily\":true}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(delete("/push/devices/member").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"" + longToken + "\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("탈퇴한 회원의 남은 access token 으로는 기기를 등록할 수 없다")
    void 탈퇴한_회원은_기기를_등록할_수_없다() throws Exception {
        Member me = saveMember();
        me.softDelete();
        memberRepository.saveAndFlush(me);

        mockMvc.perform(withUser(put("/push/devices"), me)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"tok-ghost\",\"platform\":\"ANDROID\",\"appVersion\":25}"))
                .andExpect(status().isForbidden());
        assertThat(deviceRepository.findByToken("tok-ghost")).isEmpty();
        assertThat(settingRepository.findById(me.getId())).isEmpty();
    }
}
