/*
 * Copyright (c) 2024-present ypbin-starter authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package cn.ypbin.starter.web.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;

import cn.ypbin.starter.web.filter.RequestIdMdcFilter;
import cn.ypbin.starter.web.filter.SecurityHeadersFilter;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;

/**
 * {@link WebAutoConfiguration} 中「请求链路 ID + 安全响应头」两项加固的装配测试。
 *
 * <p><b>为什么必须实测装配而不是读注解</b>：条件注解的最终效果由「条件求值顺序 +
 * {@code @ConditionalOnMissingBean} 让位 + 属性开关」共同决定。{@code @ConditionalOnMissingBean(name = ...)}
 * 尤其容易写成「看起来会退让、实际因为 Bean 名字写错/顺序靠后而重复注册」——只有把容器真的跑起来，
 * 断言注册 Bean 的有无与顺序，才能确定宿主最终拿到什么。</p>
 *
 * @author wenbin
 * @since 2026-12-22
 */
class WebAutoConfigurationHardeningTest {

    private final WebApplicationContextRunner runner = new WebApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(WebAutoConfiguration.class));

    // ------------------------------------------------------------------ 默认装配

    @Test
    void shouldRegisterRequestIdFilterByDefault() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasBean("requestIdMdcFilter");
            FilterRegistrationBean<?> registration = context.getBean("requestIdMdcFilter",
                FilterRegistrationBean.class);
            assertThat(registration.getFilter()).isInstanceOf(RequestIdMdcFilter.class);
            assertThat(registration.getOrder())
                .as("链路 ID 必须最先写入 MDC")
                .isEqualTo(Ordered.HIGHEST_PRECEDENCE);
            assertThat(registration.getUrlPatterns()).containsExactly("/*");
        });
    }

    @Test
    void shouldRegisterSecurityHeadersFilterByDefault() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasBean("securityHeadersFilterRegistration");
            FilterRegistrationBean<?> registration = context.getBean("securityHeadersFilterRegistration",
                FilterRegistrationBean.class);
            assertThat(registration.getFilter()).isInstanceOf(SecurityHeadersFilter.class);
            assertThat(registration.getOrder())
                .as("安全头排在安全过滤器之后，401/403 响应也要带上")
                .isEqualTo(SecurityHeadersFilter.ORDER);
        });
    }

    @Test
    void propertiesShouldExposeDocumentedDefaults() {
        assertThat(RequestIdMdcProperties.PREFIX).isEqualTo("ypbin.web.request-id");
        assertThat(SecurityHeadersProperties.PREFIX).isEqualTo("ypbin.web.security-headers");

        runner.run(context -> {
            RequestIdMdcProperties requestId = context.getBean(RequestIdMdcProperties.class);
            assertThat(requestId.isEnabled()).isTrue();
            assertThat(requestId.getHeaderName()).isEqualTo("X-Request-Id");
            assertThat(requestId.getMdcKey()).isEqualTo("requestId");

            SecurityHeadersProperties headers = context.getBean(SecurityHeadersProperties.class);
            assertThat(headers.isEnabled()).isTrue();
            assertThat(headers.getHeaders()).containsEntry("X-Content-Type-Options", "nosniff")
                .containsEntry("X-Frame-Options", "SAMEORIGIN")
                .containsEntry("Referrer-Policy", "strict-origin-when-cross-origin");
        });
    }

    // ------------------------------------------------------------------ 开关

    @Test
    void shouldNotRegisterRequestIdFilterWhenDisabled() {
        runner.withPropertyValues("ypbin.web.request-id.enabled=false")
            .run(context -> {
                assertThat(context).hasNotFailed();
                assertThat(context).doesNotHaveBean("requestIdMdcFilter");
                assertThat(context).hasSingleBean(SecurityHeadersProperties.class);
            });
    }

    @Test
    void shouldNotRegisterSecurityHeadersFilterWhenDisabled() {
        runner.withPropertyValues("ypbin.web.security-headers.enabled=false")
            .run(context -> {
                assertThat(context).hasNotFailed();
                assertThat(context).doesNotHaveBean("securityHeadersFilterRegistration");
                assertThat(context).hasBean("requestIdMdcFilter");
            });
    }

    // ------------------------------------------------------------------ 配置绑定

    @Test
    void shouldBindCustomHeaderNameAndMdcKey() {
        runner.withPropertyValues(
                "ypbin.web.request-id.header-name=X-Trace-Id",
                "ypbin.web.request-id.mdc-key=traceId")
            .run(context -> {
                RequestIdMdcProperties properties = context.getBean(RequestIdMdcProperties.class);
                assertThat(properties.getHeaderName()).isEqualTo("X-Trace-Id");
                assertThat(properties.getMdcKey()).isEqualTo("traceId");
                assertThat(context).hasBean("requestIdMdcFilter");
            });
    }

    @Test
    void shouldMergeHeaderOverridesWithDefaults() {
        // 只配一个头时其余默认头必须保留（Spring 的 Map 绑定在默认实例上并入条目）
        runner.withPropertyValues("ypbin.web.security-headers.headers.X-Frame-Options=DENY")
            .run(context -> {
                SecurityHeadersProperties properties = context.getBean(SecurityHeadersProperties.class);
                assertThat(properties.getHeaders()).containsEntry("X-Frame-Options", "DENY")
                    .containsEntry("X-Content-Type-Options", "nosniff")
                    .containsEntry("Referrer-Policy", "strict-origin-when-cross-origin");
            });
    }

    @Test
    void shouldBindEmptyHeaderValueAsDisableSwitch() {
        runner.withPropertyValues("ypbin.web.security-headers.headers.X-Frame-Options=")
            .run(context -> {
                SecurityHeadersProperties properties = context.getBean(SecurityHeadersProperties.class);
                assertThat(properties.getHeaders()).containsEntry("X-Frame-Options", "");
            });
    }

    // ------------------------------------------------------------------ 与 cloud-observability 的让位协调

    /**
     * 宿主（或 cloud-observability）已提供同名 Bean 时必须让位。
     *
     * <p>命中 {@code requestIdMdcFilter}：这是 issue #256 约定与 L3 模块协调的 Bean 名。</p>
     */
    @Test
    void shouldBackOffWhenUserDefinesRequestIdFilter() {
        runner.withUserConfiguration(CustomRequestIdFilterConfig.class)
            .run(context -> {
                assertThat(context).hasNotFailed();
                FilterRegistrationBean<?> registration = context.getBean("requestIdMdcFilter",
                    FilterRegistrationBean.class);
                assertThat(registration.getFilter()).isInstanceOf(CustomRequestIdFilter.class);
            });
    }

    /**
     * cloud-observability 现有的注册 Bean 名是 {@code requestIdMdcFilterRegistration}，
     * 同样必须让位——否则两边各注册一个过滤器，同一请求会重复写/清 MDC。
     */
    @Test
    void shouldBackOffWhenCloudObservabilityRegistrationPresent() {
        runner.withUserConfiguration(CloudObservabilityRegistrationConfig.class)
            .run(context -> {
                assertThat(context).hasNotFailed();
                assertThat(context).doesNotHaveBean("requestIdMdcFilter");
                assertThat(context).hasBean("requestIdMdcFilterRegistration");
            });
    }

    @Test
    void shouldBackOffSecurityHeadersWhenUserRegistersIt() {
        runner.withUserConfiguration(CustomSecurityHeadersConfig.class)
            .run(context -> {
                assertThat(context).hasNotFailed();
                assertThat(context).hasSingleBean(SecurityHeadersFilter.class);
            });
    }

    @Configuration(proxyBeanMethods = false)
    static class CustomRequestIdFilterConfig {

        @Bean
        FilterRegistrationBean<CustomRequestIdFilter> requestIdMdcFilter() {
            FilterRegistrationBean<CustomRequestIdFilter> registration = new FilterRegistrationBean<>();
            registration.setFilter(new CustomRequestIdFilter());
            registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
            return registration;
        }
    }

    @Order(Ordered.HIGHEST_PRECEDENCE)
    static class CustomRequestIdFilter extends RequestIdMdcFilter {

        CustomRequestIdFilter() {
            super("X-Request-Id", "requestId");
        }
    }

    /** 模拟 cloud-observability 注册出来的 Bean：仅借它的名字验证让位。 */
    @Configuration(proxyBeanMethods = false)
    static class CloudObservabilityRegistrationConfig {

        @Bean
        FilterRegistrationBean<RequestIdMdcFilter> requestIdMdcFilterRegistration() {
            FilterRegistrationBean<RequestIdMdcFilter> registration = new FilterRegistrationBean<>();
            registration.setFilter(new RequestIdMdcFilter("X-Request-Id", "requestId"));
            registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
            return registration;
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class CustomSecurityHeadersConfig {

        @Bean
        SecurityHeadersFilter securityHeadersFilterRegistration() {
            return new SecurityHeadersFilter(SecurityHeadersProperties.defaultHeaders());
        }
    }
}
