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
package cn.ypbin.starter.job.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/**
 * 任务执行期间的锁续期（issue #203）。
 *
 * <p>锁键带「计划触发时刻」时间片，因此不同时间片天然互斥；真实窗口是<strong>同一时间片内执行时间
 * 超过锁 TTL</strong>——此时锁在存储中过期，另一节点可抢到同一 key 造成双执行。本用例锁定续期行为。</p>
 *
 * @author wenbin
 * @since 2026-12-11
 */
class JobLockRenewalTest {

    private static final CronService CRON_SERVICE = new SpringCronService();

    private ThreadPoolTaskScheduler scheduler;

    @BeforeEach
    void setUp() {
        scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(2);
        scheduler.initialize();
    }

    @AfterEach
    void tearDown() {
        scheduler.shutdown();
    }

    @Test
    @DisplayName("支持续期时：执行期间周期性续期，任务结束后停止")
    void shouldRenewWhileTaskRuns() {
        AtomicInteger renews = new AtomicInteger();
        JobManager manager = manager(new RecordingLock(true, () -> {
            renews.incrementAndGet();
            return true;
        }), handlerSleeping(3000L));

        manager.triggerNow(slowJob(1L, 1));
        await().atMost(Duration.ofSeconds(3)).until(() -> renews.get() >= 1);
        manager.unregister(1L);

        assertThat(renews.get()).as("执行时间超过续期间隔，必须至少续期一次").isGreaterThanOrEqualTo(1);
    }

    @Test
    @DisplayName("续期失败：立即停止续期（不重复刷告警）")
    void shouldStopRenewalWhenLockLost() {
        AtomicInteger renews = new AtomicInteger();
        JobManager manager = manager(new RecordingLock(true, () -> {
            renews.incrementAndGet();
            return false;
        }), handlerSleeping(4000L));

        manager.triggerNow(slowJob(2L, 1));
        await().atMost(Duration.ofSeconds(3)).until(() -> renews.get() >= 1);
        // 失败后置位停止信号，后续周期不再续期
        await().during(Duration.ofMillis(2200)).atMost(Duration.ofSeconds(4)).until(() -> renews.get() == 1);
        manager.unregister(2L);
    }

    @Test
    @DisplayName("不支持续期的锁（如单机无锁）：完全不调度续期")
    void shouldNotRenewWhenLockDoesNotSupportIt() {
        AtomicInteger renews = new AtomicInteger();
        JobManager manager = manager(new RecordingLock(false, () -> {
            renews.incrementAndGet();
            return true;
        }), handlerSleeping(2500L));

        manager.triggerNow(slowJob(3L, 1));
        await().during(Duration.ofMillis(2500)).atMost(Duration.ofSeconds(4)).until(() -> renews.get() == 0);
        manager.unregister(3L);
    }

    private JobManager manager(JobManager.JobLock lock, JobHandler handler) {
        return new JobManager("node-1", scheduler, Executors.newVirtualThreadPerTaskExecutor(),
            Map.of("slow", handler), new JobExecutionListener() {
            }, lock, CRON_SERVICE);
    }

    private static JobHandler handlerSleeping(long millis) {
        return context -> {
            try {
                Thread.sleep(millis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        };
    }

    private static JobDefinition slowJob(long id, long timeoutSeconds) {
        JobDefinition def = new JobDefinition();
        def.setId(id);
        def.setName("slow-" + id);
        def.setExecutor("slow");
        def.setFixedRateSeconds(3600L);
        // TTL = timeoutSeconds + 5 ⇒ interval = TTL/3；timeout=1 时 TTL=6s、间隔 2s
        def.setTimeoutSeconds(timeoutSeconds);
        return def;
    }

    private record RecordingLock(boolean supportsRenewal, RenewAction renewAction) implements JobManager.JobLock {

        @Override
        public boolean tryLock(String key, String owner, Duration ttl) {
            return true;
        }

        @Override
        public boolean unlock(String key, String owner) {
            return true;
        }

        @Override
        public boolean supportsRenewal() {
            return supportsRenewal;
        }

        @Override
        public boolean renew(String key, String owner, Duration ttl) {
            return renewAction.renew();
        }
    }

    @FunctionalInterface
    private interface RenewAction {

        boolean renew();
    }
}
