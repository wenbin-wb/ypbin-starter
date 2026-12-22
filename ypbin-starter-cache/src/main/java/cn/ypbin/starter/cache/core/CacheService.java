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
package cn.ypbin.starter.cache.core;

import java.time.Duration;
import java.util.Collection;
import java.util.Map;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

/**
 * 缓存能力契约。
 *
 * <p>面向业务提供与具体实现无关的缓存操作。当前默认基于 Redis 实现，
 * 后续新增多级缓存 / 本地缓存等实现时，业务代码无需变更。</p>
 *
 * @author wenbin
 * @since 2026-07-30
 */
public interface CacheService {

    /**
     * 写入缓存（永不过期）。
     *
     * @param key   键
     * @param value 值
     */
    void set(String key, Object value);

    /**
     * 写入缓存并设置过期时间。
     *
     * @param key     键
     * @param value   值
     * @param timeout 过期时长
     */
    void set(String key, Object value, Duration timeout);

    /**
     * 仅当键不存在时原子写入缓存并设置过期时间。
     *
     * @param key     键
     * @param value   值
     * @param timeout 过期时长
     * @return 是否写入成功
     */
    boolean setIfAbsent(String key, Object value, Duration timeout);

    /**
     * 读取缓存。
     *
     * @param key  键
     * @param type 期望类型
     * @param <T>  泛型
     * @return 值，不存在时为 {@code null}
     */
    <T> @Nullable T get(String key, Class<T> type);

    /**
     * 删除单个键。
     *
     * @param key 键
     * @return 是否删除成功
     */
    boolean delete(String key);

    /**
     * 仅当缓存值与期望值相等时原子删除。
     *
     * @param key      键
     * @param expected 期望值
     * @return 是否匹配并删除成功
     */
    boolean compareAndDelete(String key, Object expected);

    /**
     * 批量删除。
     *
     * @param keys 键集合
     * @return 删除数量
     */
    long delete(Collection<String> keys);

    /**
     * 按前缀批量删除（{@code SCAN} 游标 + 分批 {@code DEL}，不阻塞 Redis）。
     *
     * <p>语义上等价于「删掉所有以 {@code prefix} 开头的 key」，但实现必须用 {@code SCAN} 游标迭代
     * 而非 {@code KEYS}：{@code KEYS} 是 O(N) 且全程阻塞单线程，生产环境上千万 key 会直接把 Redis
     * 拖到超时；{@code SCAN} 每轮只扫描配置的步长（默认 200）并让出执行权，对线上流量友好。</p>
     *
     * <p>前缀按<strong>字面</strong>匹配，不做通配符解释：调用方传 {@code user:} 即删除
     * {@code user:*}；{@code *}、{@code ?} 等字符会被 {@code SCAN} 当作通配符，故实现内部必须对它们
     * 做转义，避免「传 {@code a*b} 意外命中 {@code axxb}」这类越界删除。</p>
     *
     * <p>非法参数（{@code null} 或空前缀）直接拒绝：空前缀的 {@code SCAN MATCH *} 会扫描全库，
     * 属于误用而非合法调用。返回值为<strong>实际删除成功的 key 个数</strong>（重复/已过期的 key
     * 不计入），扫描期间新写入的同前缀 key <strong>不保证</strong>被删除（{@code SCAN} 的
     * 弱一致性保证，属 Redis 语义而非实现缺陷）。</p>
     *
     * @param prefix 键前缀（非空，按字面匹配）
     * @return 实际删除的键数量
     * @since 2026-12-22
     */
    default long deleteByPrefix(String prefix) {
        throw new UnsupportedOperationException("当前 CacheService 实现未支持 deleteByPrefix，请升级实现类");
    }

    /**
     * 批量读取（单次 pipeline 往返）。
     *
     * <p>{@code keys.size()} 次单独 {@code GET} 会产生同等数量的 RTT；批量接口要求实现在一次
     * pipeline 内完成，把网络往返压缩到 O(1)。返回的 Map <strong>只包含命中的键</strong>：
     * 未命中的键不放进结果（不放 {@code null} 值），调用方用 {@code containsKey} 判断命中，
     * 避免 {@code Map.get} 返回 null 时无法区分「未命中」与「命中且值为空」。</p>
     *
     * <p>防穿透的空值哨兵（{@code __YPBIN_NULL__}）与单键 {@link #get(String, Class)} 同口径
     * 翻译成「未命中」，不出现在结果里。</p>
     *
     * @param keys 键集合
     * @param type 期望类型（仅作类型标记，类型还原由值序列化器负责）
     * @param <K>  键类型（实现按其字符串形式寻址）
     * @param <T>  值类型
     * @return 命中的键值对；入参为空集时返回空 Map（<strong>不为 {@code null}</strong>）
     * @since 2026-12-22
     */
    default <K, T> Map<K, T> batchGet(Collection<K> keys, Class<T> type) {
        throw new UnsupportedOperationException("当前 CacheService 实现未支持 batchGet，请升级实现类");
    }

    /**
     * 批量写入（单次 pipeline 往返）。
     *
     * <p>所有键使用同一 {@code ttl}；{@code ttl} 为 {@code null} 表示永不过期（与
     * {@link #set(String, Object)} 一致，靠业务主动失效清理）。实现应在一次 pipeline 内完成全部
     * 写入，避免逐键 RTT。</p>
     *
     * <p>入参为空 Map 时不做任何 Redis 操作（空 pipeline 无意义）。</p>
     *
     * @param entries 键值对（键按其字符串形式寻址）
     * @param ttl     统一过期时长，{@code null} 表示永不过期
     * @param <K>     键类型
     * @param <T>     值类型
     * @since 2026-12-22
     */
    default <K, T> void batchSet(Map<K, T> entries, @Nullable Duration ttl) {
        throw new UnsupportedOperationException("当前 CacheService 实现未支持 batchSet，请升级实现类");
    }

    /**
     * 判断键是否存在。
     *
     * @param key 键
     * @return 是否存在
     */
    boolean exists(String key);

    /**
     * 设置过期时间。
     *
     * @param key     键
     * @param timeout 过期时长
     * @return 是否设置成功
     */
    boolean expire(String key, Duration timeout);

    /**
     * 原子自增。
     *
     * @param key   键
     * @param delta 增量
     * @return 自增后的值
     */
    long increment(String key, long delta);

    /**
     * 读取缓存，未命中则回源加载并回填（缓存旁路模式）。
     *
     * <p>实现应内置三重保护：防击穿（回源时加锁/单飞，避免热点 key 过期瞬间大量请求打穿到数据源）、
     * 防穿透（回源结果为 {@code null} 时缓存空值标记短时，避免不存在的 key 反复打到数据源）、
     * 防雪崩（TTL 叠加随机扰动，避免大量 key 同一时刻集中过期）。</p>
     *
     * <p>ttl 传 {@code null} 表示永久缓存（不过期）：适用于「主动失效」模式——数据变更由业务方
     * 显式 {@link #delete(String)} 清理，缓存一致性由主动失效保证，无需时间兜底。</p>
     *
     * @param key    键
     * @param type   期望类型
     * @param loader 回源加载函数（缓存未命中时调用；返回 {@code null} 表示数据源无此数据）
     * @param ttl    缓存过期时长，{@code null} 表示永久（靠主动失效清理）
     * @param <T>    泛型
     * @return 缓存值或回源结果，数据源也无数据时返回 {@code null}
     */
    <T> @Nullable T getOrLoad(String key, Class<T> type, Supplier<T> loader, Duration ttl);

    /**
     * 读取缓存，未命中则回源加载并回填（<b>无需 Class 参数</b>的默认重载）。
     *
     * <p><b>为什么需要它</b>（2026-10-19）：{@link #getOrLoad(String, Class, Supplier, Duration)}
     * 的 {@code type} 参数在现有实现里<b>只用于 (T) 强转、从不参与反序列化</b>——真正的类型还原由
     * Value 序列化器（{@code GenericJacksonJsonRedisSerializer}）按 JSON 内的类型信息完成。
     * 于是当业务要缓存泛型集合（如 {@code List<String>}）时，无法给出正确的 {@code Class}，
     * 只能写 {@code (Class<List<T>>) (Class<?>) List.class} 这种<b>双重强转</b>：
     * 既产生 unchecked 警告，又把「类型安全」的假象带进业务代码
     * （{@code ypbin-admin}/{@code ypbin-iot} 的 {@code SysCache} 各有 4 处，共 8 处）。</p>
     *
     * <p>本重载省掉该参数：调用方只有类型推断（由赋值目标/泛型上下文决定），没有可被误用的
     * {@code Class} 实参。行为与四参版本<b>完全一致</b>（同一套防击穿/穿透/雪崩）。</p>
     *
     * @param key    键
     * @param loader 回源加载函数（缓存未命中时调用；返回 {@code null} 表示数据源无此数据）
     * @param ttl    缓存过期时长，{@code null} 表示永久（靠主动失效清理）
     * @param <T>    泛型
     * @return 缓存值或回源结果，数据源也无数据时返回 {@code null}
     */
    default <T> @Nullable T getOrLoad(String key, Supplier<T> loader, Duration ttl) {
        // 默认实现委托四参版本：Class 仅作类型标记，Object.class 不影响任何实现的取值逻辑
        return getOrLoad(key, castType(), loader, ttl);
    }

    /**
     * 供 {@link #getOrLoad(String, Supplier, Duration)} 传递的占位类型。
     *
     * <p>{@code Object.class} 是安全的：现有两个实现（{@code RedisCacheService} /
     * {@code MultiLevelCacheService}）都只把 type 用于 {@code (T)} 强转，不据此做反序列化。</p>
     *
     * @param <T> 泛型
     * @return {@code Object.class}
     */
    @SuppressWarnings("unchecked")
    private static <T> Class<T> castType() {
        return (Class<T>) Object.class;
    }
}
