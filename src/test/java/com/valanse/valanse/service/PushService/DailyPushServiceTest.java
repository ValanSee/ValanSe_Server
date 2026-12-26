package com.valanse.valanse.service.PushService;

import com.valanse.valanse.domain.Attendance;
import com.valanse.valanse.domain.Member;
import com.valanse.valanse.domain.MemberPushSetting;
import com.valanse.valanse.domain.PushDevice;
import com.valanse.valanse.domain.PushOutbox;
import com.valanse.valanse.domain.enums.PushPlatform;
import com.valanse.valanse.domain.enums.PushStatus;
import com.valanse.valanse.domain.enums.PushType;
import com.valanse.valanse.domain.enums.Role;
import com.valanse.valanse.domain.enums.SocialType;
import com.valanse.valanse.repository.AttendanceRepository;
import com.valanse.valanse.repository.MemberPushSettingRepository;
import com.valanse.valanse.repository.MemberRepository;
import com.valanse.valanse.repository.PushDeviceRepository;
import com.valanse.valanse.repository.PushOutboxRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
@Import(DailyPushServiceTest.FixedClockConfig.class)
class DailyPushServiceTest {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 13);
    private static final LocalDateTime CONSENTED = LocalDateTime.of(2026, 12, 1, 0, 0);

    static class MutableClock extends Clock {
        volatile Instant instant = ZonedDateTime.of(2026, 12, 13, 20, 0, 0, 0, KST).toInstant();

        @Override public ZoneId getZone() { return KST; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(instant, zone); }
        @Override public Instant instant() { return instant; }
    }

    @TestConfiguration
    static class FixedClockConfig {
        @Bean
        @Primary
        MutableClock mutableClock() {
            return new MutableClock();
        }
    }

    @Autowired private DailyPushService service;
    @Autowired private PushOutboxRepository outboxRepository;
    @Autowired private MemberPushSettingRepository settingRepository;
    @Autowired private PushDeviceRepository deviceRepository;
    @Autowired private AttendanceRepository attendanceRepository;
    @Autowired private MemberRepository memberRepository;
    @Autowired private PlatformTransactionManager transactionManager;

    @BeforeEach
    void setUp() {
        cleanUp();
    }

    @AfterEach
    void tearDown() {
        cleanUp();
    }

    @Test
    void 매일알림_켠_회원만_쌓인다() {
        Member on = saveMember("on", false);
        Member off = saveMember("off", false);
        saveSetting(on, true, CONSENTED);
        saveSetting(off, false, CONSENTED);
        saveMember("no-setting", false);

        int queued = service.enqueueToday();

        assertThat(queued).isEqualTo(1);
        List<PushOutbox> rows = outboxRepository.findAll();
        assertThat(rows).hasSize(1);
        PushOutbox row = rows.get(0);
        assertThat(row.getType()).isEqualTo(PushType.DAILY);
        assertThat(row.getMemberId()).isEqualTo(on.getId());
        assertThat(row.getDeviceId()).isNull();
        assertThat(row.getTitle()).isEqualTo("발란세");
        assertThat(row.getLink()).isEqualTo("/?from=push&type=daily");
        assertThat(row.getGroupKey()).isEqualTo("DAILY:2026-12-13:M" + on.getId());
        assertThat(row.getDedupeKey()).isEqualTo("DAILY:2026-12-13:M" + on.getId());
        assertThat(row.getStatus()).isEqualTo(PushStatus.PENDING);
        // 20:00 KST = 11:00 UTC
        assertThat(row.getSendAfter()).isEqualTo(LocalDateTime.of(2026, 12, 13, 11, 0));
    }

    @Test
    void 동의시각_없으면_제외() {
        Member noConsent = saveMember("no-consent", false);
        saveSetting(noConsent, true, null);
        saveDevice("guest-no-consent", null, true, null);

        assertThat(service.enqueueToday()).isZero();
        assertThat(outboxRepository.findAll()).isEmpty();
    }

    @Test
    void 오늘_출석한_회원은_제외() {
        Member attended = saveMember("attended", false);
        Member notYet = saveMember("not-yet", false);
        saveSetting(attended, true, CONSENTED);
        saveSetting(notYet, true, CONSENTED);
        saveAttendance(attended, TODAY);

        assertThat(service.enqueueToday()).isEqualTo(1);
        assertThat(outboxRepository.findAll().get(0).getMemberId()).isEqualTo(notYet.getId());
    }

    @Test
    void 연속_5일이면_출석_5일째_문구() {
        Member member = saveMember("streak5", false);
        saveSetting(member, true, CONSENTED);
        for (int i = 1; i <= 5; i++) {
            saveAttendance(member, TODAY.minusDays(i));
        }
        // 끊긴 뒤의 옛 출석은 세지 않는다
        saveAttendance(member, TODAY.minusDays(7));

        service.enqueueToday();

        assertThat(outboxRepository.findAll().get(0).getBody())
                .isEqualTo("오늘의 밸런스 나왔어요 · 출석 5일째, 오늘도 이어가세요");
    }

    @Test
    void 연속_0일이면_기본_문구() {
        Member member = saveMember("streak0", false);
        saveSetting(member, true, CONSENTED);
        // 어제 출석이 없으면 그제까지 이어져 있어도 0
        saveAttendance(member, TODAY.minusDays(2));

        service.enqueueToday();

        assertThat(outboxRepository.findAll().get(0).getBody())
                .isEqualTo("오늘의 밸런스 나왔어요. 지금 투표해 보세요");
    }

    @Test
    void 비회원_기기는_기기단위로_쌓인다() {
        PushDevice guest = saveDevice("guest-on", null, true, CONSENTED);
        saveDevice("guest-off", null, false, CONSENTED);

        assertThat(service.enqueueToday()).isEqualTo(1);

        PushOutbox row = outboxRepository.findAll().get(0);
        assertThat(row.getType()).isEqualTo(PushType.DAILY);
        assertThat(row.getMemberId()).isNull();
        assertThat(row.getDeviceId()).isEqualTo(guest.getId());
        assertThat(row.getBody()).isEqualTo("오늘의 밸런스 나왔어요. 지금 투표해 보세요");
        assertThat(row.getDedupeKey()).isEqualTo("DAILY:2026-12-13:D" + guest.getId());
    }

    @Test
    void 회원에_연결된_기기는_기기단위로_쌓지_않는다() {
        Member member = saveMember("linked", false);
        saveSetting(member, true, CONSENTED);
        saveDevice("linked-device", member.getId(), true, CONSENTED);

        assertThat(service.enqueueToday()).isEqualTo(1);
        List<PushOutbox> rows = outboxRepository.findAll();
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).getMemberId()).isEqualTo(member.getId());
        assertThat(rows.get(0).getDeviceId()).isNull();
    }

    @Test
    void 탈퇴_봇_회원은_제외() {
        Member bot = saveMember("bot", true);
        Member withdrawn = saveMember("withdrawn", false);
        saveSetting(bot, true, CONSENTED);
        saveSetting(withdrawn, true, CONSENTED);
        inTransaction(() -> {
            Member m = memberRepository.findById(withdrawn.getId()).orElseThrow();
            m.softDelete();
            return memberRepository.save(m);
        });

        assertThat(service.enqueueToday()).isZero();
        assertThat(outboxRepository.findAll()).isEmpty();
    }

    @Test
    void 같은날_두번_돌아도_한번만_쌓인다() {
        Member member = saveMember("twice", false);
        saveSetting(member, true, CONSENTED);
        saveDevice("guest-twice", null, true, CONSENTED);

        assertThat(service.enqueueToday()).isEqualTo(2);
        assertThat(service.enqueueToday()).isZero();

        assertThat(outboxRepository.findAll()).hasSize(2);
    }

    @Test
    void 기기가_없는_회원도_행은_쌓는다() {
        Member member = saveMember("no-device", false);
        saveSetting(member, true, CONSENTED);

        assertThat(service.enqueueToday()).isEqualTo(1);
    }

    private Member saveMember(String socialId, boolean isBot) {
        return inTransaction(() -> memberRepository.save(Member.builder()
                .socialId(socialId)
                .email(socialId + "@example.com")
                .name(socialId)
                .nickname(socialId)
                .role(Role.USER)
                .socialType(SocialType.KAKAO)
                .isBot(isBot)
                .build()));
    }

    private void saveSetting(Member member, boolean dailyEnabled, LocalDateTime consentedAt) {
        settingRepository.save(MemberPushSetting.builder()
                .memberId(member.getId())
                .dailyEnabled(dailyEnabled)
                .dailyConsentedAt(consentedAt)
                .build());
    }

    private PushDevice saveDevice(String token, Long memberId, boolean dailyEnabled, LocalDateTime consentedAt) {
        return deviceRepository.save(PushDevice.builder()
                .token(token)
                .platform(PushPlatform.ANDROID)
                .memberId(memberId)
                .dailyEnabled(dailyEnabled)
                .dailyConsentedAt(consentedAt)
                .lastSeenAt(LocalDateTime.of(2026, 12, 13, 0, 0))
                .build());
    }

    private void saveAttendance(Member member, LocalDate date) {
        inTransaction(() -> attendanceRepository.save(Attendance.builder()
                .member(memberRepository.getReferenceById(member.getId()))
                .attendDate(date)
                .point(0)
                .build()));
    }

    private void cleanUp() {
        inTransaction(() -> {
            outboxRepository.deleteAllInBatch();
            deviceRepository.deleteAllInBatch();
            settingRepository.deleteAllInBatch();
            attendanceRepository.deleteAllInBatch();
            memberRepository.deleteAllInBatch();
            return null;
        });
    }

    private <T> T inTransaction(Supplier<T> supplier) {
        return new TransactionTemplate(transactionManager).execute(status -> supplier.get());
    }
}
