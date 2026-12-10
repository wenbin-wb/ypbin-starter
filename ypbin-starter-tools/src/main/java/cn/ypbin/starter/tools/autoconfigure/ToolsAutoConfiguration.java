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
package cn.ypbin.starter.tools.autoconfigure;

import cn.ypbin.starter.tools.idempotent.IdempotentAspect;
import cn.ypbin.starter.tools.idempotent.IdempotentPointcut;
import cn.ypbin.starter.tools.idempotent.IdempotentStore;
import cn.ypbin.starter.tools.idempotent.InMemoryIdempotentStore;
import cn.ypbin.starter.tools.idempotent.RedisIdempotentStore;
import cn.ypbin.starter.tools.limiter.InMemoryRateLimiterStore;
import cn.ypbin.starter.tools.limiter.RateLimitAspect;
import cn.ypbin.starter.tools.limiter.RateLimitPointcut;
import cn.ypbin.starter.tools.limiter.RateLimitProperties;
import cn.ypbin.starter.tools.limiter.RateLimiterStore;
import cn.ypbin.starter.tools.limiter.RedisRateLimiterStore;
import cn.ypbin.starter.tools.lock.DistributedLockAspect;
import cn.ypbin.starter.tools.lock.DistributedLockPointcut;
import cn.ypbin.starter.tools.lock.InMemoryLockService;
import cn.ypbin.starter.tools.lock.LockRenewalScheduler;
import cn.ypbin.starter.tools.lock.LockService;
import cn.ypbin.starter.tools.lock.RedisLockService;
import cn.ypbin.starter.tools.lock.ScheduledLockRenewalScheduler;
import cn.ypbin.starter.tools.support.RequestUtils;
import jakarta.annotation.PostConstruct;
import org.aspectj.lang.ProceedingJoinPoint;
import org.springframework.aop.Advisor;
import org.springframework.aop.support.DefaultPointcutAdvisor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigureAfter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * 工具模块自动配置。
 *
 * <p>装配限流 / 幂等 / 分布式锁能力及其切面。三类存储均优先用 Redis 分布式实现（存在 Redis 时），
 * 否则退化为本地内存实现；两者均可被业务方自定义 Bean 覆盖。仅在 AOP 存在时生效。</p>
 *
 * <p>切面按「自定义切点 + {@link Advisor}」装配（而非 AspectJ {@code @Aspect} 注解表达式）：注解挂在接口方法上、
 * 调用方持有 JDK 动态代理时，{@code @annotation} 按实现方法匹配会完全不织入。每个能力一个
 * {@link DefaultPointcutAdvisor}，切点自行解析注解（实现方法 → 目标类 → 接口方法 → 接口类），
 * 两种代理模式行为一致；切面 Bean 与 Advisor 均保留 {@code @ConditionalOnMissingBean} 与原有开关，
 * 宿主自定义实现仍可覆盖。</p>
 *
 * <p><strong>为何把 Redis 实现放进嵌套的 {@link RedisStoreConfiguration}（而非本类的 {@code @Bean} 方法）：</strong>
 * 方法级 {@code @ConditionalOnClass} 只能阻止 Bean 注册，阻止不了 Spring 对配置类做方法内省——处理配置类时
 * 会加载所有 {@code @Bean} 方法的参/返回类型，若签名里含 {@code StringRedisTemplate} 而 classpath 无
 * spring-data-redis，内省阶段即抛 {@code NoClassDefFoundError}，条件根本来不及生效。故 Redis 相关 Bean 收拢到
 * <strong>类级</strong> {@code @ConditionalOnClass(StringRedisTemplate.class)} 的嵌套配置：类级条件在内省该类方法
 * <em>之前</em>评估，无 Redis 时整个类被跳过，本类内省时不碰任何 Redis 类型。这是隔离可选依赖的标准做法。</p>
 *
 * <p><strong>装配顺序：</strong>用 {@code @Import} 引入 Redis 配置——被 import 的配置类先于本类自身的
 * {@code @Bean} 方法注册，故 Redis 存储先注册，内存兜底的 {@code @ConditionalOnMissingBean} 便正确退让。
 * （不依赖嵌套类声明顺序，那不可靠。）</p>
 *
 * @author wenbin
 * @since 2026-07-30
 */
@AutoConfiguration
@ConditionalOnClass(ProceedingJoinPoint.class)
@AutoConfigureAfter(name = "org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration")
@Import(ToolsAutoConfiguration.RedisStoreConfiguration.class)
@EnableConfigurationProperties({RateLimitProperties.class, ToolsProperties.class})
public class ToolsAutoConfiguration {

    private final ToolsProperties toolsProperties;

    /**
     * 兼容构造：保留历史上的公开无参构造，避免打断以 {@code new ToolsAutoConfiguration()} 方式
     * 使用的宿主（公开 API 向后兼容门禁要求）。Spring 装配走下面的注入构造。
     */
    public ToolsAutoConfiguration() {
        this(new ToolsProperties());
    }

    /**
     * 模块级配置需要在启动时下发给静态工具类：{@code RequestUtils} 是静态门面，
     * 无法直接注入 {@code @ConfigurationProperties}。
     *
     * @param toolsProperties 模块级配置
     */
    @Autowired
    public ToolsAutoConfiguration(ToolsProperties toolsProperties) {
        this.toolsProperties = toolsProperties;
    }

    /**
     * 下发可信代理配置，使 {@code getClientIp(true)} 与 core/sign/log 的解析口径一致。
     */
    @PostConstruct
    void applyClientIpConfiguration() {
        RequestUtils.configureTrustedProxies(toolsProperties.getTrustedProxies());
    }

    /**
     * 幂等能力配置前缀。
     *
     * <p>幂等只有装配开关（{@code enabled}）与存储选择开关（{@code distributed}）、没有绑定字段，
     * 故前缀常量就近定义在本自动配置类内；本类承载两个前缀，故不采用通用的 {@code PREFIX} 命名。</p>
     */
    public static final String IDEMPOTENT_PREFIX = "ypbin.tools.idempotent";

    /**
     * 注解分布式锁配置前缀（{@link DistributedLock} 切面与续期调度器）。
     *
     * <p>与租约锁前缀 {@code ypbin.lock}（{@code LeaseLockProperties}）是两套互不影响的能力：
     * 本前缀只控制注解锁切面是否装配，没有绑定字段，故常量就近定义在本自动配置类内。</p>
     */
    public static final String LOCK_PREFIX = "ypbin.tools.lock";

    /**
     * 内存限流存储：兜底，仅当容器中不存在任何 {@link RateLimiterStore} 时装配
     * （Redis 实现存在时即退让）。
     */
    @Bean
    @ConditionalOnMissingBean(RateLimiterStore.class)
    public RateLimiterStore inMemoryRateLimiterStore() {
        return new InMemoryRateLimiterStore();
    }

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnProperty(prefix = RateLimitProperties.PREFIX, name = "enabled", havingValue = "true", matchIfMissing = true)
    public RateLimitAspect rateLimitAspect(RateLimiterStore store, RateLimitProperties properties) {
        return new RateLimitAspect(store, properties.isTrustForwarded());
    }

    /**
     * 限流切面装配：自定义切点同时覆盖实现类方法、目标类、接口方法与接口类上的 {@code @RateLimit}，
     * CGLIB / JDK 两种代理行为一致。
     *
     * @param aspect 限流切面
     * @return 切面顾问
     */
    @Bean
    @ConditionalOnMissingBean(name = "rateLimitAdvisor")
    @ConditionalOnProperty(prefix = RateLimitProperties.PREFIX, name = "enabled", havingValue = "true", matchIfMissing = true)
    public Advisor rateLimitAdvisor(RateLimitAspect aspect) {
        return new DefaultPointcutAdvisor(new RateLimitPointcut(), aspect);
    }

    /**
     * 内存幂等存储：兜底，仅当容器中不存在任何 {@link IdempotentStore} 时装配。
     */
    @Bean
    @ConditionalOnMissingBean(IdempotentStore.class)
    public IdempotentStore inMemoryIdempotentStore() {
        return new InMemoryIdempotentStore();
    }

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnProperty(prefix = IDEMPOTENT_PREFIX, name = "enabled", havingValue = "true", matchIfMissing = true)
    public IdempotentAspect idempotentAspect(IdempotentStore store) {
        return new IdempotentAspect(store);
    }

    /**
     * 幂等切面装配：自定义切点同时覆盖实现类方法、目标类、接口方法与接口类上的 {@code @Idempotent}，
     * CGLIB / JDK 两种代理行为一致。
     *
     * @param aspect 幂等切面
     * @return 切面顾问
     */
    @Bean
    @ConditionalOnMissingBean(name = "idempotentAdvisor")
    @ConditionalOnProperty(prefix = IDEMPOTENT_PREFIX, name = "enabled", havingValue = "true", matchIfMissing = true)
    public Advisor idempotentAdvisor(IdempotentAspect aspect) {
        return new DefaultPointcutAdvisor(new IdempotentPointcut(), aspect);
    }

    /**
     * 内存单机锁：兜底，仅当容器中不存在任何 {@link LockService} 时装配。
     */
    @Bean
    @ConditionalOnMissingBean(LockService.class)
    public LockService inMemoryLockService() {
        return new InMemoryLockService();
    }

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnProperty(prefix = LOCK_PREFIX, name = "enabled", havingValue = "true", matchIfMissing = true)
    public DistributedLockAspect distributedLockAspect(LockService lockService,
                                                       LockRenewalScheduler lockRenewalScheduler) {
        return new DistributedLockAspect(lockService, lockRenewalScheduler);
    }

    /**
     * 分布式锁切面装配：自定义切点同时覆盖实现类方法、目标类、接口方法与接口类上的 {@code @DistributedLock}，
     * CGLIB / JDK 两种代理行为一致。
     *
     * @param aspect 分布式锁切面
     * @return 切面顾问
     */
    @Bean
    @ConditionalOnMissingBean(name = "distributedLockAdvisor")
    @ConditionalOnProperty(prefix = LOCK_PREFIX, name = "enabled", havingValue = "true", matchIfMissing = true)
    public Advisor distributedLockAdvisor(DistributedLockAspect aspect) {
        return new DefaultPointcutAdvisor(new DistributedLockPointcut(), aspect);
    }

    /**
     * 注解锁自动续期的调度器（独立于租约锁看门狗，见 {@link LockRenewalScheduler} 的说明）。
     *
     * <p>与切面同受 {@code ypbin.tools.lock.enabled} 约束：关掉注解锁能力时不必再留一个空调度器。
     * {@code ScheduledThreadPoolExecutor} 按需建线程，未注册续期时不产生任何线程。</p>
     */
    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnProperty(prefix = LOCK_PREFIX, name = "enabled", havingValue = "true", matchIfMissing = true)
    public LockRenewalScheduler lockRenewalScheduler() {
        return new ScheduledLockRenewalScheduler();
    }

    /**
     * Redis 分布式存储配置。类级 {@code @ConditionalOnClass(StringRedisTemplate.class)}：无 Redis 时整个类被
     * 跳过、其 {@code @Bean} 方法不被内省，从而外层配置在无 spring-data-redis 环境下也能正常启动。
     *
     * <p>各 Redis Bean 带 {@code @ConditionalOnMissingBean}，且经 {@code @Import} 先于外层内存兜底注册，
     * 故存在 Redis 时优先生效、内存兜底退让；{@code distributed=false} 可强制走内存实现。</p>
     *
     * <p>类级 {@code @ConditionalOnClass} 只判断 classpath 是否有该类，不代表容器里真有可用的
     * {@link StringRedisTemplate} Bean（如未配置 Redis 连接、或测试环境只引入了依赖未装配自动配置）。
     * 叠加 {@code @ConditionalOnBean(StringRedisTemplate.class)}，两者都满足才展开本配置，避免 Redis Bean
     * 因缺少注入源在启动期抛 {@code UnsatisfiedDependencyException}。</p>
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(StringRedisTemplate.class)
    @ConditionalOnBean(StringRedisTemplate.class)
    static class RedisStoreConfiguration {

        /**
         * Redis 分布式限流存储：存在 Redis 且开启分布式（默认）时优先装配。
         */
        @Bean
        @ConditionalOnMissingBean(RateLimiterStore.class)
        @ConditionalOnProperty(prefix = RateLimitProperties.PREFIX, name = "distributed", havingValue = "true", matchIfMissing = true)
        public RateLimiterStore redisRateLimiterStore(StringRedisTemplate redisTemplate) {
            return new RedisRateLimiterStore(redisTemplate);
        }

        /**
         * Redis 分布式幂等存储：存在 Redis 且开启分布式（默认）时优先装配。
         */
        @Bean
        @ConditionalOnMissingBean(IdempotentStore.class)
        @ConditionalOnProperty(prefix = IDEMPOTENT_PREFIX, name = "distributed", havingValue = "true", matchIfMissing = true)
        public IdempotentStore redisIdempotentStore(StringRedisTemplate redisTemplate) {
            return new RedisIdempotentStore(redisTemplate);
        }

        /**
         * Redis 分布式锁：存在 Redis 时优先装配。
         */
        @Bean
        @ConditionalOnMissingBean(LockService.class)
        public LockService redisLockService(StringRedisTemplate redisTemplate) {
            return new RedisLockService(redisTemplate);
        }
    }
}
