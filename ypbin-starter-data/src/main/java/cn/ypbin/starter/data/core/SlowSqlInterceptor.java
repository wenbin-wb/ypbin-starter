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
package cn.ypbin.starter.data.core;

import cn.ypbin.starter.core.util.LogSanitizer;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Properties;
import org.apache.ibatis.cache.CacheKey;
import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.mapping.BoundSql;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Signature;
import org.apache.ibatis.session.ResultHandler;
import org.apache.ibatis.session.RowBounds;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 慢 SQL 审计拦截器：记录执行时间超过阈值的 SQL。
 *
 * <p>通过 MyBatis {@link Interceptor} 插件机制包裹 {@code Executor#query} 与 {@code Executor#update}，
 * 测量执行耗时。超阈值时通过 {@link LogSanitizer} 清洗 SQL ID 后记录 WARN 日志。</p>
 *
 * <p>若 classpath 上有 {@code MeterRegistry}，可选上报 {@code ypbin.data.sql.slow} 指标——
 * 由 {@code DataAutoConfiguration.SlowSqlMicrometerConfiguration} 注入，
 * 通过 {@code @ConditionalOnClass} 在装配层隔离。</p>
 *
 * <p><b>只记录 SQL ID 与耗时，不记录 SQL 内容</b>：SQL 文本可能含字段值，直接落日志有泄露风险。</p>
 *
 * @author wenbin
 * @since 2026-12-22
 */
@NullMarked
@Intercepts({
    @Signature(type = Executor.class, method = "query",
        args = {MappedStatement.class, Object.class, RowBounds.class, ResultHandler.class}),
    @Signature(type = Executor.class, method = "query",
        args = {MappedStatement.class, Object.class, RowBounds.class, ResultHandler.class,
            CacheKey.class, BoundSql.class}),
    @Signature(type = Executor.class, method = "update",
        args = {MappedStatement.class, Object.class})
})
public class SlowSqlInterceptor implements Interceptor {

    private static final Logger log = LoggerFactory.getLogger(SlowSqlInterceptor.class);

    /** 慢 SQL 计数器指标名 */
    static final String METRIC_NAME = "ypbin.data.sql.slow";

    /** 阈值（毫秒）*/
    private final long thresholdMs;

    /**
     * 可选的 MeterRegistry（micrometer-core 为 optional 依赖，classpath 上不存在时此字段为 null）。
     * 由 {@code DataAutoConfiguration.SlowSqlMicrometerConfiguration} 通过 setter 注入。
     */
    @Nullable
    private MeterRegistry meterRegistry;

    public SlowSqlInterceptor(long thresholdMs) {
        this.thresholdMs = thresholdMs;
    }

    /**
     * 获取慢 SQL 阈值（毫秒）。
     *
     * @return 阈值（毫秒）
     */
    public long getThresholdMs() {
        return thresholdMs;
    }

    /**
     * 注入可选的 {@code MeterRegistry}。
     *
     * <p>在 {@code DataAutoConfiguration} 中，当 {@code MeterRegistry} 在 classpath 上时，
     * 通过 {@code @ConditionalOnClass(MeterRegistry.class)} 守卫的内部 {@code @Configuration}
     * 注入，以避免 micrometer 对使用方成为强制依赖。</p>
     *
     * @param meterRegistry {@code MeterRegistry} 实例
     */
    public void setMeterRegistry(@Nullable MeterRegistry meterRegistry) {
        this.meterRegistry = meterRegistry;
    }

    @Override
    public Object intercept(Invocation invocation) throws Throwable {
        long startMs = System.currentTimeMillis();
        try {
            return invocation.proceed();
        } finally {
            long elapsedMs = System.currentTimeMillis() - startMs;
            if (elapsedMs >= thresholdMs) {
                MappedStatement ms = (MappedStatement) invocation.getArgs()[0];
                String sqlId = ms.getId();
                log.warn("[ypbin-starter] 慢 SQL：sqlId={}, 耗时={}ms, 阈值={}ms",
                    LogSanitizer.sanitize(sqlId), elapsedMs, thresholdMs);
                reportMetric(sqlId, elapsedMs);
            }
        }
    }

    /**
     * 上报慢 SQL 计数器指标（仅在 MeterRegistry 已注入时生效）。
     *
     * @param sqlId     SQL Mapper 方法 ID
     * @param elapsedMs 实际执行耗时（毫秒）
     */
    private void reportMetric(String sqlId, long elapsedMs) {
        if (meterRegistry == null) {
            return;
        }
        meterRegistry.counter(METRIC_NAME,
            "sql_id", LogSanitizer.sanitize(sqlId)).increment();
    }

    @Override
    public void setProperties(Properties properties) {
        // 通过构造器传参，不需要 MyBatis Properties 机制
    }
}
