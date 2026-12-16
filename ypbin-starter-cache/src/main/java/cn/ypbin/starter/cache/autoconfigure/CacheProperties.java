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

    public Duration getLoadWaitTimeout() {
        return loadWaitTimeout;
    }

    public void setLoadWaitTimeout(Duration loadWaitTimeout) {
        this.loadWaitTimeout = loadWaitTimeout;
    }
}
