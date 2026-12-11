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
package cn.ypbin.starter.log.event;

import cn.ypbin.starter.log.dao.LogDao;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;

/**
 * 操作日志事件监听器。
 *
 * <p>消费 {@link LogEvent} 并交由 {@link LogDao} 持久化。持久化默认提交到 log 模块自管的
 * 有界执行器（由 {@code logExecutorHolder} 持有），不占用业务请求线程，即使持久化耗时或抛错也不影响
 * 主干业务。</p>
 *
 * <p><strong>为什么不用 {@code @Async}</strong>：{@code @Async} 只有在宿主开启
 * {@code @EnableAsync} 时才生效，而 log 模块自己不提供该开关——只引 log 模块的宿主会静默变成
 * 「在请求线程里同步落库」，日志落库耗时直接计入接口响应时间。改为显式提交到本模块的执行器后，
 * 异步语义不再取决于宿主的其它配置；宿主可用 {@code ypbin.log.async=false} 显式改回同步。</p>
 *
 * @author wenbin
 * @since 2026-07-30
 */
public class LogEventListener {

    private static final Logger log = LoggerFactory.getLogger(LogEventListener.class);

    private final LogDao logDao;

    /** 异步执行器；为 {@code null} 时同步落库（{@code ypbin.log.async=false} 或宿主未提供执行器） */
    private final @Nullable Executor executor;

    /**
     * 以同步方式持久化（供 {@code ypbin.log.async=false} 使用）。
     *
     * @param logDao 日志持久化入口
     */
    public LogEventListener(LogDao logDao) {
        this(logDao, null);
    }

    /**
     * 以指定执行器异步持久化。
     *
     * @param logDao   日志持久化入口
     * @param executor 异步执行器；为 {@code null} 时退化为同步
     */
    public LogEventListener(LogDao logDao, @Nullable Executor executor) {
        this.logDao = logDao;
        this.executor = executor;
    }

    /**
     * 消费操作日志事件：有执行器则异步提交，否则在当前线程持久化。
     *
     * @param event 操作日志事件
     */
    @EventListener
    public void onLogEvent(LogEvent event) {
        if (executor == null) {
            persist(event);
            return;
        }
        try {
            executor.execute(() -> persist(event));
        } catch (RejectedExecutionException e) {
            // 执行器已关闭（应用停机中）：退化为同步落库，宁可慢一会也不丢这条审计记录
            log.warn("[ypbin-starter] 操作日志执行器已关闭，退化为同步落库: logDao={}, reason={}",
                logDao.getClass().getName(), e.getMessage(), e);
            persist(event);
        }
    }

    private void persist(LogEvent event) {
        try {
            logDao.add(event.getLogRecord());
        } catch (Exception e) {
            // 必须带完整堆栈：落库失败是"操作日志查库为空"的直接原因，只打 message 无法定位是哪个实现、哪条 SQL。
            log.warn("[ypbin-starter] 操作日志未落库：持久化失败，该条日志丢失（不影响业务请求）: logDao={}, reason={}",
                logDao.getClass().getName(), e.getMessage(), e);
        }
    }
}
