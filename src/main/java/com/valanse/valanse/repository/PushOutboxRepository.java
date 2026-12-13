package com.valanse.valanse.repository;

import com.valanse.valanse.domain.PushOutbox;
import com.valanse.valanse.domain.enums.PushStatus;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface PushOutboxRepository extends JpaRepository<PushOutbox, Long> {

    Optional<PushOutbox> findFirstByGroupKeyAndStatus(String groupKey, PushStatus status);

    boolean existsByDedupeKey(String dedupeKey);

    /** 발송 시각이 된 PENDING 행(오래된 순). */
    @Query("select o from PushOutbox o where o.status = com.valanse.valanse.domain.enums.PushStatus.PENDING "
            + "and o.sendAfter <= :nowUtc order by o.sendAfter asc, o.id asc")
    List<PushOutbox> findDue(@Param("nowUtc") LocalDateTime nowUtc, Pageable pageable);
}
