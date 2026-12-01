package com.valanse.valanse.repository;

import com.valanse.valanse.domain.Attendance;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;

/**
 * 출석 기록(Attendance)을 조회하고 저장하는 Spring Data JPA 리포지토리 코드입니다.
 */
public interface AttendanceRepository extends JpaRepository<Attendance, Long> {

    boolean existsByMember_IdAndAttendDate(Long memberId, LocalDate attendDate);

    @Query("select a.attendDate from Attendance a "
            + "where a.member.id = :memberId and a.attendDate between :from and :to "
            + "order by a.attendDate desc")
    List<LocalDate> findAttendDatesBetween(@Param("memberId") Long memberId,
                                           @Param("from") LocalDate from,
                                           @Param("to") LocalDate to);

    /** before 이하인 출석 날짜를 최신순으로 pageable이 지정한 만큼 돌려준다. 연속 일수를 페이지 단위로 셀 때 쓴다. */
    @Query("select a.attendDate from Attendance a "
            + "where a.member.id = :memberId and a.attendDate <= :before "
            + "order by a.attendDate desc")
    List<LocalDate> findAttendDatesUpTo(@Param("memberId") Long memberId,
                                        @Param("before") LocalDate before,
                                        Pageable pageable);
}
