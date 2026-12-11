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
package cn.ypbin.starter.log.autoconfigure;

import cn.ypbin.starter.core.blocklist.ClientIpResolver;
import cn.ypbin.starter.log.aspect.LogAspect;
import cn.ypbin.starter.log.core.IpLocationResolver;
import cn.ypbin.starter.log.core.LogClientProvider;
import cn.ypbin.starter.log.core.LogUserProvider;
import cn.ypbin.starter.log.dao.DefaultLogDao;
import cn.ypbin.starter.log.dao.LogDao;
import cn.ypbin.starter.log.enums.Include;
import cn.ypbin.starter.log.event.LogEventListener;
import cn.ypbin.starter.log.support.LogCollector;
import cn.ypbin.starter.log.support.LogMaskModule;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.aspectj.lang.ProceedingJoinPoint;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import tools.jackson.databind.ObjectMapper;

/**
 * 操作日志自动配置。
 *
 * <p>装配日志切面及其依赖：{@link LogDao}（默认打印）、{@link LogUserProvider}（默认空）、
 * {@link LogCollector}。仅在 AOP 存在且 {@code ypbin.log.enabled=true} 时生效，
 * 所有 Bean 均可被业务方覆盖。</p>
 *
 * <p><strong>微服务跨服务上报</strong>：宿主提供 {@code RemoteLogIngestClient} Bean 时，
 * {@link RemoteLogAutoConfiguration} 会先于本类装配远端 {@link LogDao}，本类的默认实现随之退让——
 * 宿主既不需要自己实现 {@code LogDao}，也不需要写任何装配顺序注解。</p>
 *
 * @author wenbin
 * @since 2026-07-30
 */
@AutoConfiguration
@ConditionalOnClass(ProceedingJoinPoint.class)
@ConditionalOnProperty(prefix = LogProperties.PREFIX, name = "enabled", havingValue = "true", matchIfMissing = true)
@EnableConfigurationProperties(LogProperties.class)
public class LogAutoConfiguration {

    private static final Logger log = LoggerFactory.getLogger(LogAutoConfiguration.class);

    @Bean
    @ConditionalOnMissingBean
    public LogDao logDao() {
        // 启动期显式告知：默认实现只把操作日志打到日志文件、不落库。否则宿主"以为已落库、查库/查表为空"
        // 属于最难排查的一类静默失效（无异常、无提示），这里用一行 INFO 把事实摆出来。
        log.info("[ypbin-starter] 未检测到自定义 LogDao 或 RemoteLogIngestClient，操作日志不会落库，"
            + "仅打印到 ypbin.access-log 日志；需要持久化请提供 LogDao Bean，微服务跨服务上报请提供"
            + " RemoteLogIngestClient Bean（starter 会自动装配远端实现）。");
        return new DefaultLogDao();
    }

    @Bean
    @ConditionalOnMissingBean
    public LogUserProvider logUserProvider() {
        return Optional::empty;
    }

    @Bean
    @ConditionalOnMissingBean
    public LogClientProvider logClientProvider() {
        return Optional::empty;
    }

    /**
     * 默认 IP 归属地解析器：返回 null（不解析）。业务方接 ip2region 等实现自定义 Bean 覆盖即可。
     */
    @Bean
    @ConditionalOnMissingBean
    @Nullable
    public IpLocationResolver ipLocationResolver() {
        return ip -> null;
    }

    @Bean(name = "logCollector")
    @ConditionalOnMissingBean
    public LogCollector logCollectorWithClientIpResolver(LogUserProvider userProvider,
        LogClientProvider clientProvider, IpLocationResolver ipLocationResolver,
        ObjectProvider<ObjectMapper> objectMapperProvider,
        ObjectProvider<ClientIpResolver> clientIpResolverProvider) {
        // 与黑名单过滤器共用可信代理规则；解析器缺失时退化为只认直连地址
        ClientIpResolver clientIpResolver = clientIpResolverProvider.getIfAvailable(
            () -> new ClientIpResolver(List.of()));
        return createLogCollector(userProvider, clientProvider, ipLocationResolver, objectMapperProvider,
            clientIpResolver);
    }

    /**
     * 保留旧方法签名以维持二进制兼容；实际 Bean 由
     * {@link #logCollectorWithClientIpResolver(LogUserProvider, LogClientProvider, IpLocationResolver,
     * ObjectProvider, ObjectProvider)} 注册。
     *
     * @param userProvider         操作人提供者
     * @param clientProvider       登录客户端提供者
     * @param ipLocationResolver   IP 归属地解析器
     * @param objectMapperProvider ObjectMapper 提供者
     * @return 日志采集器
     * @deprecated 由容器装配 {@link LogCollector}，不要直接调用本方法
     */
    @Deprecated(since = "4.4.0", forRemoval = false)
    public LogCollector logCollector(LogUserProvider userProvider, LogClientProvider clientProvider,
        IpLocationResolver ipLocationResolver, ObjectProvider<ObjectMapper> objectMapperProvider) {
        return createLogCollector(userProvider, clientProvider, ipLocationResolver, objectMapperProvider,
            new ClientIpResolver(List.of()));
    }

    private LogCollector createLogCollector(LogUserProvider userProvider, LogClientProvider clientProvider,
        IpLocationResolver ipLocationResolver, ObjectProvider<ObjectMapper> objectMapperProvider,
        ClientIpResolver clientIpResolver) {
        // 复用容器中的 ObjectMapper（继承 json 模块配置），无则退化为默认实例；
        // rebuild() 隔离出日志专用实例，注册 @LogMask 与敏感字段名兜底，避免明文口令/token 落库
        ObjectMapper base = objectMapperProvider.getIfAvailable(ObjectMapper::new);
        ObjectMapper objectMapper = base.rebuild()
            .addModule(new LogMaskModule())
            .build();
        return new LogCollector(userProvider, clientProvider, ipLocationResolver, objectMapper, clientIpResolver);
    }

    /**
     * 操作日志持久化执行器的持有者（log 模块自管，不依赖宿主的 {@code @EnableAsync}）。
     *
     * <p><strong>为什么自建而不是用 {@code @Async}</strong>：{@code @Async} 只有在宿主开启
     * {@code @EnableAsync} 时才生效，log 模块不提供该开关——只引 log 模块的宿主会静默变成
     * 「在请求线程里同步落库」，日志落库耗时直接计入接口响应时间。</p>
     *
     * <p><strong>为什么返回 {@link LogExecutorHolder} 而不是 {@link ExecutorService}</strong>：
     * {@code ExecutorService} 是 {@code Executor}，直接注册会让 Boot 的
     * {@code TaskExecutionAutoConfiguration}（{@code @ConditionalOnMissingBean(Executor.class)}）
     * 不再创建 {@code applicationTaskExecutor}，宿主的 {@code @Async} 会失去默认执行器。持有者不实现
     * 任何执行器接口，因此不参与该条件判定。</p>
     *
     * <p>线程池固定大小 + 有界队列 + {@link ThreadPoolExecutor.CallerRunsPolicy}：队列满时在调用线程
     * 执行，压力回传给业务方而不是丢日志（审计记录丢失比一次慢调用更糟）。{@code async=false} 时不装配，
     * 监听器退化为同步。</p>
     *
     * @param properties 日志配置
     * @return 执行器持有者
     */
    @Bean(name = "logExecutorHolder")
    @ConditionalOnMissingBean(name = "logExecutorHolder")
    @ConditionalOnProperty(prefix = LogProperties.PREFIX, name = "async", havingValue = "true",
        matchIfMissing = true)
    public LogExecutorHolder logExecutorHolder(LogProperties properties) {
        return new LogExecutorHolder(buildLogExecutor(properties));
    }

    /**
     * 公开 API 兼容入口（<b>不再注册为 Bean</b>）。
     *
     * <p>本方法保留原签名仅为向后兼容：执行器 Bean 改为 {@link LogExecutorHolder} 类型
     * （避免以 {@code Executor} 类型暴露而顶掉 Boot 的 {@code applicationTaskExecutor}）。
     * 这里每次调用都会新建一个线程池，<strong>调用方负责关闭</strong>；容器装配走
     * {@link #logExecutorHolder(LogProperties)}。</p>
     *
     * @param properties 日志配置
     * @return 新建的日志执行器（调用方负责 shutdown）
     * @deprecated 由 {@link #logExecutorHolder(LogProperties)} 提供 Bean
     */
    @Deprecated(since = "4.4.2", forRemoval = false)
    public ExecutorService logExecutor(LogProperties properties) {
        return buildLogExecutor(properties);
    }

    private static ExecutorService buildLogExecutor(LogProperties properties) {
        int poolSize = Math.max(1, properties.getAsyncPoolSize());
        int queueCapacity = Math.max(1, properties.getAsyncQueueCapacity());
        AtomicInteger sequence = new AtomicInteger();
        ThreadPoolExecutor executor = new ThreadPoolExecutor(poolSize, poolSize, 60L, TimeUnit.SECONDS,
            new LinkedBlockingQueue<>(queueCapacity),
            runnable -> {
                Thread thread = new Thread(runnable, "ypbin-log-" + sequence.incrementAndGet());
                thread.setDaemon(true);
                return thread;
            },
            new ThreadPoolExecutor.CallerRunsPolicy());
        executor.allowCoreThreadTimeOut(true);
        log.info("[ypbin-starter] 操作日志异步执行器已启用：poolSize={}, queueCapacity={}。",
            poolSize, queueCapacity);
        return executor;
    }

    /**
     * 操作日志事件监听器（异步提交到 log 模块自管执行器；未装配执行器时同步落库）。
     *
     * <p>依赖用 {@link LogExecutorHolder} 而不是 {@link ExecutorService}：后者按类型注入会与宿主
     * 自带的 {@code ExecutorService} Bean 冲突（{@code NoUniqueBeanDefinitionException}，
     * 启动直接失败）。</p>
     *
     * @param logDao         日志持久化入口
     * @param holderProvider log 模块自管的执行器持有者（可选）
     * @return 事件监听器
     */
    @Bean
    @ConditionalOnMissingBean
    public LogEventListener logEventListener(LogDao logDao, ObjectProvider<LogExecutorHolder> holderProvider) {
        LogExecutorHolder holder = holderProvider.getIfAvailable();
        return new LogEventListener(logDao, holder == null ? null : holder.getExecutor());
    }

    /**
     * 公开 API 兼容入口（<b>不再注册为 Bean</b>）。
     *
     * <p>本方法保留原签名仅为向后兼容：需要注入 log 模块自管执行器后，{@code @Bean} 方法增加了
     * {@link ObjectProvider} 参数。没有 {@code @Bean}，Spring 不会调用它，返回的监听器是同步落库形态。</p>
     *
     * @param logDao 日志持久化入口
     * @return 同步形态的事件监听器
     * @deprecated 由 {@link #logEventListener(LogDao, ObjectProvider)} 提供 Bean
     */
    @Deprecated(since = "4.4.2", forRemoval = false)
    public LogEventListener logEventListener(LogDao logDao) {
        return new LogEventListener(logDao);
    }

    @Bean
    @ConditionalOnMissingBean
    public LogAspect logAspect(LogCollector collector, ApplicationEventPublisher eventPublisher, LogProperties properties) {
        Set<Include> includes = (properties.getIncludes() != null && !properties.getIncludes().isEmpty())
            ? properties.getIncludes()
            : Include.defaultIncludes();
        // INFO 级：让运维能在启动日志里确认"切面确实注册了"，以及用的哪个采集器。
        // 采集器由本配置类的 logCollector() 兜底提供（@ConditionalOnMissingBean），宿主无需自行实现 LogCollector。
        log.info("[ypbin-starter] 操作日志切面已启用：collector={}, includes={}。",
            collector.getClass().getName(), includes);
        return new LogAspect(collector, eventPublisher, includes);
    }
}
