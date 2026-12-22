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
package cn.ypbin.starter.cache.redis;

import cn.ypbin.starter.cache.core.CacheService;
import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

/**
 * 基于 {@link RedisTemplate} 的缓存实现。
 *
 * <p>{@link #getOrLoad} 内置防击穿（回源加分布式短锁单飞）、防穿透（空值哨兵短时缓存）、
 * 防雪崩（TTL 随机扰动）三重保护。</p>
 *
 * @author wenbin
 * @since 2026-07-30
 */
public class RedisCacheService implements CacheService {

    private static final Logger log = LoggerFactory.getLogger(RedisCacheService.class);

    /** 空值哨兵：数据源确无数据时缓存此标记，防穿透 */
    private static final String NULL_SENTINEL = "__YPBIN_NULL__";

    /**
     * 空值哨兵的最长存活时间：调用方未指定更短 ttl 时使用，远短于正常 TTL，避免长期缓存脏空值。
     *
     * <p>实际写入时长取它与调用方 ttl 的较小值，见 {@link #nullSentinelTtl(Duration)}。</p>
     */
    private static final Duration NULL_TTL = Duration.ofSeconds(60);

    /** 回源锁时长：足够一次回源即可 */
    private static final Duration LOAD_LOCK_TTL = Duration.ofSeconds(10);

    /** 未抢到回源锁时的轮询间隔 */
    private static final long RETRY_INTERVAL_MILLIS = 50L;

    /** 未配置时的回源等待上限（见 {@code CacheProperties#loadWaitTimeout}） */
    public static final Duration DEFAULT_LOAD_WAIT_TIMEOUT = Duration.ofSeconds(5);

    private static final DefaultRedisScript<Long> COMPARE_AND_DELETE_SCRIPT = new DefaultRedisScript<>(
        "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end",
        Long.class);

    private final RedisTemplate<String, Object> redisTemplate;

    /** 回源等待上限：没抢到回源锁的请求等待先到者回填的最长时间 */
    private final Duration loadWaitTimeout;

    /** 等待超时告警的最小间隔（持续慢回源时不刷屏） */
    private static final long WAIT_TIMEOUT_WARN_INTERVAL_NANOS = Duration.ofSeconds(60).toNanos();

    private final AtomicLong lastWaitTimeoutWarnNanos = new AtomicLong();

    public RedisCacheService(RedisTemplate<String, Object> redisTemplate) {
        this(redisTemplate, DEFAULT_LOAD_WAIT_TIMEOUT);
    }

    /**
     * 以指定回源等待上限构造。
     *
     * @param redisTemplate   Redis 模板
     * @param loadWaitTimeout 未抢到回源锁时的最长等待时间；为 {@code null} 或非正时回退到
     *                        {@link #DEFAULT_LOAD_WAIT_TIMEOUT}
     */
    public RedisCacheService(RedisTemplate<String, Object> redisTemplate, @Nullable Duration loadWaitTimeout) {
        this.redisTemplate = redisTemplate;
        this.loadWaitTimeout = loadWaitTimeout == null || loadWaitTimeout.isZero() || loadWaitTimeout.isNegative()
            ? DEFAULT_LOAD_WAIT_TIMEOUT
            : loadWaitTimeout;
    }

    @Override
    public void set(String key, Object value) {
        redisTemplate.opsForValue().set(key, value);
    }

    @Override
    public void set(String key, Object value, Duration timeout) {
        redisTemplate.opsForValue().set(key, value, timeout);
    }

    @Override
    public boolean setIfAbsent(String key, Object value, Duration timeout) {
        return Boolean.TRUE.equals(redisTemplate.opsForValue().setIfAbsent(key, value, timeout));
    }

    @Override
    @SuppressWarnings("unchecked")
    public <T> @Nullable T get(String key, Class<T> type) {
        Object value = redisTemplate.opsForValue().get(key);
        if (value == null) {
            return null;
        }
        // 防穿透哨兵必须与 getOrLoad 的语义一致地翻译成 null：否则调用方会拿到字符串
        // "__YPBIN_NULL__" 并在自己的强转处抛 ClassCastException（exists() 早已按同一口径处理）。
        return NULL_SENTINEL.equals(value) ? null : (T) value;
    }

    @Override
    public boolean delete(String key) {
        return Boolean.TRUE.equals(redisTemplate.delete(key));
    }

    @Override
    public boolean compareAndDelete(String key, Object expected) {
        Long result = redisTemplate.execute(COMPARE_AND_DELETE_SCRIPT, List.of(key), expected);
        return result != null && result > 0;
    }

    @Override
    public long delete(Collection<String> keys) {
        Long count = redisTemplate.delete(keys);
        return count == null ? 0L : count;
    }

    @Override
    public boolean exists(String key) {
        // 单次 get：原实现 hasKey + get 两次 RTT 间键可能过期，导致 get 为 null 而返回 true 的错误结果
        Object value = redisTemplate.opsForValue().get(key);
        // 防穿透哨兵不算"存在有效业务数据"，与 get 返回 null 的语义保持一致
        return value != null && !NULL_SENTINEL.equals(value);
    }

    @Override
    public boolean expire(String key, Duration timeout) {
        return Boolean.TRUE.equals(redisTemplate.expire(key, timeout));
    }

    @Override
    public long increment(String key, long delta) {
        Long value = redisTemplate.opsForValue().increment(key, delta);
        return value == null ? 0L : value;
    }

    @Override
    @SuppressWarnings("unchecked")
    public <T> @Nullable T getOrLoad(String key, Class<T> type, Supplier<T> loader, Duration ttl) {
        // 1. 先读缓存：命中空值哨兵直接返回 null（防穿透），命中真实值直接返回
        Object cached = redisTemplate.opsForValue().get(key);
        if (cached != null) {
            return NULL_SENTINEL.equals(cached) ? null : (T) cached;
        }

        // 2. 未命中：抢回源锁，只让一个线程/节点回源（防击穿）
        String lockKey = key + ":ypbin:load-lock";
        String owner = UUID.randomUUID().toString();
        if (tryLoadLock(lockKey, owner)) {
            try {
                // double-check：抢到锁后再读一次，可能已被先到者回填
                Object again = redisTemplate.opsForValue().get(key);
                if (again != null) {
                    return NULL_SENTINEL.equals(again) ? null : (T) again;
                }
                T loaded = loader.get();
                if (loaded == null) {
                    // 防穿透：数据源无数据，缓存空值哨兵短时
                    redisTemplate.opsForValue().set(key, NULL_SENTINEL, nullSentinelTtl(ttl));
                } else {
                    // 防雪崩：TTL 叠加随机扰动（ttl 为 null 表示永久缓存，靠主动失效清理，不过期）
                    if (ttl == null) {
                        redisTemplate.opsForValue().set(key, loaded);
                    } else {
                        redisTemplate.opsForValue().set(key, loaded, jitter(ttl));
                    }
                }
                return loaded;
            } finally {
                releaseLoadLock(lockKey, owner);
            }
        }

        // 3. 没抢到锁：短暂等待先到者回填，超时后兜底直接回源（不缓存，避免等待放大）
        return waitForOtherOrLoad(key, type, loader);
    }

    private boolean tryLoadLock(String lockKey, String owner) {
        return Boolean.TRUE.equals(redisTemplate.opsForValue().setIfAbsent(lockKey, owner, LOAD_LOCK_TTL));
    }

    private void releaseLoadLock(String lockKey, String owner) {
        compareAndDelete(lockKey, owner);
    }

    @SuppressWarnings("unchecked")
    @Nullable
    private <T> T waitForOtherOrLoad(String key, Class<T> type, Supplier<T> loader) {
        long deadline = System.nanoTime() + loadWaitTimeout.toNanos();
        while (System.nanoTime() < deadline) {
            try {
                Thread.sleep(RETRY_INTERVAL_MILLIS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
            Object v = redisTemplate.opsForValue().get(key);
            if (v != null) {
                return NULL_SENTINEL.equals(v) ? null : (T) v;
            }
        }
        // 等待超时：兜底直接回源（不回填，防止把等待压力再转成写压力）。
        // 记 warn 而不是 debug：走到这里说明先到者的回源耗时超过了等待上限，防击穿已退化为并发回源，
        // 是需要被发现并调大 ypbin.cache.load-wait-timeout 的信号。
        warnWaitTimeoutThrottled(key);
        return loader.get();
    }

    /**
     * 空值哨兵的存活时间：取调用方 ttl 与 {@link #NULL_TTL} 的较小值。
     *
     * <p>固定 60 秒会让短 ttl 的键在首次查询为空后，接下来 60 秒都读不到新写入的数据
     * （{@code get} / {@code getOrLoad} / {@code exists} 都会命中哨兵）——例如「创建后立即可读」
     * 的资源、1~5 秒的防抖窗口。调用方给了更短的 ttl 就按更短的来，未给（永久缓存）时仍用
     * 60 秒上限防穿透。</p>
     *
     * @param ttl 调用方指定的缓存时长，可为 {@code null}（永久缓存）
     * @return 哨兵实际存活时长
     */
    private static Duration nullSentinelTtl(@Nullable Duration ttl) {
        // 非正时长不具「短 ttl」语义：0 若原样写进 Redis 表示永不过期，会让空值哨兵永久挡住新数据
        // （修复前固定 60 秒不会有这个问题）；负数不是合法 TTL。两者都归一到默认上限。
        return ttl != null && !ttl.isZero() && !ttl.isNegative() && ttl.compareTo(NULL_TTL) < 0
            ? ttl
            : NULL_TTL;
    }

    /**
     * 记录等待超时告警，同一实例最多每 60 秒一条，其余降为 debug。
     *
     * <p>持续慢回源时每个等待请求都会走到这里，不限流会把日志刷满、反而淹没真正的故障信号；
     * 但也不能只记 debug——它是「防御已降级」的唯一提示。</p>
     *
     * @param key 缓存键
     */
    private void warnWaitTimeoutThrottled(String key) {
        long now = System.nanoTime();
        long last = lastWaitTimeoutWarnNanos.get();
        if (now - last >= WAIT_TIMEOUT_WARN_INTERVAL_NANOS && lastWaitTimeoutWarnNanos.compareAndSet(last, now)) {
            log.warn("[ypbin-starter] 等待回源锁超时（{}），兜底直接加载，防击穿降级为并发回源：key={}。"
                + "持续出现请调大 ypbin.cache.load-wait-timeout。", loadWaitTimeout, key);
            return;
        }
        log.debug("[ypbin-starter] 等待回源锁超时（{}），兜底直接加载：key={}", loadWaitTimeout, key);

    }

    private Duration jitter(Duration ttl) {
        long base = ttl.toMillis();
        if (base <= 0) {
            return ttl;
        }
        // 叠加 0~10% 随机扰动
        long extra = ThreadLocalRandom.current().nextLong(base / 10 + 1);
        return Duration.ofMillis(base + extra);
    }
}
