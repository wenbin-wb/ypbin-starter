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
package cn.ypbin.starter.cache.util;

import cn.ypbin.starter.core.util.SpringUtils;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ScanOptions;

/**
 * Redis 全能力静态工具。
 *
 * <p>{@link CacheUtils} 面向「与实现无关」的通用缓存契约；本类则直接封装 {@link RedisTemplate} 的
 * Redis 专属数据结构操作——key 通用、string、hash、list、set、zset，覆盖业务高频场景，
 * 免去自行操作 {@code opsForXxx} 的样板代码。</p>
 *
 * <p>内部经 {@link SpringUtils} 懒获取容器中名为 {@code redisTemplate} 的
 * {@code RedisTemplate<String, Object>}（由 cache 模块默认装配）。非 Spring 托管场景可用；
 * Spring 组件仍建议直接注入 RedisTemplate。</p>
 *
 * @author wenbin
 * @since 2026-07-31
 */
public final class RedisUtils {

    private static final Logger log = LoggerFactory.getLogger(RedisUtils.class);

    /**
     * 按前缀删除时 SCAN 步长的默认值。
     *
     * <p>也是 {@code ypbin.cache.batch-delete.scan-count} 的默认值（配置类直接引用本常量，
     * 避免两处各写一份而悄悄分叉）。</p>
     *
     * @since 2026-12-22
     */
    public static final int DEFAULT_SCAN_COUNT = 200;

    /**
     * SCAN 步长下限：更小的值会让扫描迭代次数急剧膨胀。
     *
     * @since 2026-12-22
     */
    public static final int MIN_SCAN_COUNT = 100;

    /**
     * SCAN 步长上限：更大的值会让单次 SCAN 阻塞时间变长。
     *
     * @since 2026-12-22
     */
    public static final int MAX_SCAN_COUNT = 500;

    @Nullable
    @SuppressWarnings("unchecked")
    private static volatile RedisTemplate<String, Object> template;

    private RedisUtils() {
    }

    /**
     * 懒获取 {@code RedisTemplate<String, Object>}（双重检查，线程安全）。
     *
     * @return Redis 模板
     */
    @SuppressWarnings("unchecked")
    private static RedisTemplate<String, Object> redis() {
        RedisTemplate<String, Object> current = template;
        if (current == null) {
            synchronized (RedisUtils.class) {
                current = template;
                if (current == null) {
                    // SpringUtils.getBean 在容器未就绪时抛错，故此处拿到的必然非空
                    current = SpringUtils.getBean("redisTemplate", RedisTemplate.class);
                    template = current;
                }
            }
        }
        return current;
    }

    // ------------------------------------------------------------------ key 通用

    /**
     * 判断 key 是否存在。
     *
     * @param key 键
     * @return 是否存在
     */
    public static boolean hasKey(String key) {
        return Boolean.TRUE.equals(redis().hasKey(key));
    }

    /**
     * 删除单个 key。
     *
     * @param key 键
     * @return 是否删除成功
     */
    public static boolean delete(String key) {
        return Boolean.TRUE.equals(redis().delete(key));
    }

    /**
     * 批量删除 key。
     *
     * @param keys 键集合
     * @return 删除数量
     */
    public static long delete(Collection<String> keys) {
        Long n = redis().delete(keys);
        return n == null ? 0L : n;
    }

    /**
     * 设置过期时间。
     *
     * @param key     键
     * @param timeout 过期时长
     * @return 是否成功
     */
    public static boolean expire(String key, Duration timeout) {
        return Boolean.TRUE.equals(redis().expire(key, timeout));
    }

    /**
     * 获取剩余过期时间（秒）；-1 永不过期，-2 不存在。
     *
     * @param key 键
     * @return 剩余秒数
     */
    public static long getExpire(String key) {
        Long t = redis().getExpire(key, TimeUnit.SECONDS);
        return t == null ? -2L : t;
    }

    /**
     * 移除 key 的过期时间（转为持久）。
     *
     * @param key 键
     * @return 是否成功
     */
    public static boolean persist(String key) {
        return Boolean.TRUE.equals(redis().persist(key));
    }

    /**
     * 按模式匹配 key（生产环境大数据量慎用，建议用 scan 替代）。
     *
     * @param pattern 匹配模式，如 {@code user:*}
     * @return 匹配的 key 集合
     */
    public static Set<String> keys(String pattern) {
        return redis().keys(pattern);
    }

    /**
     * 按前缀批量删除 key（{@code SCAN} 游标迭代 + 分批 {@code DEL}）。
     *
     * <p>使用默认扫描步长 {@value #DEFAULT_SCAN_COUNT}；需要按配置调整请用
     * {@link #deleteBatchByPrefix(String, int)}。</p>
     *
     * @param prefix 键前缀（非空，按字面匹配）
     * @return 实际删除的键数量
     * @since 2026-12-22
     */
    public static long deleteBatchByPrefix(String prefix) {
        return deleteBatchByPrefix(prefix, DEFAULT_SCAN_COUNT);
    }

    /**
     * 按前缀批量删除 key（{@code SCAN} 游标迭代 + 分批 {@code DEL}），可指定扫描步长。
     *
     * <p>Redis 模板取容器中的 {@code redisTemplate}；完整语义（字面匹配、日志口径、弱一致性）
     * 见 {@link #deleteByPrefix(RedisTemplate, String, int)}。已有模板实例时应直接调该重载。</p>
     *
     * @param prefix    键前缀（非空，按字面匹配）
     * @param scanCount SCAN 的 {@code COUNT} 参数（越界值会夹取到
     *                  [{@value #MIN_SCAN_COUNT}, {@value #MAX_SCAN_COUNT}]）
     * @return 实际删除的键数量
     * @since 2026-12-22
     */
    public static long deleteBatchByPrefix(String prefix, int scanCount) {
        return deleteByPrefix(redis(), prefix, scanCount);
    }

    /**
     * 按前缀批量删除 key（{@code SCAN} 游标迭代 + 分批 {@code DEL}）的<strong>模板显式版</strong>。
     *
     * <p>与 {@link #deleteBatchByPrefix(String, int)} 同一实现，区别只在 Redis 模板由调用方给出：
     * 静态门面版依赖 {@link SpringUtils} 取容器中的 {@code redisTemplate}，而 Spring 组件（如
     * {@code RedisCacheService}）手里已有注入的模板实例，走本重载可避免「在有容器依赖的静态查找里
     * 绕一圈」——既省一次查表，也让单元测试可以直接传 mock。</p>
     *
     * <p><strong>为什么不用 {@code KEYS}</strong>：{@code KEYS} 是 O(N) 且全程阻塞 Redis 单线程，
     * 千万级 key 的库上直接把线上请求拖到超时；{@code SCAN} 每轮只处理一个步长的键并把执行权交回
     * 事件循环，对线上流量友好。</p>
     *
     * <p><strong>前缀按字面匹配</strong>：{@code * ? [ ] \} 是 {@code SCAN MATCH} 的通配元字符，
     * 调用方传的 {@code a*b} 若不做转义会意外命中 {@code axxb}——越界删除的代价远大于少删，故本方法
     * 一律转义后再拼 {@code *}。</p>
     *
     * <p><strong>日志口径</strong>：删除总数超出单批阈值时记一条 DEBUG 汇总（批次数与数量），
     * <strong>从不记录 key 名本身</strong>——缓存键常含用户 ID、手机号等标识，写进日志即等于
     * 把敏感信息落盘。前缀属于调用方显式传入的参数，保留在日志里便于定位是哪一路清理在跑。</p>
     *
     * <p>扫描期间新写入的同前缀 key 不保证被删除（{@code SCAN} 的弱一致性语义）；重复或已过期的
     * key 不计入返回值。</p>
     *
     * @param redisTemplate Redis 模板（非空）
     * @param prefix        键前缀（非空，按字面匹配）
     * @param scanCount     SCAN 的 {@code COUNT} 参数（越界值会夹取到
     *                      [{@value #MIN_SCAN_COUNT}, {@value #MAX_SCAN_COUNT}]）
     * @return 实际删除的键数量
     * @throws NullPointerException     {@code redisTemplate} 或 {@code prefix} 为 {@code null}
     * @throws IllegalArgumentException {@code prefix} 为空串（空前缀会扫描全库，属误用）
     * @since 2026-12-22
     */
    public static long deleteByPrefix(RedisTemplate<String, Object> redisTemplate, String prefix, int scanCount) {
        Objects.requireNonNull(redisTemplate, "redisTemplate 不能为空");
        Objects.requireNonNull(prefix, "prefix 不能为空");
        if (prefix.isEmpty()) {
            throw new IllegalArgumentException("prefix 不能为空串：空前缀的匹配模式等价于扫描整个库");
        }
        int count = normalizeScanCount(scanCount);
        ScanOptions options = ScanOptions.scanOptions().match(toGlobPattern(prefix)).count(count).build();

        long deleted = 0L;
        int batches = 0;
        List<String> batch = new ArrayList<>(count);
        try (Cursor<String> cursor = redisTemplate.scan(options)) {
            while (cursor.hasNext()) {
                batch.add(cursor.next());
                if (batch.size() >= count) {
                    deleted += deleteCollected(redisTemplate, batch);
                    batches++;
                }
            }
        }
        if (!batch.isEmpty()) {
            deleted += deleteCollected(redisTemplate, batch);
            batches++;
        }
        if (deleted > count) {
            // 删除量超出单批阈值（即真的发生了分批）时才记：单批内完成是常态，逐批刷日志会淹掉有用信息。
            // 只记数量与批次数，绝不记 key 名——缓存键常含用户 ID/手机号，落日志等于敏感信息泄漏。
            log.debug("[ypbin-starter] 按前缀删除缓存超出单批阈值，已分批完成：prefix={}，共 {} 批，删除 {} 个 key（阈值 {}）",
                prefix, batches, deleted, count);
        }
        return deleted;
    }

    /**
     * 删除已收集的一批 key 并清空入参容器。
     *
     * @param redisTemplate Redis 模板
     * @param batch         待删除的键集合（调用后会被清空以复用容器）
     * @return 本批实际删除数量
     */
    private static long deleteCollected(RedisTemplate<String, Object> redisTemplate, List<String> batch) {
        // 传 List.copyOf 副本：batch 随后被 clear 复用，若传原引用，调用方（如 ArgumentCaptor）
        // 在引用上看到的是已清空的集合；不可变副本防止这类"共享引用后改"的隐患。
        Long removed = redisTemplate.delete(List.copyOf(batch));
        batch.clear();
        return removed == null ? 0L : removed;
    }

    /**
     * 把 SCAN 步长夹取到 [{@value #MIN_SCAN_COUNT}, {@value #MAX_SCAN_COUNT}]。
     *
     * @param scanCount 原始配置值
     * @return 夹取后的值
     * @since 2026-12-22
     */
    public static int normalizeScanCount(int scanCount) {
        return Math.min(MAX_SCAN_COUNT, Math.max(MIN_SCAN_COUNT, scanCount));
    }

    /**
     * 把字面前缀转成 {@code SCAN MATCH} 的 glob 模式：转义元字符后追加 {@code *}。
     *
     * @param prefix 字面前缀
     * @return glob 模式，如 {@code user:} → {@code user:*}
     */
    static String toGlobPattern(String prefix) {
        StringBuilder out = new StringBuilder(prefix.length() + 8);
        for (int i = 0; i < prefix.length(); i++) {
            char ch = prefix.charAt(i);
            if (ch == '*' || ch == '?' || ch == '[' || ch == ']' || ch == '\\') {
                out.append('\\');
            }
            out.append(ch);
        }
        return out.append('*').toString();
    }

    /**
     * 重命名 key。
     *
     * @param oldKey 原 key
     * @param newKey 新 key
     */
    public static void rename(String oldKey, String newKey) {
        redis().rename(oldKey, newKey);
    }

    // ------------------------------------------------------------------ string (value)

    /**
     * 写入值（永不过期）。
     *
     * @param key   键
     * @param value 值
     */
    public static void set(String key, Object value) {
        redis().opsForValue().set(key, value);
    }

    /**
     * 写入值并设置过期时间。
     *
     * @param key     键
     * @param value   值
     * @param timeout 过期时长
     */
    public static void set(String key, Object value, Duration timeout) {
        redis().opsForValue().set(key, value, timeout);
    }

    /**
     * 仅当 key 不存在时写入（分布式锁常用），并设置过期时间。
     *
     * @param key     键
     * @param value   值
     * @param timeout 过期时长
     * @return 是否写入成功（key 原本不存在）
     */
    public static boolean setIfAbsent(String key, Object value, Duration timeout) {
        return Boolean.TRUE.equals(redis().opsForValue().setIfAbsent(key, value, timeout));
    }

    /**
     * 读取值。
     *
     * @param key 键
     * @param <T> 类型
     * @return 值，不存在为 {@code null}
     */
    @SuppressWarnings("unchecked")
    public static <T> T get(String key) {
        return (T) redis().opsForValue().get(key);
    }

    /**
     * 读取旧值并写入新值（原子）。
     *
     * @param key   键
     * @param value 新值
     * @param <T>   类型
     * @return 旧值
     */
    @SuppressWarnings("unchecked")
    public static <T> T getAndSet(String key, Object value) {
        return (T) redis().opsForValue().getAndSet(key, value);
    }

    /**
     * 批量写入。
     *
     * @param map 键值对
     */
    public static void multiSet(Map<String, Object> map) {
        redis().opsForValue().multiSet(map);
    }

    /**
     * 批量读取。
     *
     * @param keys 键集合
     * @return 值列表（顺序与入参一致，缺失为 null）
     */
    public static List<Object> multiGet(Collection<String> keys) {
        return redis().opsForValue().multiGet(keys);
    }

    /**
     * 原子自增。
     *
     * @param key   键
     * @param delta 增量
     * @return 自增后的值
     */
    public static long increment(String key, long delta) {
        Long v = redis().opsForValue().increment(key, delta);
        return v == null ? 0L : v;
    }

    /**
     * 原子自减。
     *
     * @param key   键
     * @param delta 减量
     * @return 自减后的值
     */
    public static long decrement(String key, long delta) {
        Long v = redis().opsForValue().decrement(key, delta);
        return v == null ? 0L : v;
    }

    // ------------------------------------------------------------------ hash

    /**
     * 写入 hash 字段。
     *
     * @param key      键
     * @param hashKey  字段名
     * @param value    字段值
     */
    public static void hSet(String key, String hashKey, Object value) {
        redis().opsForHash().put(key, hashKey, value);
    }

    /**
     * 批量写入 hash。
     *
     * @param key 键
     * @param map 字段-值映射
     */
    public static void hSetAll(String key, Map<String, Object> map) {
        redis().opsForHash().putAll(key, map);
    }

    /**
     * 读取 hash 字段。
     *
     * @param key     键
     * @param hashKey 字段名
     * @param <T>     类型
     * @return 字段值
     */
    @SuppressWarnings("unchecked")
    public static <T> T hGet(String key, String hashKey) {
        return (T) redis().opsForHash().get(key, hashKey);
    }

    /**
     * 读取整个 hash。
     *
     * @param key 键
     * @return 全部字段-值
     */
    public static Map<Object, Object> hGetAll(String key) {
        return redis().opsForHash().entries(key);
    }

    /**
     * 判断 hash 字段是否存在。
     *
     * @param key     键
     * @param hashKey 字段名
     * @return 是否存在
     */
    public static boolean hExists(String key, String hashKey) {
        return redis().opsForHash().hasKey(key, hashKey);
    }

    /**
     * 删除 hash 字段。
     *
     * @param key      键
     * @param hashKeys 字段名
     * @return 删除数量
     */
    public static long hDelete(String key, Object... hashKeys) {
        return redis().opsForHash().delete(key, hashKeys);
    }

    /**
     * hash 字段原子自增。
     *
     * @param key     键
     * @param hashKey 字段名
     * @param delta   增量
     * @return 自增后的值
     */
    public static long hIncrement(String key, String hashKey, long delta) {
        return redis().opsForHash().increment(key, hashKey, delta);
    }

    // ------------------------------------------------------------------ list

    /**
     * 从右侧压入元素（尾部追加）。
     *
     * @param key   键
     * @param value 元素
     * @return 操作后列表长度
     */
    public static long rPush(String key, Object value) {
        Long n = redis().opsForList().rightPush(key, value);
        return n == null ? 0L : n;
    }

    /**
     * 从左侧压入元素（头部插入）。
     *
     * @param key   键
     * @param value 元素
     * @return 操作后列表长度
     */
    public static long lPush(String key, Object value) {
        Long n = redis().opsForList().leftPush(key, value);
        return n == null ? 0L : n;
    }

    /**
     * 从左侧弹出元素。
     *
     * @param key 键
     * @param <T> 类型
     * @return 元素，空列表为 {@code null}
     */
    @SuppressWarnings("unchecked")
    public static <T> T lPop(String key) {
        return (T) redis().opsForList().leftPop(key);
    }

    /**
     * 从右侧弹出元素。
     *
     * @param key 键
     * @param <T> 类型
     * @return 元素，空列表为 {@code null}
     */
    @SuppressWarnings("unchecked")
    public static <T> T rPop(String key) {
        return (T) redis().opsForList().rightPop(key);
    }

    /**
     * 按范围读取列表元素。
     *
     * @param key   键
     * @param start 起始下标
     * @param end   结束下标（-1 表示末尾）
     * @return 元素列表
     */
    public static List<Object> lRange(String key, long start, long end) {
        return redis().opsForList().range(key, start, end);
    }

    /**
     * 列表长度。
     *
     * @param key 键
     * @return 长度
     */
    public static long lSize(String key) {
        Long n = redis().opsForList().size(key);
        return n == null ? 0L : n;
    }

    // ------------------------------------------------------------------ set

    /**
     * 向 set 添加元素。
     *
     * @param key    键
     * @param values 元素
     * @return 新增数量
     */
    public static long sAdd(String key, Object... values) {
        Long n = redis().opsForSet().add(key, values);
        return n == null ? 0L : n;
    }

    /**
     * 移除 set 元素。
     *
     * @param key    键
     * @param values 元素
     * @return 移除数量
     */
    public static long sRemove(String key, Object... values) {
        Long n = redis().opsForSet().remove(key, values);
        return n == null ? 0L : n;
    }

    /**
     * 判断元素是否在 set 中。
     *
     * @param key   键
     * @param value 元素
     * @return 是否存在
     */
    public static boolean sIsMember(String key, Object value) {
        return Boolean.TRUE.equals(redis().opsForSet().isMember(key, value));
    }

    /**
     * 读取 set 全部成员。
     *
     * @param key 键
     * @return 成员集合
     */
    public static Set<Object> sMembers(String key) {
        return redis().opsForSet().members(key);
    }

    /**
     * set 成员数量。
     *
     * @param key 键
     * @return 数量
     */
    public static long sSize(String key) {
        Long n = redis().opsForSet().size(key);
        return n == null ? 0L : n;
    }

    // ------------------------------------------------------------------ zset（有序集合）

    /**
     * 添加成员及其分数。
     *
     * @param key   键
     * @param value 成员
     * @param score 分数
     * @return 是否新增（false 表示已存在仅更新分数）
     */
    public static boolean zAdd(String key, Object value, double score) {
        return Boolean.TRUE.equals(redis().opsForZSet().add(key, value, score));
    }

    /**
     * 成员分数自增。
     *
     * @param key   键
     * @param value 成员
     * @param delta 增量
     * @return 自增后的分数
     */
    public static double zIncrementScore(String key, Object value, double delta) {
        Double s = redis().opsForZSet().incrementScore(key, value, delta);
        return s == null ? 0d : s;
    }

    /**
     * 按分数升序读取指定排名区间的成员。
     *
     * @param key   键
     * @param start 起始排名
     * @param end   结束排名（-1 末尾）
     * @return 成员集合（有序）
     */
    public static Set<Object> zRange(String key, long start, long end) {
        return redis().opsForZSet().range(key, start, end);
    }

    /**
     * 按分数降序读取指定排名区间的成员（排行榜常用）。
     *
     * @param key   键
     * @param start 起始排名
     * @param end   结束排名（-1 末尾）
     * @return 成员集合（有序）
     */
    public static Set<Object> zReverseRange(String key, long start, long end) {
        return redis().opsForZSet().reverseRange(key, start, end);
    }

    /**
     * 移除 zset 成员。
     *
     * @param key    键
     * @param values 成员
     * @return 移除数量
     */
    public static long zRemove(String key, Object... values) {
        Long n = redis().opsForZSet().remove(key, values);
        return n == null ? 0L : n;
    }
}
