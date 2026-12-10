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
package cn.ypbin.starter.tenant.autoconfigure;

import cn.ypbin.starter.core.context.ContextPropagator;
import cn.ypbin.starter.data.core.InnerInterceptorProvider;
import cn.ypbin.starter.tenant.aspect.TenantIgnoreAspect;
import cn.ypbin.starter.tenant.aspect.TenantIgnorePointcut;
import cn.ypbin.starter.tenant.core.TenantContext;
import cn.ypbin.starter.tenant.core.TenantContextPropagator;
import cn.ypbin.starter.tenant.core.TenantProvider;
import cn.ypbin.starter.tenant.core.TenantThreadLocalAccessor;
import cn.ypbin.starter.tenant.handler.DefaultTenantLineHandler;
import cn.ypbin.starter.tenant.handler.StrictTenantLineInnerInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.InnerInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.TenantLineInnerInterceptor;
import io.micrometer.context.ContextRegistry;
import io.micrometer.context.ThreadLocalAccessor;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.aop.Advisor;
import org.springframework.aop.support.DefaultPointcutAdvisor;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

/**
 * 多租户自动配置。
 *
 * <p>仅在 {@code ypbin.tenant.enabled=true} 时生效。通过 {@link InnerInterceptorProvider}
 * 以租户专用 order 向 data 模块贡献 {@link TenantLineInnerInterceptor}，确保其排在分页之前。
 * 租户来源由 {@link TenantProvider} 提供，默认返回空（不追加租户条件），业务方覆盖以对接实际来源。</p>
 *
 * <p>忽略租户切面按「自定义切点 + {@link Advisor}」装配（而非 AspectJ {@code @Aspect} 注解表达式）：
 * 注解挂在接口方法或接口类上、调用方持有 JDK 动态代理时，{@code @annotation}/{@code @within}
 * 按实现方法/目标类匹配会完全不织入。切点（{@link TenantIgnorePointcut}）自行逐层解析注解，
 * 两种代理模式行为一致；切面 Bean 与 Advisor 均保留 {@code @ConditionalOnMissingBean}，
 * 宿主自定义实现仍可覆盖。</p>
 *
 * @author wenbin
 * @since 2026-07-30
 */
@AutoConfiguration
@ConditionalOnClass(TenantLineInnerInterceptor.class)
@ConditionalOnProperty(prefix = TenantProperties.PREFIX, name = "enabled", havingValue = "true")
@EnableConfigurationProperties(TenantProperties.class)
@Import(TenantAutoConfiguration.ContextPropagationConfiguration.class)
public class TenantAutoConfiguration {

    private static final Logger log = LoggerFactory.getLogger(TenantAutoConfiguration.class);

    @Bean
    @ConditionalOnMissingBean
    public TenantProvider tenantProvider() {
        log.warn("[ypbin-starter] 使用默认租户提供者（始终返回空租户）。请提供 TenantProvider 实现以启用真正的租户隔离。");
        return Optional::empty;
    }

    @Bean
    @ConditionalOnMissingBean(name = "tenantInnerInterceptorProvider")
    public InnerInterceptorProvider tenantInnerInterceptorProvider(TenantProvider tenantProvider,
                                                                   TenantProperties properties) {
        return new InnerInterceptorProvider() {
            @Override
            public InnerInterceptor getInnerInterceptor() {
                return new StrictTenantLineInnerInterceptor(
                    new DefaultTenantLineHandler(tenantProvider, properties));
            }

            @Override
            public int getOrder() {
                return ORDER_TENANT;
            }
        };
    }

    /**
     * 忽略租户切面：{@code @TenantIgnore} 方法作用域内临时放行租户隔离。
     */
    @Bean
    @ConditionalOnMissingBean
    public TenantIgnoreAspect tenantIgnoreAspect() {
        return new TenantIgnoreAspect();
    }

    /**
     * 忽略租户切面装配：自定义切点同时覆盖实现类方法、目标类、接口方法与接口类上的 {@code @TenantIgnore}，
     * CGLIB / JDK 两种代理行为一致。
     *
     * @param aspect 忽略租户切面
     * @return 切面顾问
     */
    @Bean
    @ConditionalOnMissingBean(name = "tenantIgnoreAdvisor")
    public Advisor tenantIgnoreAdvisor(TenantIgnoreAspect aspect) {
        return new DefaultPointcutAdvisor(new TenantIgnorePointcut(), aspect);
    }

    /**
     * 租户上下文跨线程传播器：使异步任务子线程继承租户与忽略状态。
     */
    @Bean
    @ConditionalOnMissingBean
    public ContextPropagator<TenantContext.ContextSnapshot> tenantContextPropagator() {
        return new TenantContextPropagator();
    }

    /**
     * Reactor 跨线程租户传播：实现 {@link ThreadLocalAccessor} 并注册为 Bean，
     * Spring Boot 4 的 ObservationAutoConfiguration 自动将其加入全局 ContextRegistry，
     * Reactor 3.5+ 在每次线程切换时自动快照/还原租户上下文，保持隔离。
     * 仅在 context-propagation 在 classpath 时生效。
     */
    /**
     * 公开 API 兼容入口（<b>不再注册为 Bean</b>）。
     *
     * <p>issue #196 修复后该访问器由 {@link ContextPropagationConfiguration} 提供。本方法保留原签名
     * 仅为公开 API 向后兼容：没有 {@code @Bean}，Spring 不会调用它；方法体内的
     * {@link ContextRegistry} 只在显式调用时才解析。</p>
     *
     * @return 租户上下文访问器
     * @deprecated 4.4.2 起由 {@link ContextPropagationConfiguration} 提供
     */
    @Deprecated(since = "4.4.2", forRemoval = false)
    public TenantThreadLocalAccessor tenantThreadLocalAccessor() {
        TenantThreadLocalAccessor accessor = new TenantThreadLocalAccessor();
        ContextRegistry.getInstance().registerThreadLocalAccessor(accessor);
        return accessor;
    }

    /**
     * 仅当 context-propagation 与 ContextRegistry 都在 classpath 时装配 Reactor 跨线程租户透传。
     *
     * <p>用<b>类级</b>条件而不是把 {@code @ConditionalOnClass} 放在 {@code @Bean} 方法上（issue #196）：
     * 外层类只要加载，方法体与方法签名引用的 {@link ContextRegistry} 就会在条件求值/内省阶段被链接；
     * 未引入 micrometer context-propagation 的宿主会抛 {@code NoClassDefFoundError}。</p>
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass({ThreadLocalAccessor.class, ContextRegistry.class})
    static class ContextPropagationConfiguration {

        /**
         * Reactor 跨线程租户传播：注册 {@link ThreadLocalAccessor} 到全局 {@link ContextRegistry}。
         *
         * @return 租户上下文访问器
         */
        @Bean
        @ConditionalOnMissingBean(TenantThreadLocalAccessor.class)
        TenantThreadLocalAccessor tenantThreadLocalAccessor() {
            TenantThreadLocalAccessor accessor = new TenantThreadLocalAccessor();
            // 显式注册到全局 ContextRegistry，不依赖 ObservationAutoConfiguration 的执行顺序；
            // ContextRegistry 支持重复注册同一 key（幂等）
            ContextRegistry.getInstance().registerThreadLocalAccessor(accessor);
            log.debug("[ypbin-tenant] TenantThreadLocalAccessor registered to ContextRegistry");
            return accessor;
        }
    }
}
