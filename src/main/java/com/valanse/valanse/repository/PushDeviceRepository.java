package com.valanse.valanse.repository;

import com.valanse.valanse.domain.PushDevice;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface PushDeviceRepository extends JpaRepository<PushDevice, Long> {

    Optional<PushDevice> findByToken(String token);

    List<PushDevice> findAllByMemberId(Long memberId);

    /** 매일 알림 대상 비회원 기기(연결 회원 없음 + 켜짐 + 동의 기록 있음). */
    List<PushDevice> findAllByMemberIdIsNullAndDailyEnabledTrueAndDailyConsentedAtIsNotNull();
}
