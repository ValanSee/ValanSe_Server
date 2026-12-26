package com.valanse.valanse.common.config;

import com.querydsl.jpa.impl.JPAQueryFactory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.data.querydsl.binding.QuerydslBindingsFactory;
import org.springframework.data.web.querydsl.QuerydslPredicateArgumentResolver;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 운영 기동 실패(NoSuchBeanDefinitionException)의 원인이었던
 * QuerydslWebConfiguration 자동 설정이 실제로 제외되었는지 검증한다.
 *
 * QuerydslWebConfiguration의 querydslBindingsFactory() 빈은 생성 시점에
 * QuerydslBindingsFactory#setApplicationContext()를 통해
 * new Repositories(applicationContext)를 즉시 호출하며, 이 과정에서
 * EntityManager가 아직 준비되지 않은 시점에 커스텀 레포지토리 구현체가
 * 조기 인스턴스화되어 컨텍스트 초기화가 실패했다. 이 프로젝트는
 * @QuerydslPredicate URL 바인딩 기능을 사용하지 않으므로 해당 자동 설정을
 * 제외해도 기능 손실이 없다.
 */
@SpringBootTest
@ActiveProfiles("test")
class QuerydslWebAutoConfigurationExclusionTest {

    @Autowired
    private ApplicationContext applicationContext;

    @Test
    @DisplayName("QuerydslBindingsFactory 빈은 자동 설정에서 제외되어 등록되지 않는다")
    void querydslBindingsFactoryBean_IsNotRegistered() {
        assertThat(applicationContext.getBeanNamesForType(QuerydslBindingsFactory.class)).isEmpty();
    }

    @Test
    @DisplayName("QuerydslPredicateArgumentResolver 빈은 자동 설정에서 제외되어 등록되지 않는다")
    void querydslPredicateArgumentResolverBean_IsNotRegistered() {
        assertThat(applicationContext.getBeanNamesForType(QuerydslPredicateArgumentResolver.class)).isEmpty();
    }

    @Test
    @DisplayName("JPAQueryFactory는 QueryDSLConfig를 통해 정상적으로 등록된다")
    void jpaQueryFactoryBean_IsStillRegistered() {
        assertThat(applicationContext.getBeanNamesForType(JPAQueryFactory.class)).isNotEmpty();
    }
}
