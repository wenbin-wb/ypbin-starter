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

import cn.ypbin.starter.core.blocklist.BlocklistMatcher;
import cn.ypbin.starter.core.blocklist.BlocklistProperties;
import cn.ypbin.starter.core.blocklist.BlocklistStore;
import cn.ypbin.starter.core.blocklist.ClientIpResolver;
import cn.ypbin.starter.web.blocklist.AccessBlocklistFilter;
import cn.ypbin.starter.web.enums.BaseEnumConverterFactory;
import cn.ypbin.starter.web.filter.RequestIdMdcFilter;
import cn.ypbin.starter.web.filter.SecurityHeadersFilter;
import cn.ypbin.starter.web.handler.GlobalExceptionHandler;
import cn.ypbin.starter.web.request.RepeatableReadRequestFilter;
import cn.ypbin.starter.web.xss.XssFilter;
import jakarta.servlet.DispatcherType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.core.Ordered;
import org.springframework.core.convert.converter.GenericConverter;
import org.springframework.format.FormatterRegistry;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.filter.CorsFilter;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import tools.jackson.databind.ObjectMapper;

/**
 * Web 层自动配置。
 *
 * <p>装配全局异常处理器、请求链路 ID（X-Request-Id + MDC）过滤器、安全响应头过滤器与可选的
 * CORS / XSS / 黑名单过滤器。仅在 Servlet Web 环境生效，
 * 所有 Bean 均以 {@link ConditionalOnMissingBean} 声明，允许业务方覆盖。</p>
 *
 * <p>本类排在 {@code ObservabilityAutoConfiguration}（L3 微服务可观测性）之后：
 * 该模块也注册请求 ID MDC 过滤器，且本模块不得依赖 L3。用 {@code afterName} 按类名排序，
 * 使它的 Bean 定义先于本类求值，{@code @ConditionalOnMissingBean} 才能真正让位。</p>
 *
 * @author wenbin
 * @since 2026-07-30
 */
@AutoConfiguration(afterName = "cn.ypbin.starter.observability.autoconfigure.ObservabilityAutoConfiguration")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@EnableConfigurationProperties({
    CorsProperties.class,
    RepeatableReadProperties.class,
    XssProperties.class,
    BlocklistProperties.class,
    RequestIdMdcProperties.class,
    SecurityHeadersProperties.class
})
public class WebAutoConfiguration {

    private static final Logger log = LoggerFactory.getLogger(WebAutoConfiguration.class);

    /**
     * {@code BaseEnum} 参数绑定的配置前缀。
     *
     * <p>独立前缀而非塞进已有 {@code ypbin.web.*} 子类：「枚举按 value 绑定」是横跨 JSON / 持久化 /
     * Web 三层的同一约定，各模块用自己的开关便于宿主按需取舍。</p>
     */
    public static final String BASE_ENUM_PREFIX = "ypbin.web.base-enum";

    /**
     * {@code BaseEnum} 参数绑定：让实现 {@link cn.ypbin.starter.core.enums.BaseEnum} 的枚举支持
     * {@code ?status=1} 形式的 URL 参数/表单字段绑定（按 {@code value} 匹配）。
     *
     * <p><b>注册方式</b>：本 bean 只声明转换器，实际注册进 MVC 的 {@code FormattingConversionService}
     * 由 {@link BaseEnumFormatterRegistrar}（{@link WebMvcConfigurer}）完成。分成两个 bean 是为了让
     * 「转换逻辑」可脱离 Spring MVC 单测（直接调 {@code matches}/{@code getConverter}），
     * 也便于宿主用 {@code @ConditionalOnMissingBean} 替换实现。</p>
     *
     * <p><b>不改变既有行为</b>：转换器实现了 {@code ConditionalConverter}，只对实现了
     * {@code BaseEnum} 的目标类型生效；未实现该接口的枚举仍由 Spring 内置
     * {@code StringToEnumConverterFactory} 按常量名绑定，行为不变。
     * 可用 {@code ypbin.web.base-enum.enabled=false} 关闭。</p>
     *
     * @return BaseEnum 转换器工厂
     */
    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnProperty(prefix = WebAutoConfiguration.BASE_ENUM_PREFIX, name = "enabled",
        havingValue = "true", matchIfMissing = true)
    public BaseEnumConverterFactory baseEnumConverterFactory() {
        log.debug("[ypbin-starter] base-enum converter factory registered (value-based enum binding).");
        return new BaseEnumConverterFactory();
    }

    /**
     * 把 {@link BaseEnumConverterFactory} 注册进 Spring MVC 的转换服务。
     *
     * <p>以 {@link WebMvcConfigurer} 形式装配而不是直接操作 {@code WebMvcAutoConfiguration}：
     * {@code WebMvcConfigurer#addFormatters} 是 Spring MVC 提供的唯一稳定扩展点，
     * 由 {@code WebMvcAutoConfigurationAdapter} 在创建 {@code mvcConversionService} 时回调。</p>
     *
     * <p>参数按具体类型 {@link BaseEnumConverterFactory} 注入（而不是泛化的
     * {@link GenericConverter}）：容器里可能还有其它 {@code GenericConverter}，
     * 按泛化类型注入会产生歧义。</p>
     *
     * <p>用 {@code @ConditionalOnBean} 绑定转换器 bean 的存在性：关闭
     * {@code ypbin.web.base-enum.enabled} 时转换器不装配，本配置器也必须一并缺席，
     * 否则会因缺少依赖而启动失败。</p>
     *
     * @param converterFactory BaseEnum 转换器
     * @return MVC 配置器
     */
    @Bean
    @ConditionalOnBean(BaseEnumConverterFactory.class)
    @ConditionalOnMissingBean(name = "baseEnumFormatterRegistrar")
    public WebMvcConfigurer baseEnumFormatterRegistrar(BaseEnumConverterFactory converterFactory) {
        return new WebMvcConfigurer() {
            @Override
            public void addFormatters(FormatterRegistry registry) {
                registry.addConverter(converterFactory);
            }
        };
    }

    /**
     * 全局异常处理器。
     */
    @Bean
    @ConditionalOnMissingBean
    public GlobalExceptionHandler globalExceptionHandler() {
        log.debug("[ypbin-starter] global exception handler registered.");
        return new GlobalExceptionHandler();
    }

    /**
     * CORS 过滤器，仅在 {@code ypbin.web.cors.enabled=true} 时装配。
     */
    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnProperty(prefix = CorsProperties.PREFIX, name = "enabled", havingValue = "true")
    public CorsFilter corsFilter(CorsProperties properties) {
        if (properties.isAllowCredentials()
                && properties.getAllowedOriginPatterns().stream().anyMatch("*"::equals)) {
            // 规范禁止「任意来源 + 携带凭证」，浏览器行为不可预期；与其静默放宽，不如启动即失败并给出提示
            throw new IllegalStateException("ypbin.web.cors 配置非法：allow-credentials=true 与 "
                + "allowed-origin-patterns=* 不能同时使用，请把来源收敛到具体域名（如 https://app.example.com）");
        }
        if (properties.getAllowedOriginPatterns().isEmpty()) {
            log.debug("[ypbin-starter] CORS 未配置来源模式：仅同源请求可通过，跨域请显式配置 "
                + "ypbin.web.cors.allowed-origin-patterns。");
        }
        CorsConfiguration config = new CorsConfiguration();
        properties.getAllowedOriginPatterns().forEach(config::addAllowedOriginPattern);
        properties.getAllowedMethods().forEach(config::addAllowedMethod);
        properties.getAllowedHeaders().forEach(config::addAllowedHeader);
        properties.getExposedHeaders().forEach(config::addExposedHeader);
        config.setAllowCredentials(properties.isAllowCredentials());
        config.setMaxAge(properties.getMaxAge());

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        log.debug("[ypbin-starter] CORS filter enabled.");
        return new CorsFilter(source);
    }

    /**
     * 请求链路 ID 与 MDC 关联过滤器，仅在 {@code ypbin.web.request-id.enabled=true}（默认）时装配。
     *
     * <p>顺序取 {@link Ordered#HIGHEST_PRECEDENCE}：链路 ID 必须尽早写入 MDC，否则过滤器链上游
     * 的日志（含 XSS、黑名单、访问日志等）拿不到该 ID。</p>
     *
     * <p><b>让位规则</b>（web 是 L1，不得依赖 L3 的 cloud-observability，只能按 Bean 名协调）：
     * 同名 {@code requestIdMdcFilter} 存在即退让；由于 cloud-observability 现有的注册 Bean 名是
     * {@code requestIdMdcFilterRegistration}，这里一并纳入让位名单——否则两边会各注册一个过滤器，
     * 同一请求被重复写/清 MDC，链路 ID 在并发复用线程上会互相踩。</p>
     *
     * @param properties 请求 ID 配置
     * @return 过滤器注册
     */
    @Bean
    @ConditionalOnMissingBean(name = {"requestIdMdcFilter", "requestIdMdcFilterRegistration"})
    @ConditionalOnProperty(prefix = RequestIdMdcProperties.PREFIX, name = "enabled", havingValue = "true",
        matchIfMissing = true)
    public FilterRegistrationBean<RequestIdMdcFilter> requestIdMdcFilter(
        RequestIdMdcProperties properties) {
        FilterRegistrationBean<RequestIdMdcFilter> registration = new FilterRegistrationBean<>();
        registration.setFilter(new RequestIdMdcFilter(properties.getHeaderName(), properties.getMdcKey()));
        registration.addUrlPatterns("/*");
        registration.setDispatcherTypes(DispatcherType.REQUEST);
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        registration.setName("ypbinRequestIdMdcFilter");
        log.debug("[ypbin-starter] request-id MDC filter enabled, header={}, mdc-key={}.",
            properties.getHeaderName(), properties.getMdcKey());
        return registration;
    }

    /**
     * 安全响应头过滤器，仅在 {@code ypbin.web.security-headers.enabled=true}（默认）时装配。
     *
     * <p>顺序取 {@link SecurityHeadersFilter#ORDER}：低于本仓的安全过滤器与 XSS 清洗
     * （即「更晚执行」），但仍远早于 MVC——取值理由见该常量说明。</p>
     *
     * @param properties 安全响应头配置
     * @return 过滤器注册
     */
    @Bean
    @ConditionalOnMissingBean(name = "securityHeadersFilterRegistration")
    @ConditionalOnProperty(prefix = SecurityHeadersProperties.PREFIX, name = "enabled", havingValue = "true",
        matchIfMissing = true)
    public FilterRegistrationBean<SecurityHeadersFilter> securityHeadersFilterRegistration(
        SecurityHeadersProperties properties) {
        FilterRegistrationBean<SecurityHeadersFilter> registration = new FilterRegistrationBean<>();
        registration.setFilter(new SecurityHeadersFilter(properties.getHeaders()));
        registration.addUrlPatterns("/*");
        registration.setDispatcherTypes(DispatcherType.REQUEST);
        registration.setOrder(SecurityHeadersFilter.ORDER);
        registration.setName("ypbinSecurityHeadersFilter");
        log.debug("[ypbin-starter] security headers filter enabled, headers={}.", properties.getHeaders().keySet());
        return registration;
    }

    /**
     * 可重复读请求过滤器，仅在 {@code ypbin.web.repeatable-read.enabled=true} 时装配。
     *
     * <p>以最高优先级排在其它过滤器之前，把带 body 的请求包装为可重复读，供 XSS、签名、
     * 日志等下游复用同一份缓存请求，避免各自包装与 body 读取冲突。签名等模块需要读 body 时
     * 应开启本项。</p>
     *
     * <p>缓存上限默认 10MB（{@link RepeatableReadProperties#getMaxBodyBytes()}，配置项
     * {@code ypbin.web.repeatable-read.max-body-bytes}），超限请求在包装阶段即被拒绝读取。</p>
     */
    @Bean
    // 集合贡献者：按 Bean 名精确让位，不能按返回类型——宿主只要定义任意一个 FilterRegistrationBean，
    // 类型级条件就会把本过滤器静默挤掉
    @ConditionalOnMissingBean(name = "repeatableReadRequestFilterRegistration")
    @ConditionalOnProperty(prefix = RepeatableReadProperties.PREFIX, name = "enabled", havingValue = "true")
    public FilterRegistrationBean<RepeatableReadRequestFilter> repeatableReadRequestFilterRegistration(
        RepeatableReadProperties properties, ObjectProvider<ObjectMapper> objectMapperProvider) {
        FilterRegistrationBean<RepeatableReadRequestFilter> registration = new FilterRegistrationBean<>();
        registration.setFilter(new RepeatableReadRequestFilter(properties.getMaxBodyBytes(),
            objectMapperProvider.getIfAvailable(ObjectMapper::new)));
        registration.addUrlPatterns("/*");
        registration.setDispatcherTypes(DispatcherType.REQUEST);
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        registration.setName("ypbinRepeatableReadRequestFilter");
        log.debug("[ypbin-starter] repeatable-read request filter enabled, max-body-bytes={}.",
            properties.getMaxBodyBytes());
        return registration;
    }

    /**
     * XSS 过滤器，仅在 {@code ypbin.web.xss.enabled=true} 时装配。
     *
     * <p>用 {@link FilterRegistrationBean} 注册以便控制顺序（较高优先级，尽早清洗），
     * 仅作用于普通请求，不拦截异步分发。</p>
     */
    @Bean
    // 同上：集合贡献者必须按名让位，否则宿主任意 FilterRegistrationBean 都会挤掉 XSS 过滤器
    @ConditionalOnMissingBean(name = "xssFilterRegistration")
    @ConditionalOnProperty(prefix = XssProperties.PREFIX, name = "enabled", havingValue = "true")
    public FilterRegistrationBean<XssFilter> xssFilterRegistration(XssProperties properties) {
        FilterRegistrationBean<XssFilter> registration = new FilterRegistrationBean<>();
        registration.setFilter(new XssFilter(properties.getExcludes()));
        registration.addUrlPatterns("/*");
        registration.setDispatcherTypes(DispatcherType.REQUEST);
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 100);
        registration.setName("ypbinXssFilter");
        log.debug("[ypbin-starter] XSS filter enabled.");
        return registration;
    }

    /**
     * 访问黑名单过滤器，仅在 {@code ypbin.security.blocklist.enabled=true} 且存在存储实现时装配。
     *
     * <p>依赖的 {@link BlocklistStore} 由 starter-security 提供（Redis 或内存）；本模块不直接依赖
     * security，因此用 {@link ConditionalOnBean} 绑定，未引入 security 的宿主不会装配本过滤器。</p>
     */
    @Bean
    @ConditionalOnMissingBean(name = "accessBlocklistFilterRegistration")
    @ConditionalOnBean(BlocklistStore.class)
    @ConditionalOnProperty(prefix = BlocklistProperties.PREFIX, name = "enabled", havingValue = "true")
    public FilterRegistrationBean<AccessBlocklistFilter> accessBlocklistFilterRegistration(
        BlocklistProperties properties,
        BlocklistMatcher matcher,
        BlocklistStore store,
        ClientIpResolver clientIpResolver,
        ObjectProvider<ObjectMapper> objectMapperProvider) {
        FilterRegistrationBean<AccessBlocklistFilter> registration = new FilterRegistrationBean<>();
        registration.setFilter(new AccessBlocklistFilter(properties, matcher, store, clientIpResolver,
            objectMapperProvider.getIfAvailable(ObjectMapper::new)));
        registration.addUrlPatterns("/*");
        registration.setDispatcherTypes(DispatcherType.REQUEST);
        registration.setOrder(properties.getOrder());
        registration.setName("ypbinAccessBlocklistFilter");
        log.debug("[ypbin-starter] access blocklist filter enabled.");
        return registration;
    }
}
