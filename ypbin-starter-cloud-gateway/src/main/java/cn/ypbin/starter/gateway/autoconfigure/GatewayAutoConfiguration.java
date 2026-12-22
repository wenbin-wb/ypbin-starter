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

import cn.ypbin.starter.core.blocklist.BlocklistMatcher;
import cn.ypbin.starter.core.blocklist.BlocklistProperties;
import cn.ypbin.starter.core.blocklist.BlocklistRuleCodec;
import cn.ypbin.starter.core.blocklist.ClientIpResolver;
import cn.ypbin.starter.gateway.auth.GatewayAuthProvider;
import cn.ypbin.starter.gateway.blocklist.AccessBlocklistGlobalFilter;
import cn.ypbin.starter.gateway.blocklist.ReactiveBlocklistStore;
import cn.ypbin.starter.gateway.blocklist.ReactiveRedisBlocklistStore;
import cn.ypbin.starter.gateway.filter.AccessLogGlobalFilter;
import cn.ypbin.starter.gateway.filter.AccessLogProperties;
import cn.ypbin.starter.gateway.filter.GatewayAuthGlobalFilter;
import cn.ypbin.starter.gateway.filter.HeaderSanitizeGlobalFilter;
import cn.ypbin.starter.gateway.filter.InternalPathBlockGlobalFilter;
import cn.ypbin.starter.gateway.filter.InternalPathBlockProperties;
import cn.ypbin.starter.gateway.filter.RequestIdGlobalFilter;
import cn.ypbin.starter.gateway.handler.GatewayExceptionHandler;
import cn.ypbin.starter.gateway.ratelimit.AttributeRateLimitGlobalFilter;
import cn.ypbin.starter.gateway.ratelimit.RateLimitProperties;
import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigureAfter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.reactive.CorsWebFilter;
import org.springframework.web.cors.reactive.UrlBasedCorsConfigurationSource;
import tools.jackson.databind.ObjectMapper;

/**
 * 网关自动配置。
 *
 * <p>仅在引入 Spring Cloud Gateway 且 {@code ypbin.gateway.enabled=true}（默认）时生效。
 * 装配请求 ID、身份头清洗、WebFlux CORS 与统一异常处理。路由规则由业务方在
 * {@code spring.cloud.gateway.server.webflux.routes} 配置（Spring Cloud Gateway 4.1+ 新前缀），
 * 本模块只提供通用横切能力，不预设路由。</p>
 *
 * @author wenbin
 * @since 2026-07-30
 */
@AutoConfiguration
@AutoConfigureAfter(name = "org.springframework.boot.data.redis.autoconfigure.DataRedisReactiveAutoConfiguration")
@ConditionalOnClass(GlobalFilter.class)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.REACTIVE)
@ConditionalOnProperty(prefix = GatewayProperties.PREFIX, name = "enabled", havingValue = "true", matchIfMissing = true)
@EnableConfigurationProperties({GatewayProperties.class, RateLimitProperties.class,
    InternalPathBlockProperties.class, BlocklistProperties.class, AccessLogProperties.class})
public class GatewayAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public RequestIdGlobalFilter requestIdGlobalFilter(GatewayProperties properties) {
        return new RequestIdGlobalFilter(properties.getRequestIdHeader());
    }

    /**
     * 访问日志过滤器（GitHub issue #258）。
     *
     * <p>默认开启（{@code ypbin.gateway.access-log.enabled} 的 {@code matchIfMissing=true}）：网关是南北向
     * 流量的唯一入口，缺了入口日志就无法回答「请求有没有到网关 / 谁拒的 / 多慢」。顺序取
     * {@code ypbin.gateway.access-log.order}（默认 {@link AccessLogProperties#DEFAULT_ORDER}），
     * 使其排在鉴权/限流/黑名单之后、能读到最终响应状态。</p>
     *
     * <p>本方法只依赖配置属性与自身代码，<b>刻意不声明 {@code @ConditionalOnBean} 判定任何第三方类型</b>
     * ——那会引入「必须写 {@code @AutoConfigureAfter}」的顺序陷阱（见本仓
     * {@code AutoConfigurationOrderingTest} 与 {@link InternalPathBlockGlobalFilter} 的同类说明）。</p>
     *
     * @param accessLogProperties 访问日志配置项
     * @param gatewayProperties   网关配置项（复用其中的请求 ID 头名，避免两处配置漂移）
     * @return 访问日志过滤器
     */
    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnProperty(prefix = AccessLogProperties.PREFIX, name = "enabled",
        havingValue = "true", matchIfMissing = true)
    public AccessLogGlobalFilter accessLogGlobalFilter(AccessLogProperties accessLogProperties,
                                                       GatewayProperties gatewayProperties) {
        return new AccessLogGlobalFilter(accessLogProperties, gatewayProperties.getRequestIdHeader());
    }

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnProperty(prefix = GatewayProperties.HeaderSanitize.PREFIX, name = "enabled", havingValue = "true", matchIfMissing = true)
    public HeaderSanitizeGlobalFilter headerSanitizeGlobalFilter(GatewayProperties properties) {
        List<String> headers = new ArrayList<>(properties.getHeaderSanitize().getHeaders());
        // 内部凭证头必须始终清洗（即使宿主覆盖了 header-sanitize.headers 清单遗漏了它）
        if (headers.stream().noneMatch("X-Internal-Token"::equalsIgnoreCase)) {
            headers.add("X-Internal-Token");
        }
        // 自定义 trustedSourceHeader 也必须纳入清洗：身份头签名标记由网关在认证后重写，客户端不得自带
        String trustedSourceHeader = properties.getAuth().getTrustedSourceHeader();
        if (trustedSourceHeader != null && !trustedSourceHeader.isBlank()
            && headers.stream().noneMatch(trustedSourceHeader::equalsIgnoreCase)) {
            headers.add(trustedSourceHeader);
        }
        return new HeaderSanitizeGlobalFilter(headers);
    }

    @Bean
    @ConditionalOnBean(GatewayAuthProvider.class)
    @ConditionalOnMissingBean
    @ConditionalOnProperty(prefix = GatewayProperties.Auth.PREFIX, name = "enabled", havingValue = "true")
    public GatewayAuthGlobalFilter gatewayAuthGlobalFilter(
        GatewayAuthProvider authProvider,
        ObjectProvider<ObjectMapper> objectMapperProvider,
        GatewayProperties properties) {
        ObjectMapper mapper = objectMapperProvider.getIfAvailable(ObjectMapper::new);
        return new GatewayAuthGlobalFilter(authProvider, mapper, properties.getAuth().getExcludePaths(),
            properties.getAuth().getTrustedSourceHeader(), properties.getAuth().getTrustedSourceToken());
    }

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnProperty(prefix = GatewayProperties.Cors.PREFIX, name = "enabled", havingValue = "true")
    public CorsWebFilter corsWebFilter(GatewayProperties properties) {
        GatewayProperties.Cors cors = properties.getCors();
        CorsConfiguration config = new CorsConfiguration();
        cors.getAllowedOriginPatterns().forEach(config::addAllowedOriginPattern);
        cors.getAllowedMethods().forEach(config::addAllowedMethod);
        cors.getAllowedHeaders().forEach(config::addAllowedHeader);
        cors.getExposedHeaders().forEach(config::addExposedHeader);
        config.setAllowCredentials(cors.isAllowCredentials());
        config.setMaxAge(cors.getMaxAge());

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return new CorsWebFilter(source);
    }

    @Bean
    @ConditionalOnMissingBean
    public GatewayExceptionHandler gatewayExceptionHandler(ObjectProvider<ObjectMapper> objectMapperProvider) {
        return new GatewayExceptionHandler(objectMapperProvider.getIfAvailable(ObjectMapper::new));
    }

    /**
     * 内部端点路径阻断过滤器（GitHub issue #96）。
     *
     * <p><b>默认启用</b>：与限流过滤器「默认关闭、须显式开启」相反，内部端点不应经网关对外暴露，
     * 故 {@code ypbin.gateway.internal-path-block.enabled} 默认 {@code true}
     * （{@code matchIfMissing=true}），宿主可显式置 {@code false} 关闭（{@link InternalPathBlockProperties}）。</p>
     *
     * <p>条件用类级 {@code @ConditionalOnClass(GlobalFilter.class)} 即可满足，
     * 方法上再声明一次是为满足 issue 的显式要求，并使本方法的条件自洽可读；
     * <b>刻意不用 {@code @ConditionalOnBean} 判定任何第三方类型</b>——那会引入「必须声明
     * {@code @AutoConfigureAfter}」的顺序陷阱（见本仓 {@code AutoConfigurationOrderingTest}），
     * 而本过滤器只依赖配置属性与自身代码，无此需要。</p>
     *
     * @param properties           阻断配置项
     * @param objectMapperProvider 容器序列化器（缺失时用等价默认实例，避免宿主未引 JSON 模块时启动失败）
     * @return 内部端点路径阻断过滤器
     */
    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnClass(GlobalFilter.class)
    @ConditionalOnProperty(prefix = InternalPathBlockProperties.PREFIX, name = "enabled",
        havingValue = "true", matchIfMissing = true)
    public InternalPathBlockGlobalFilter internalPathBlockGlobalFilter(
            InternalPathBlockProperties properties,
            ObjectProvider<ObjectMapper> objectMapperProvider) {
        return new InternalPathBlockGlobalFilter(properties,
            objectMapperProvider.getIfAvailable(ObjectMapper::new));
    }

    /**
     * 属性驱动限流过滤器（默认关闭，须显式启用；无 Redis 时整个嵌套类被跳过）。
     *
     * <p>条件三重门：① 类路径有 reactive Redis（可选依赖，类级条件——方法级
     * {@code @ConditionalOnClass} 阻止不了 Spring 内省 Bean 方法参数类型）；② 容器里有
     * {@code ReactiveStringRedisTemplate} Bean；③ 显式
     * {@code ypbin.gateway.rate-limit.enabled=true}。缺一即不装配，绝不静默限流。</p>
     *
     * <p><b>为何本自动配置必须有 {@code @AutoConfigureAfter(DataRedisReactiveAutoConfiguration)}：</b>
     * 条件② 用的是 {@code @ConditionalOnBean}，而它只看得见<em>先于它处理完</em>的 Bean 定义。
     * 本模块包名 {@code cn.ypbin.*} 在 Boot 自动配置排序中排在 {@code org.springframework.*}
     * <b>之前</b>，故不加顺序约束时条件恒假 ⇒ <b>限流过滤器整块不装配</b>——即使宿主确实引入了
     * reactive Redis 且显式打开了开关，网关也<b>不限流且不报错</b>（2026-10-15 用真实 Boot
     * 自动配置组合实测：模板存在但过滤器缺失）。至于连接由谁提供：Boot 的
     * {@code DataRedisReactiveAutoConfiguration} 会在有 {@code ReactiveRedisConnectionFactory}
     * 时注册模板，故顺序约束必须指向它。</p>
     */
    @Configuration
    @ConditionalOnClass(ReactiveStringRedisTemplate.class)
    static class RateLimitFilterConfiguration {

        @Bean
        @ConditionalOnBean(ReactiveStringRedisTemplate.class)
        @ConditionalOnMissingBean
        @ConditionalOnProperty(prefix = RateLimitProperties.PREFIX, name = "enabled", havingValue = "true")
        public AttributeRateLimitGlobalFilter attributeRateLimitGlobalFilter(
            ReactiveStringRedisTemplate redis,
            RateLimitProperties properties,
            ObjectProvider<ObjectMapper> objectMapperProvider) {
            return new AttributeRateLimitGlobalFilter(redis, properties,
                objectMapperProvider.getIfAvailable(ObjectMapper::new));
        }
    }

    /**
     * 访问黑名单过滤器：仅在显式开启且存在 reactive Redis 时装配。
     *
     * <p>规则与自动封禁状态都存放在 Redis，Servlet 侧与管理端共享同一组 key；无 Redis 时
     * 网关不做内存兜底——多实例网关各自的内存规则会造成「同一 IP 时而拦时而放」，
     * 与其给出不一致的安全语义，不如整体不装配并保持日志可见。</p>
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(ReactiveStringRedisTemplate.class)
    static class BlocklistFilterConfiguration {

        @Bean
        @ConditionalOnBean(ReactiveStringRedisTemplate.class)
        @ConditionalOnMissingBean
        @ConditionalOnProperty(prefix = BlocklistProperties.PREFIX, name = "enabled", havingValue = "true")
        public ReactiveBlocklistStore reactiveBlocklistStore(ReactiveStringRedisTemplate redis,
                                                             BlocklistRuleCodec codec,
                                                             BlocklistProperties properties) {
            return new ReactiveRedisBlocklistStore(redis, codec, properties);
        }

        @Bean
        @ConditionalOnBean(ReactiveBlocklistStore.class)
        @ConditionalOnMissingBean
        @ConditionalOnProperty(prefix = BlocklistProperties.PREFIX, name = "enabled", havingValue = "true")
        public AccessBlocklistGlobalFilter accessBlocklistGlobalFilter(
            BlocklistProperties properties,
            BlocklistMatcher matcher,
            ReactiveBlocklistStore store,
            ClientIpResolver clientIpResolver,
            ObjectProvider<ObjectMapper> objectMapperProvider) {
            return new AccessBlocklistGlobalFilter(properties, matcher, store, clientIpResolver,
                objectMapperProvider.getIfAvailable(ObjectMapper::new));
        }
    }
}
