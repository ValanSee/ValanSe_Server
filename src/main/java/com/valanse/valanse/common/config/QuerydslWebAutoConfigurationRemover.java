package com.valanse.valanse.common.config;

import org.springframework.beans.BeansException;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.beans.factory.support.BeanDefinitionRegistryPostProcessor;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.web.config.QuerydslWebConfiguration;

/**
 * Spring Data Web의 QuerydslWebConfiguration 자동 설정이 등록한 빈 정의를
 * 컨텍스트 초기화 초반에 제거하는 설정 코드입니다.
 *
 * <p>이 프로젝트는 QueryDSL을 {@link com.querydsl.jpa.impl.JPAQueryFactory} 기반
 * 쿼리 작성 용도로만 사용하며 Spring Data의 {@code @QuerydslPredicate} URL 바인딩
 * 기능은 어디에서도 사용하지 않는다({@code QuerydslWebConfiguration}은 QueryDSL이
 * 클래스패스에 있기만 하면 조건 없이 활성화되는, {@code spring.autoconfigure.exclude}로는
 * 제외할 수 없는 비-자동설정(non-@AutoConfiguration) 클래스다 — 이를 감싸는
 * {@code DataWebAutoConfiguration}을 통째로 제외하면 모든 컨트롤러가 쓰는
 * {@code Pageable}/{@code Sort} 바인딩까지 함께 사라진다).</p>
 *
 * <p>{@code QuerydslWebConfiguration}의 {@code querydslBindingsFactory()} 빈은
 * 생성 시점에 {@code QuerydslBindingsFactory#setApplicationContext()}를 통해
 * {@code new Repositories(applicationContext)}를 즉시 호출하며, 이 과정에서
 * 모든 Spring Data 레포지토리 빈이 조기에 인스턴스화된다. 이 시점에
 * {@code ReportRepositoryImpl}처럼 {@link QueryDSLConfig}의 {@code EntityManager}에
 * 의존하는 커스텀 레포지토리 구현체가 필요로 하는 {@code EntityManager} 빈이 아직
 * 준비되지 않으면 {@code NoSuchBeanDefinitionException}으로 컨텍스트 초기화,
 * 곧 운영 서버 기동이 실패한다.</p>
 *
 * <p>사용하지 않는 기능이 기동 실패의 원인이므로, {@code BeanDefinitionRegistryPostProcessor}로
 * 해당 빈 정의만 선택적으로 제거해 문제의 코드 경로 자체를 없앤다. 빈 정의가
 * 없으면 존재 여부만 확인(containsBeanDefinition)하고 그대로 넘어가므로
 * Spring Data 버전이 바뀌어 빈 이름이 달라지더라도 안전하게 동작(fail-open)한다.</p>
 */
@Configuration
public class QuerydslWebAutoConfigurationRemover implements BeanDefinitionRegistryPostProcessor {

    /**
     * {@code @Import(QuerydslWebConfiguration.class)}로 가져온 설정 클래스 자신의
     * 빈 이름(기본값: FQCN)과, 그 안에 선언된 두 {@code @Bean} 메서드의 빈 이름이다.
     */
    private static final String[] BEAN_NAMES_TO_REMOVE = {
            QuerydslWebConfiguration.class.getName(),
            "querydslBindingsFactory",
            "querydslPredicateArgumentResolver"
    };

    @Override
    public void postProcessBeanDefinitionRegistry(BeanDefinitionRegistry registry) throws BeansException {
        for (String beanName : BEAN_NAMES_TO_REMOVE) {
            if (registry.containsBeanDefinition(beanName)) {
                registry.removeBeanDefinition(beanName);
            }
        }
    }

    @Override
    public void postProcessBeanFactory(ConfigurableListableBeanFactory beanFactory) throws BeansException {
        // 빈 정의 제거는 postProcessBeanDefinitionRegistry에서 전부 수행하므로 추가 작업이 없다.
    }
}
