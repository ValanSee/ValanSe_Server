package com.valanse.valanse.domain;

import jakarta.persistence.EntityManagerFactory;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.metamodel.MappingMetamodel;
import org.hibernate.persister.entity.AbstractEntityPersister;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * V20__add_attendance_and_streak_reward.sql 의 컬럼명과 JPA 매핑의 물리 컬럼명이 일치하는지 검증한다 (Docker 불필요).
 */
@SpringBootTest
@ActiveProfiles("test")
class AttendanceStreakColumnMappingTest {

    @Autowired
    private EntityManagerFactory emf;

    @Test
    void attendance_컬럼명이_V19와_일치한다() {
        assertThat(columns(Attendance.class)).containsExactlyInAnyOrder(
                "id", "member_id", "attend_date", "point", "created_at");
    }

    @Test
    void streak_reward_컬럼명이_V19와_일치한다() {
        assertThat(columns(StreakReward.class)).containsExactlyInAnyOrder(
                "id", "member_id", "kind", "achieved_date", "point", "title_id", "created_at");
    }

    private Set<String> columns(Class<?> entity) {
        MappingMetamodel mm = emf.unwrap(SessionFactoryImplementor.class).getMappingMetamodel();
        AbstractEntityPersister p = (AbstractEntityPersister) mm.getEntityDescriptor(entity);
        Set<String> cols = new LinkedHashSet<>();
        for (String prop : p.getPropertyNames()) {
            cols.addAll(Arrays.asList(p.getPropertyColumnNames(prop)));
        }
        cols.addAll(Arrays.asList(p.getIdentifierColumnNames()));
        return cols;
    }
}
