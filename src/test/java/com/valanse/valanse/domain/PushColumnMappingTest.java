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
 * V23__add_push_notification.sql 의 컬럼명과 JPA 매핑의 물리 컬럼명이 일치하는지 검증한다 (Docker 불필요).
 */
@SpringBootTest
@ActiveProfiles("test")
class PushColumnMappingTest {

    @Autowired
    private EntityManagerFactory emf;

    @Test
    void push_device_컬럼명이_V23과_일치한다() {
        assertThat(columns(PushDevice.class)).containsExactlyInAnyOrder(
                "id", "token", "platform", "member_id", "daily_enabled", "daily_consented_at",
                "daily_withdrawn_at", "app_version", "last_seen_at", "created_at", "updated_at");
    }

    @Test
    void member_push_setting_컬럼명이_V23과_일치한다() {
        assertThat(columns(MemberPushSetting.class)).containsExactlyInAnyOrder(
                "member_id", "daily_enabled", "daily_consented_at", "daily_withdrawn_at",
                "comment_enabled", "reply_enabled", "updated_at");
    }

    @Test
    void push_outbox_컬럼명이_V23과_일치한다() {
        assertThat(columns(PushOutbox.class)).containsExactlyInAnyOrder(
                "id", "type", "member_id", "device_id", "group_key", "title", "body", "link",
                "send_after", "status", "attempts", "sent_at", "comment_snippet", "bundle_count",
                "dedupe_key", "created_at");
    }

    @Test
    void push_outbox_comment_컬럼명이_V24와_일치한다() {
        assertThat(columns(PushOutboxComment.class)).containsExactlyInAnyOrder(
                "id", "outbox_id", "comment_id", "created_at");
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
