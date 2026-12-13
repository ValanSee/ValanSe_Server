package com.valanse.valanse.repository;

import com.valanse.valanse.domain.MemberPushSetting;
import com.valanse.valanse.domain.PushDevice;
import com.valanse.valanse.domain.PushOutbox;
import com.valanse.valanse.domain.enums.PushPlatform;
import com.valanse.valanse.domain.enums.PushStatus;
import com.valanse.valanse.domain.enums.PushType;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class PushRepositoryTest {

    @Autowired
    private PushDeviceRepository deviceRepository;
    @Autowired
    private MemberPushSettingRepository settingRepository;
    @Autowired
    private PushOutboxRepository outboxRepository;

    private PushDevice device(String token, Long memberId, boolean daily, LocalDateTime consentedAt) {
        return deviceRepository.saveAndFlush(PushDevice.builder()
                .token(token).platform(PushPlatform.ANDROID).memberId(memberId)
                .dailyEnabled(daily).dailyConsentedAt(consentedAt)
                .lastSeenAt(LocalDateTime.now()).build());
    }

    private PushOutbox outbox(String dedupeKey, String groupKey, PushStatus status, LocalDateTime sendAfter) {
        return outboxRepository.saveAndFlush(PushOutbox.builder()
                .type(PushType.COMMENT).memberId(1L).groupKey(groupKey)
                .title("발란세").body("본문").link("/poll/1")
                .sendAfter(sendAfter).status(status).attempts(0).bundleCount(1)
                .dedupeKey(dedupeKey).build());
    }

    @Test
    void 기기_조회_메서드가_동작한다() {
        LocalDateTime now = LocalDateTime.now();
        device("t-member", 10L, false, null);
        device("t-anon-yes", null, true, now);
        device("t-anon-no-consent", null, true, null);
        device("t-anon-disabled", null, false, now);

        assertThat(deviceRepository.findByToken("t-member")).isPresent();
        assertThat(deviceRepository.findByToken("none")).isEmpty();
        assertThat(deviceRepository.findAllByMemberId(10L)).hasSize(1);
        assertThat(deviceRepository.findAllByMemberIdIsNullAndDailyEnabledTrueAndDailyConsentedAtIsNotNull())
                .extracting(PushDevice::getToken).containsExactly("t-anon-yes");
    }

    @Test
    void 기기_토큰은_유니크다() {
        device("dup", null, false, null);
        assertThatThrownBy(() -> device("dup", null, false, null))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void 설정은_memberId가_PK이고_기본값을_가진다() {
        settingRepository.saveAndFlush(MemberPushSetting.builder().memberId(5L).build());

        MemberPushSetting s = settingRepository.findById(5L).orElseThrow();
        assertThat(s.isDailyEnabled()).isFalse();
        assertThat(s.isCommentEnabled()).isTrue();
        assertThat(s.isReplyEnabled()).isTrue();
        assertThat(s.getDailyConsentedAt()).isNull();
    }

    @Test
    void 대기열_조회_메서드가_동작한다() {
        LocalDateTime now = LocalDateTime.of(2026, 12, 13, 10, 0);
        outbox("k1", "G1", PushStatus.PENDING, now.minusMinutes(5));
        outbox("k2", "G1", PushStatus.SENT, now.minusMinutes(10));
        outbox("k3", "G2", PushStatus.PENDING, now.minusMinutes(20));
        outbox("k4", "G3", PushStatus.PENDING, now.plusMinutes(1));

        outbox("k5", "G3", PushStatus.PENDING, now.minusMinutes(1));
        assertThat(outboxRepository.findFirstByGroupKeyAndStatusAndSendAfterAfterOrderBySendAfterDesc(
                "G1", PushStatus.PENDING, now.minusMinutes(6)))
                .get().extracting(PushOutbox::getDedupeKey).isEqualTo("k1");
        // 발송 차례가 된(send_after <= 기준) 행은 묶기 대상이 아니다
        assertThat(outboxRepository.findFirstByGroupKeyAndStatusAndSendAfterAfterOrderBySendAfterDesc(
                "G1", PushStatus.PENDING, now)).isEmpty();
        assertThat(outboxRepository.findFirstByGroupKeyAndStatusAndSendAfterAfterOrderBySendAfterDesc(
                "G3", PushStatus.PENDING, now))
                .get().extracting(PushOutbox::getDedupeKey).isEqualTo("k4");
        assertThat(outboxRepository.findFirstByGroupKeyAndStatusAndSendAfterAfterOrderBySendAfterDesc(
                "G1", PushStatus.FAILED, now.minusHours(1))).isEmpty();
        assertThat(outboxRepository.existsByDedupeKey("k2")).isTrue();
        assertThat(outboxRepository.existsByDedupeKey("zz")).isFalse();

        List<PushOutbox> due = outboxRepository.findDue(now, PageRequest.of(0, 10));
        assertThat(due).extracting(PushOutbox::getDedupeKey).containsExactly("k3", "k1", "k5");
        assertThat(outboxRepository.findDue(now, PageRequest.of(0, 1))).hasSize(1);
    }

    @Test
    void dedupeKey는_유니크다() {
        outbox("same", "G1", PushStatus.PENDING, LocalDateTime.now());
        assertThatThrownBy(() -> outbox("same", "G2", PushStatus.PENDING, LocalDateTime.now()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}
