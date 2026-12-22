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
package cn.ypbin.starter.gateway.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import cn.ypbin.starter.gateway.filter.AccessLogGlobalFilter;
import cn.ypbin.starter.gateway.filter.AccessLogProperties;
import cn.ypbin.starter.gateway.filter.HeaderSanitizeGlobalFilter;
import cn.ypbin.starter.gateway.filter.InternalPathBlockGlobalFilter;
import cn.ypbin.starter.gateway.filter.InternalPathBlockProperties;
import cn.ypbin.starter.gateway.filter.RequestIdGlobalFilter;
import cn.ypbin.starter.gateway.handler.GatewayExceptionHandler;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ReactiveWebApplicationContextRunner;
import org.springframework.core.Ordered;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.cors.reactive.CorsWebFilter;
import reactor.core.publisher.Mono;
import tools.jackson.databind.ObjectMapper;

/**
 * {@link GatewayAutoConfiguration} 自动配置装配测试。
 *
 * @author wenbin
 * @since 2026-07-31
 */
class GatewayAutoConfigurationTest {

    private final ReactiveWebApplicationContextRunner runner = new ReactiveWebApplicationContextRunner()
        .withBean(ObjectMapper.class, ObjectMapper::new)
        .withConfiguration(AutoConfigurations.of(GatewayAutoConfiguration.class));

    @Test
    void shouldRegisterDefaultBeans() {
        runner.run(context -> {
            assertThat(context).hasSingleBean(RequestIdGlobalFilter.class);
            assertThat(context).hasSingleBean(HeaderSanitizeGlobalFilter.class);
            assertThat(context).hasSingleBean(GatewayExceptionHandler.class);
            assertThat(context).hasSingleBean(GatewayProperties.class);
            // 内部路径阻断默认启用（安全默认：内部端点不应经网关对外暴露）
            assertThat(context).hasSingleBean(InternalPathBlockGlobalFilter.class);
            // 入口访问日志默认启用（否则「请求有没有到网关 / 谁拒的 / 多慢」无从查证）
            assertThat(context).hasSingleBean(AccessLogGlobalFilter.class);
        });
    }

    @Test
    void shouldDisableAccessLogWhenTurnedOff() {
        runner.withPropertyValues("ypbin.gateway.access-log.enabled=false")
            .run(context -> assertThat(context).doesNotHaveBean(AccessLogGlobalFilter.class));
    }

    /**
     * 访问日志的「顺序」与「请求 ID 头名」都必须真的生效，而非只绑进 properties。
     *
     * <p>头名刻意不设独立配置项：取了 {@link GatewayProperties#getRequestIdHeader()} 的同一来源，
     * 否则改一处忘一处，日志里的 requestId 恒为 {@code -}（看起来正常、实则断链）。这里用真实日志验证。</p>
     */
    @Test
    void accessLogShouldHonourConfiguredOrderAndRequestIdHeader() {
        runner.withPropertyValues(
                "ypbin.gateway.access-log.order=11",
                "ypbin.gateway.request-id-header=X-Trace-Id")
            .run(context -> {
                assertThat(context).hasNotFailed();
                AccessLogProperties properties = context.getBean(AccessLogProperties.class);
                assertThat(properties.getOrder()).isEqualTo(11);
                AccessLogGlobalFilter filter = context.getBean(AccessLogGlobalFilter.class);
                assertThat(filter.getOrder()).isEqualTo(11);
                assertThat(new AccessLogProperties().getOrder()).isEqualTo(Ordered.LOWEST_PRECEDENCE - 100);

                ListAppender<ILoggingEvent> appender = new ListAppender<>();
                appender.start();
                Logger logger = (Logger) LoggerFactory.getLogger(AccessLogGlobalFilter.class);
                logger.addAppender(appender);
                try {
                    MockServerWebExchange exchange = MockServerWebExchange.from(
                        MockServerHttpRequest.get("/api/x").header("X-Trace-Id", "trace-9"));
                    filter.filter(exchange, e -> Mono.empty()).block();
                } finally {
                    logger.detachAppender(appender);
                }
                assertThat(appender.list).hasSize(1);
                assertThat(appender.list.get(0).getFormattedMessage())
                    .as("请求 ID 头名必须与 RequestIdGlobalFilter 同源（取自 GatewayProperties）")
                    .contains("requestId=trace-9");
            });
    }

    @Test
    void shouldDisableInternalPathBlockWhenTurnedOff() {
        runner.withPropertyValues("ypbin.gateway.internal-path-block.enabled=false")
            .run(context -> assertThat(context).doesNotHaveBean(InternalPathBlockGlobalFilter.class));
    }

    @Test
    void shouldBindInternalPathBlockProperties() {
        runner.withPropertyValues(
                "ypbin.gateway.internal-path-block.path-patterns[0]=/api/private/**",
                "ypbin.gateway.internal-path-block.not-found-status=200")
            .run(context -> {
                InternalPathBlockProperties properties = context.getBean(InternalPathBlockProperties.class);
                assertThat(properties.isEnabled()).isTrue();
                assertThat(properties.getPathPatterns()).containsExactly("/api/private/**");
                assertThat(properties.getNotFoundStatus()).isEqualTo(200);
            });
    }

    @Test
    void shouldNotRegisterCorsFilterByDefault() {
        runner.run(context -> assertThat(context).doesNotHaveBean(CorsWebFilter.class));
    }

    /**
     * 「默认开启」必须同时被<b>字段默认值</b>与<b>实际行为</b>两条断言保护。
     *
     * <p>此前的用例只覆盖了行为侧（Bean 装配依赖 {@code @ConditionalOnProperty(matchIfMissing=true)}），
     * 而 {@link InternalPathBlockProperties#isEnabled()} 的字段默认值只被一条「顺带绑定」断言保护：
     * 把它改成 {@code false} 时，过滤器<b>仍会装配并照常拦截</b>（装配与行为都不读该字段），
     * 于是唯一的失败点很隐蔽，且配置元数据导出的 {@code defaultValue} 会静默变成 {@code false}。
     * 本用例直接断言字段默认值，并用「零配置下真的拦得住」覆盖行为侧。</p>
     */
    @Test
    void internalPathBlockShouldBeEnabledAndEffectiveWithoutAnyConfiguration() {
        assertThat(new InternalPathBlockProperties().isEnabled())
            .as("字段默认值必须为 true（它是配置元数据 defaultValue 的来源）")
            .isTrue();

        runner.run(context -> {
            assertThat(context).hasSingleBean(InternalPathBlockGlobalFilter.class);
            InternalPathBlockGlobalFilter filter = context.getBean(InternalPathBlockGlobalFilter.class);
            MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/internal/secret"));

            filter.filter(exchange, ignored -> Mono.empty()).block();

            assertThat(exchange.getResponse().getStatusCode())
                .as("未配置任何属性时也必须实际拦截内部路径，而不是『装配了但空转』")
                .isEqualTo(HttpStatus.NOT_FOUND);
        });
    }

    @Test
    void shouldRegisterCorsFilterWhenEnabled() {
        runner.withPropertyValues("ypbin.gateway.cors.enabled=true")
            .run(context -> assertThat(context).hasSingleBean(CorsWebFilter.class));
    }

    @Test
    void shouldBackOffWhenGatewayDisabled() {
        runner.withPropertyValues("ypbin.gateway.enabled=false")
            .run(context -> {
                assertThat(context).doesNotHaveBean(RequestIdGlobalFilter.class);
                assertThat(context).doesNotHaveBean(GatewayExceptionHandler.class);
            });
    }

    @Test
    void headerSanitizeShouldStripTrustedSourceAndInternalTokenByDefault() {
        runner.withPropertyValues("ypbin.gateway.auth.trusted-source-header=X-Custom-Sig")
            .run(context -> {
                HeaderSanitizeGlobalFilter filter = context.getBean(HeaderSanitizeGlobalFilter.class);
                MockServerHttpRequest request = MockServerHttpRequest.get("/test")
                    .header("X-Gateway-Signed", "forged")
                    .header("X-Internal-Token", "forged")
                    .header("X-Custom-Sig", "forged")
                    .build();
                MockServerWebExchange exchange = MockServerWebExchange.from(request);

                filter.filter(exchange, chain -> {
                    var headers = chain.getRequest().getHeaders();
                    assertThat(headers.getFirst("X-Gateway-Signed")).isNull();
                    assertThat(headers.getFirst("X-Internal-Token")).isNull();
                    assertThat(headers.getFirst("X-Custom-Sig")).isNull();
                    return Mono.empty();
                }).block();
            });
    }

    @Test
    void shouldDisableHeaderSanitizeWhenTurnedOff() {
        runner.withPropertyValues("ypbin.gateway.header-sanitize.enabled=false")
            .run(context -> assertThat(context).doesNotHaveBean(HeaderSanitizeGlobalFilter.class));
    }

    /**
     * ★ 顺序回归（2026-10-15 用真实 Boot 自动配置组合发现，并已由
     * {@code AutoConfigurationOrderingTest} 门禁拦下）：宿主引入 reactive Redis 且显式打开限流开关时，
     * 限流过滤器<b>必须真的装配</b>。
     *
     * <p>此前的用例只把模板 Bean 作为用户配置塞进上下文，Bean 定义在自动配置处理<em>之前</em>就存在，
     * 因此测不出顺序问题；真实部署里模板由 Boot 的 {@code DataRedisReactiveAutoConfiguration} 注册，
     * 而 {@code @ConditionalOnBean} 只看得见「先于它处理完」的 Bean 定义、本模块
     * {@code cn.ypbin.*} 又排在 {@code org.springframework.*} 之前 ⇒ 条件恒假 ⇒
     * <b>过滤器整块不装配，网关静默不限流</b>。修法：类级
     * {@code @AutoConfigureAfter(DataRedisReactiveAutoConfiguration)}。</p>
     */
    @Test
    void withRealBootReactiveRedisAutoConfiguration_registersRateLimitFilter() {
        new ReactiveWebApplicationContextRunner()
            .withBean(ObjectMapper.class, ObjectMapper::new)
            .withConfiguration(AutoConfigurations.of(
                org.springframework.boot.data.redis.autoconfigure.DataRedisReactiveAutoConfiguration.class,
                GatewayAutoConfiguration.class))
            .withPropertyValues("ypbin.gateway.rate-limit.enabled=true")
            .withUserConfiguration(ReactiveRedisStubConfiguration.class)
            .run(context -> {
                assertThat(context).hasNotFailed();
                assertThat(context.containsBean("reactiveStringRedisTemplate"))
                    .as("前置条件：Boot 的 reactive Redis 自动配置已注册模板")
                    .isTrue();
                assertThat(context.containsBean("attributeRateLimitGlobalFilter"))
                    .as("有 reactive Redis 且开关打开时限流过滤器必须装配：否则网关静默不限流")
                    .isTrue();
            });
    }

    /** 真实 Boot reactive Redis 自动配置所需的连接工厂（mock 即可，装配阶段不建连）。 */
    @org.springframework.context.annotation.Configuration(proxyBeanMethods = false)
    static class ReactiveRedisStubConfiguration {

        @org.springframework.context.annotation.Bean
        org.springframework.data.redis.connection.ReactiveRedisConnectionFactory reactiveRedisConnectionFactory() {
            return org.mockito.Mockito.mock(
                org.springframework.data.redis.connection.ReactiveRedisConnectionFactory.class);
        }
    }
}
