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

import java.util.concurrent.ExecutorService;
import org.springframework.beans.factory.DisposableBean;

/**
 * 操作日志执行器持有者。
 *
 * <p><strong>为什么用持有者而不是直接注册 {@link ExecutorService} Bean</strong>：Spring Boot 的
 * {@code TaskExecutionAutoConfiguration} 用 {@code @ConditionalOnMissingBean(Executor.class)} 决定
 * 是否创建 {@code applicationTaskExecutor}。{@code ExecutorService} 本身就是一个 {@link java.util.concurrent.Executor}，
 * 直接注册会让 Boot 认为「宿主已提供执行器」而<strong>不再创建 {@code applicationTaskExecutor}</strong>
 * ——宿主的 {@code @Async} 与按类型注入 {@code TaskExecutor} 的代码会因此拿不到默认执行器，
 * 这是一个只引 log 模块就会发生的全局副作用。</p>
 *
 * <p>持有者刻意<strong>不实现</strong> {@code Executor}/{@code TaskExecutor} 任何接口，容器里因此没有
 * 额外的执行器 Bean；同时它承担生命周期（{@link #destroy()} 关闭线程池），避免线程泄漏。
 * 宿主想替换执行器时，提供同名的 {@code logExecutorHolder} Bean 即可覆盖。</p>
 *
 * @author wenbin
 * @since 2026-12-11
 */
public class LogExecutorHolder implements DisposableBean {

    private final ExecutorService executor;

    /**
     * 以指定执行器构造。
     *
     * @param executor 日志持久化执行器
     */
    public LogExecutorHolder(ExecutorService executor) {
        this.executor = executor;
    }

    /**
     * 取底层执行器。
     *
     * @return 日志持久化执行器
     */
    public ExecutorService getExecutor() {
        return executor;
    }

    @Override
    public void destroy() {
        executor.shutdown();
    }
}
