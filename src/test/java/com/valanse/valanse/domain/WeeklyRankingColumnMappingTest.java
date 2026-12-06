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
 * V21__add_weekly_ranking.sql 의 컬럼명과 JPA 매핑의 물리 컬럼명이 일치하는지 검증한다 (Docker 불필요).
 */
@SpringBootTest
@ActiveProfiles("test")
class WeeklyRankingColumnMappingTest {

    @Autowired
    private EntityManagerFactory emf;

    @Test
    void weekly_ranking_result_컬럼명이_V21과_일치한다() {
        assertThat(columns(WeeklyRankingResult.class)).containsExactlyInAnyOrder(
                "id", "week_start", "ranking", "member_id", "nickname_snapshot",
                "points", "reward_point", "title_id", "created_at");
    }

    @Test
    void weekly_ranking_settlement_컬럼명이_V21과_일치한다() {
        assertThat(columns(WeeklyRankingSettlement.class)).containsExactlyInAnyOrder(
                "week_start", "settled_at");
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
