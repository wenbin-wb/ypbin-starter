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
package cn.ypbin.starter.cache.autoconfigure;

import cn.ypbin.starter.cache.util.RedisUtils;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 缓存模块通用配置项（与多级缓存的 {@code ypbin.cache.multi-level} 并列，互不影响）。
 *
 * @author wenbin
 * @since 2026-12-11
 */
@ConfigurationProperties(prefix = CacheProperties.PREFIX)
public class CacheProperties {

    public static final String PREFIX = "ypbin.cache";

    /**
     * 未抢到回源锁时的最长等待时间，默认 5 秒。
     *
     * <p>{@code getOrLoad} 的防击穿靠「分布式短锁 + 等待先到者回填」：没抢到锁的请求轮询缓存，
     * 等到先到者回填就返回。等待时长若明显短于一次真实回源耗时（慢 SQL、远程调用），等待方会在
     * 先到者回填之前集体超时并各自回源——防击穿退化成「并发回源」，而这恰恰是最需要它的场景。</p>
     *
     * <p>默认值取 5 秒（回源锁 TTL 是 10 秒的一半）：覆盖绝大多数慢查询，同时给等待方一个上限，
     * 避免请求线程被长期占用。回源普遍更慢的宿主可以调大，但不要超过回源锁 TTL，否则会等到锁过期
     * 仍拿不到结果。</p>
     */
    private Duration loadWaitTimeout = Duration.ofSeconds(5);

    /**
     * 按前缀清理缓存的调优项（{@code ypbin.cache.batch-delete.*}）。
     *
     * @since 2026-12-22
     */
    private final BatchDelete batchDelete = new BatchDelete();

    public Duration getLoadWaitTimeout() {
        return loadWaitTimeout;
    }

    public void setLoadWaitTimeout(Duration loadWaitTimeout) {
        this.loadWaitTimeout = loadWaitTimeout;
    }

    public BatchDelete getBatchDelete() {
        return batchDelete;
    }

    /**
     * 前缀批量删除配置。
     *
     * <p>只承载扫描步长这一项运行时调优值；真正的删除逻辑在
     * {@link RedisUtils#deleteBatchByPrefix(String, int)}（{@code RedisCacheService} 与静态门面共用同一实现）。</p>
     *
     * <p>步长的上下限与默认值不在本类重复定义，直接引用 {@link RedisUtils} 的同名常量：两处各写一份
     * 常数会在后续调参时悄悄分叉，而这类分叉不会编译失败、只会表现为「配置改了没效果」。</p>
     *
     * @since 2026-12-22
     */
    public static class BatchDelete {

        /**
         * 本组配置的完整前缀。
         *
         * @since 2026-12-22
         */
        public static final String PREFIX = CacheProperties.PREFIX + ".batch-delete";

        /**
         * 传递给 Redis {@code SCAN} 命令 {@code COUNT} 选项的步长，默认
         * {@value RedisUtils#DEFAULT_SCAN_COUNT}。
         *
         * <p>该值是<strong>提示</strong>而非硬上限：Redis 允许单次返回多于或少于 COUNT 的键。
         * 取值越大，单次 SCAN 耗时越长但总迭代次数越少；取值越小，单次 SCAN 更快但总迭代次数增多。
         * 越界值由 {@link #normalizedScanCount()} 夹取到
         * [{@value RedisUtils#MIN_SCAN_COUNT}, {@value RedisUtils#MAX_SCAN_COUNT}]，
         * 防止极端配置把 Redis 拖入长阻塞（过大）或把迭代次数放大到不可接受（过小）。</p>
         *
         * @since 2026-12-22
         */
        private int scanCount = RedisUtils.DEFAULT_SCAN_COUNT;

        public int getScanCount() {
            return scanCount;
        }

        public void setScanCount(int scanCount) {
            this.scanCount = scanCount;
        }

        /**
         * 将配置值夹取到合法区间后的扫描步长。
         *
         * @return 可直接传给 SCAN 的 COUNT 值
         * @since 2026-12-22
         */
        public int normalizedScanCount() {
            return RedisUtils.normalizeScanCount(scanCount);
        }
    }
}
