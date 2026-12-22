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
package cn.ypbin.starter.messaging.sse;

import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import org.jspecify.annotations.Nullable;

/**
 * SSE 断线补推事件缓冲区（内存实现，按 audience 循环缓冲）。
 *
 * <p><strong>解决的问题</strong>：{@code EventSource} 断线自动重连时会把最后收到的事件 ID 放进
 * {@code Last-Event-ID} 请求头（浏览器自动重连时也不例外）。若服务端不保留已发事件，重连后这段时间
 * 的事件就永久丢失——通知中心等场景表现为「漏消息且无任何报错」。本类保存每个 audience 最近
 * {@code capacityPerAudience} 条事件，供 {@link SseEmitterManager#connect(String, String)} 补发。</p>
 *
 * <p><strong>容量语义</strong>：每个 audience 一条 {@link LinkedList} 环形缓冲，超出容量即从头部淘汰
 * <em>最旧</em>的事件；因此「断线期间积压超过容量」时只补最近 {@code capacityPerAudience} 条，
 * 不是无界补发（无界补发会把一次重连变成流量风暴）。</p>
 *
 * <p><strong>id 比较口径</strong>（{@link #since(String, String)}）：事件 ID 按十进制长整型比较，
 * 而非字符串字典序——否则 {@code "10"} 会排在 {@code "9"} 前面，补推顺序错乱。判断分三种情况：</p>
 * <ol>
 *     <li>客户端游标可解析且不大于缓冲内最大 id：只返回 id 更大的事件（正常增量补推；
 *     游标恰好等于最大 id 时返回空集合 = 一条都不缺）；</li>
 *     <li>游标大于缓冲内最大 id：说明游标来自另一条事件号序列（进程重启后从 1 重新发号，
 *     或多实例各自发号），无法判断先后，<strong>回放整个缓冲</strong>（有容量上限，宁可少量重复
 *     也不静默丢消息，客户端按事件 ID 去重成本很低）；</li>
 *     <li>游标缺失/不可解析：同样回放整个缓冲（fail-open，有界）。</li>
 * </ol>
 *
 * <p><strong>内存边界</strong>：除每 audience 的条数上限外，audience 键本身也会累积，故按
 * {@link #AUDIENCE_IDLE_TTL_MILLIS} 淘汰长时间无读写的 audience（照抄同仓
 * {@code InMemorySseTicketStore} 的「间隔清扫 + 惰性触发」做法，不引入额外线程）。该 TTL 只影响
 * 「断线多久之后不再补推」，不影响实时推送。</p>
 *
 * <p><strong>多实例部署的边界</strong>：缓冲区在进程内，事件 ID 也在进程内发号。多实例网关/服务下，
 * 补推只覆盖「本实例」发出的与投递到本实例的事件；需要全局一致的补推请用分布式实现替换本类
 * （装配点为 {@code ypbin.sse.event-store.*}，宿主任一 {@code SseEventStore} Bean 均可覆盖）。</p>
 *
 * @author wenbin
 * @since 2026-12-22
 */
public class SseEventStore {

    /** 单 audience 默认缓冲条数（{@code ypbin.sse.event-store.capacity-per-audience} 的默认值）。 */
    public static final int DEFAULT_CAPACITY_PER_AUDIENCE = 100;

    /** audience 缓冲区空闲多久后淘汰（毫秒）：超过该时长说明不会再有人带旧游标重连。 */
    static final long AUDIENCE_IDLE_TTL_MILLIS = 30L * 60L * 1000L;

    /** 清扫间隔（毫秒）：与写入同线程惰性执行，避免为清理单独起调度线程。 */
    static final long CLEANUP_INTERVAL_MILLIS = 60L * 1000L;

    private final Map<String, Buffer> buffers = new ConcurrentHashMap<>();

    private final int capacityPerAudience;

    private final AtomicLong lastCleanupAt = new AtomicLong(System.currentTimeMillis());

    /** 单 audience 的循环缓冲区 + 最近一次读写时刻（用于空闲淘汰）。 */
    private record Buffer(LinkedList<SseEvent> events, AtomicLong lastAccessAt) {
    }

    /** 用默认容量（{@value #DEFAULT_CAPACITY_PER_AUDIENCE} 条/audience）构造。 */
    public SseEventStore() {
        this(DEFAULT_CAPACITY_PER_AUDIENCE);
    }

    /**
     * 指定每 audience 的缓冲条数。
     *
     * @param capacityPerAudience 每个 audience 保留的最近事件条数；非正数按 1 处理（保留至少一条，
     *                            避免「配了 0 就静默不补推」这种难以排查的退化）
     */
    public SseEventStore(int capacityPerAudience) {
        this.capacityPerAudience = Math.max(1, capacityPerAudience);
    }

    /**
     * 记录一条已发出的事件（超出容量即淘汰最旧一条）。
     *
     * @param audience 扇出目标键
     * @param event    事件快照（{@link SseEvent#id()} 为补推比较依据，非空）
     */
    public void store(String audience, SseEvent event) {
        long now = System.currentTimeMillis();
        cleanupIfNeeded(now);
        Buffer buffer = buffers.computeIfAbsent(audience, k -> new Buffer(new LinkedList<>(), new AtomicLong(now)));
        synchronized (buffer.events()) {
            buffer.events().addLast(event);
            while (buffer.events().size() > capacityPerAudience) {
                buffer.events().removeFirst();
            }
            buffer.lastAccessAt().set(now);
        }
    }

    /**
     * 查询某 audience 中「晚于客户端游标」的事件（补推用）。
     *
     * @param audience 扇出目标键
     * @param eventId  客户端上报的最后事件 ID（{@code Last-Event-ID}），可为 {@code null}
     * @return 按发生顺序排列的事件列表；无缓冲/无匹配时返回空列表（<strong>不返回 null</strong>）
     */
    public List<SseEvent> since(String audience, @Nullable String eventId) {
        Buffer buffer = buffers.get(audience);
        if (buffer == null) {
            return List.of();
        }
        List<SseEvent> snapshot;
        synchronized (buffer.events()) {
            if (buffer.events().isEmpty()) {
                return List.of();
            }
            snapshot = new ArrayList<>(buffer.events());
            buffer.lastAccessAt().set(System.currentTimeMillis());
        }
        Long boundary = parseEventId(eventId);
        if (boundary == null) {
            // 游标缺失或不可解析：无法判断缺哪些，回放整个缓冲（有容量上限）
            return List.copyOf(snapshot);
        }
        Long maxBufferedId = maxEventId(snapshot);
        if (maxBufferedId == null || boundary > maxBufferedId) {
            // 游标不落在本缓冲的事件号序列内（进程重启后重新发号 / 来自其它实例）：回放全部
            return List.copyOf(snapshot);
        }
        List<SseEvent> newer = new ArrayList<>(snapshot.size());
        for (SseEvent event : snapshot) {
            Long id = parseEventId(event.id());
            if (id != null && id > boundary) {
                newer.add(event);
            }
        }
        return List.copyOf(newer);
    }

    /**
     * 解析事件 ID 为可比较的数值。
     *
     * @param eventId 事件 ID（可为 {@code null}）
     * @return 十进制长整型；缺失或非数字返回 {@code null}（调用方按「无法比较」处理）
     */
    @Nullable
    static Long parseEventId(@Nullable String eventId) {
        if (eventId == null || eventId.isBlank()) {
            return null;
        }
        try {
            return Long.valueOf(eventId.trim());
        } catch (NumberFormatException e) {
            // 客户端可能塞任意垃圾字符串：解析失败不等于错误，只代表「无法按数值比较」
            return null;
        }
    }

    /**
     * 缓冲内可解析的最大事件 ID。
     *
     * @param events 缓冲快照
     * @return 最大 id；全部不可解析时为 {@code null}
     */
    @Nullable
    private static Long maxEventId(List<SseEvent> events) {
        Long max = null;
        for (SseEvent event : events) {
            Long id = parseEventId(event.id());
            if (id != null && (max == null || id > max)) {
                max = id;
            }
        }
        return max;
    }

    /**
     * 惰性清扫：按固定间隔淘汰长时间无读写的 audience 缓冲。
     *
     * <p>只在写入路径触发，且用 CAS 保证并发下最多一个线程真正清扫（与
     * {@code InMemorySseTicketStore} 同一取舍：不为清理单独起线程或调度器）。</p>
     *
     * @param now 当前时刻（毫秒）
     */
    private void cleanupIfNeeded(long now) {
        long last = lastCleanupAt.get();
        if (now - last < CLEANUP_INTERVAL_MILLIS) {
            return;
        }
        if (!lastCleanupAt.compareAndSet(last, now)) {
            return;
        }
        buffers.entrySet().removeIf(entry -> now - entry.getValue().lastAccessAt().get() >= AUDIENCE_IDLE_TTL_MILLIS);
    }
}
