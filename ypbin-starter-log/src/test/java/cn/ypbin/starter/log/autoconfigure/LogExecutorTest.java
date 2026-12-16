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

import static org.assertj.core.api.Assertions.assertThat;

import cn.ypbin.starter.log.dao.LogDao;
import cn.ypbin.starter.log.model.LogRecord;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.task.TaskExecutionAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * {@link LogAutoConfiguration} 的执行器装配测试。
 *
 * <p>两条核心约束：① 线程数与队列必须有界（日志落库不能无限堆积内存），非法配置要被归一而不是让
 * 线程池构造抛异常；② log 模块的执行器<strong>不得</strong>以 {@code Executor} 类型暴露给容器——
 * 否则 Boot 的 {@code applicationTaskExecutor}（{@code @ConditionalOnMissingBean(Executor.class)}）
 * 不再创建，宿主的 {@code @Async} 失去默认执行器。</p>
 *
 * @author wenbin
 * @since 2026-12-11
 */
class LogExecutorTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(TaskExecutionAutoConfiguration.class,
            LogAutoConfiguration.class))
        .withBean(LogDao.class, () -> logRecord -> { })
        .withPropertyValues("ypbin.log.enabled=true");

    @Test
    void shouldHonorConfiguredPoolSizeAndQueueCapacity() {
        LogProperties properties = new LogProperties();
        properties.setAsyncPoolSize(3);
        properties.setAsyncQueueCapacity(50);

        LogExecutorHolder holder = new LogAutoConfiguration().logExecutorHolder(properties);
        try {
            ThreadPoolExecutor pool = (ThreadPoolExecutor) holder.getExecutor();
            assertThat(pool.getCorePoolSize()).isEqualTo(3);
            assertThat(pool.getMaximumPoolSize()).isEqualTo(3);
            assertThat(pool.getQueue().remainingCapacity()).isEqualTo(50);
        } finally {
            holder.destroy();
        }
    }

    @Test
    void shouldNormalizeNonPositiveSizesInsteadOfFailing() {
        // 0 线程或 0 容量会让 ThreadPoolExecutor 构造抛异常、连带宿主启动失败；归一为 1 更安全
        LogProperties properties = new LogProperties();
        properties.setAsyncPoolSize(0);
        properties.setAsyncQueueCapacity(-1);

        LogExecutorHolder holder = new LogAutoConfiguration().logExecutorHolder(properties);
        try {
            ThreadPoolExecutor pool = (ThreadPoolExecutor) holder.getExecutor();
            assertThat(pool.getCorePoolSize()).isEqualTo(1);
            assertThat(pool.getQueue().remainingCapacity()).isEqualTo(1);
        } finally {
            holder.destroy();
        }
    }

    @Test
    void shouldNotDisplaceBootApplicationTaskExecutor() {
        // 关键回归：log 模块的执行器不能以 Executor 类型出现在容器里，否则 Boot 不再创建
        // applicationTaskExecutor，宿主的 @Async 会失去默认执行器
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).as("log 模块自管执行器应存在").hasBean("logExecutorHolder");
            assertThat(context).as("Boot 的默认执行器不得被顶掉").hasBean("applicationTaskExecutor");
            assertThat(context).as("容器里不应出现额外的 Executor Bean").doesNotHaveBean("logExecutor");
        });
    }

    @Test
    void shouldNotConflictWithHostExecutorServiceBean() {
        // 关键回归：宿主自带 ExecutorService Bean 时，按类型注入会 NoUniqueBeanDefinitionException
        // 直接启动失败；改用持有者类型后不应受影响
        runner.withUserConfiguration(HostExecutorConfiguration.class).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasBean("hostExecutor");
            assertThat(context).hasSingleBean(cn.ypbin.starter.log.event.LogEventListener.class);
            assertThat(context.getBean("logExecutorHolder", LogExecutorHolder.class)).isNotNull();
        });
    }

    @Test
    void shouldNotCreateExecutorWhenAsyncDisabled() {
        runner.withPropertyValues("ypbin.log.async=false").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean("logExecutorHolder");
            // 关闭异步后监听器仍装配，只是退化为同步落库
            assertThat(context).hasSingleBean(cn.ypbin.starter.log.event.LogEventListener.class);
        });
    }

    @Configuration(proxyBeanMethods = false)
    static class HostExecutorConfiguration {

        @Bean(destroyMethod = "shutdown")
        ExecutorService hostExecutor() {
            return java.util.concurrent.Executors.newSingleThreadExecutor();
        }
    }

    /** 供内部类引用，避免测试里出现未使用的告警。 */
    private static void unused(LogRecord record) {
        // no-op
    }
}
