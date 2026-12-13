package com.valanse.valanse.repository;

import com.valanse.valanse.domain.MemberPushSetting;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

public interface MemberPushSettingRepository extends JpaRepository<MemberPushSetting, Long> {

    /** 매일 알림 대상 회원 id(켜짐 + 동의 기록 있음 + 탈퇴·봇 아님). */
    @Query("select s.memberId from MemberPushSetting s, Member m "
            + "where m.id = s.memberId and s.dailyEnabled = true and s.dailyConsentedAt is not null "
            + "and m.deletedAt is null and m.isBot = false order by s.memberId")
    List<Long> findDailyTargetMemberIds();
}
