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

import java.io.IOException;
import java.time.Instant;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * SSE 连接管理器。
 *
 * <p>维护「扇出目标键 → 该目标的多个 SSE 连接」注册表，（默认维度 userId），支持同一目标多端/多标签页同时在线。负责创建
 * 连接、注册完成/超时/异常时自动摘除，以及向指定目标或全体推送。默认扇出维度是 <strong>userId</strong>
 * （对既有调用方透明）；业务可通过 {@link SseAudienceResolver} 追加「租户/分组/任意 audience」等维度，
 * 用 {@link #connectAudience}/{@link #sendToAudience} 收发。</p>
 *
 * <p>连接对象是内存态，单实例内自洽。多实例部署时，{@link #sendToUser}/{@link #sendToAudience}/
 * {@link #broadcast} 会<strong>同时</strong>做两件事：① 直接投本实例的连接；② 经 {@link SseFanoutBridge}
 * （存在时）把消息发布到 Redis Pub/Sub 频道，其它实例的订阅方收到后投给各自的连接，且丢弃自己发的帧
 * 以避免回环。桥不存在（无 Redis）时退化为纯单实例投递，行为与此前完全一致。</p>
 *
 * <p>推送路径通过虚拟线程执行器异步分发，每个连接的发送互相隔离，一个慢客户端不会阻塞其他连接或调用方线程。</p>
 *
 * <p><strong>断线重连补推</strong>：装配了 {@link SseEventStore}（{@code ypbin.sse.event-store.enabled}，
 * 默认开启）时，定向推送（{@link #sendToUser}/{@link #sendToAudience}）与跨实例投递
 * （{@link #deliverLocal}）的每条事件都会带一个单调递增的事件 ID 并写入缓冲区；
 * {@link #connect(String, String)} 收到客户端上报的 {@code Last-Event-ID} 后，先补发积压事件再返回连接，
 * 使断线期间的消息不再静默丢失。广播（{@link #broadcast}）没有 audience 维度，不进入回放缓冲。</p>
 *
 * @author wenbin
 * @since 2026-08-15
 */
public class SseEmitterManager implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(SseEmitterManager.class);

    /** 用户 → 其所有 SSE 连接（同一用户可多端在线） */
    private final Map<String, Set<SseEmitter>> emitters = new ConcurrentHashMap<>();

    private final long timeoutMillis;

    /** 心跳间隔（毫秒），<=0 表示关闭心跳 */
    private final long heartbeatIntervalMillis;

    /** 心跳调度器（懒创建，daemon 线程不阻塞关闭）；所有连接共享 */
    @Nullable
    private volatile ScheduledExecutorService scheduler;

    /** 发送执行器：每次推送在独立虚拟线程里执行，慢客户端不阻塞其他连接 */
    private final ExecutorService sendExecutor;

    /**
     * 跨实例扇出桥；无 Redis 时为 {@code null}（退化为纯单实例投递）。
     *
     * <p>用 {@code volatile} 而非 final：{@link SseAutoConfiguration} 存在「管理器先注册、桥后注册」的
     * 循环依赖形态（管理器需要在构造时拿到桥来发布，而桥需要管理器来投递本地连接），故提供
     * {@link #setFanoutBridge} 供自动配置在桥装配后回填。</p>
     */
    @Nullable
    private volatile SseFanoutBridge fanoutBridge;

    /**
     * 载荷 codec：桥不存在时用不到，但始终有默认实现（避免可空判断散落各处）。
     *
     * <p><strong>final 且无 setter</strong>：发布侧（{@link #publishFanout}）与订阅侧
     * （{@link SseFanoutSubscriber} 经 {@link #getCodec()}）必须用同一个实例，否则帧里的 codecId
     * 对不上、跨实例帧会被整批丢弃；构造后可变会让这个不变量失效。</p>
     */
    private final SseFanoutCodec codec;

    /**
     * 断线补推事件缓冲区；{@code null} 表示未启用（{@code ypbin.sse.event-store.enabled=false} 或宿主未装配），
     * 此时 {@link #connect(String, String)} 退回「只建连、不补推」的既有行为。
     *
     * <p>同样用 {@code volatile} + setter：装配发生在 {@code @Bean} 阶段，注入回填能让宿主自定义
     * {@link SseEventStore} 时也照常生效（见 {@code SseAutoConfiguration} 的接线 Bean）。</p>
     */
    @Nullable
    private volatile SseEventStore eventStore;

    /**
     * 事件 ID 发号器：单实例内单调递增。
     *
     * <p>用数值而非 UUID，是因为 {@link SseEventStore#since(String, String)} 需要按大小比较「谁更新」；
     * 进程重启后从 1 重新发号，跨序列的游标由缓冲区按「回放整个缓冲」兜底（见该类 Javadoc）。</p>
     */
    private final AtomicLong eventSequence = new AtomicLong();

    /**
     * 单实例构造器（无跨实例扇出，行为与此前完全一致）。
     *
     * @param timeoutMillis          连接超时（毫秒），0 表示不设总超时
     * @param heartbeatIntervalSeconds 心跳间隔（秒），<=0 关闭心跳
     */
    public SseEmitterManager(long timeoutMillis, long heartbeatIntervalSeconds) {
        this(timeoutMillis, heartbeatIntervalSeconds, null, new TextSseFanoutCodec());
    }

    /**
     * 可跨实例扇出的构造器（新增重载，既有签名保持不变）。
     *
     * @param timeoutMillis          连接超时（毫秒），0 表示不设总超时
     * @param heartbeatIntervalSeconds 心跳间隔（秒），<=0 关闭心跳
     * @param fanoutBridge           跨实例扇出桥，可为 {@code null}（纯单实例）
     * @param codec                  扇出载荷编解码器
     */
    public SseEmitterManager(long timeoutMillis, long heartbeatIntervalSeconds,
                             @Nullable SseFanoutBridge fanoutBridge, SseFanoutCodec codec) {
        this.timeoutMillis = timeoutMillis;
        this.heartbeatIntervalMillis = Math.max(0, heartbeatIntervalSeconds) * 1000L;
        this.sendExecutor = buildSendExecutor();
        this.fanoutBridge = fanoutBridge;
        this.codec = codec;
    }

    /**
     * 回填跨实例扇出桥（自动配置在桥装配后调用；桥 Bean 自身依赖本管理器的本地投递能力，
     * 两者互相依赖，故用 setter 打破构造期循环）。
     *
     * @param fanoutBridge 扇出桥，可为 {@code null}
     */
    public void setFanoutBridge(@Nullable SseFanoutBridge fanoutBridge) {
        this.fanoutBridge = fanoutBridge;
    }

    /**
     * 回填断线补推事件缓冲区（{@code null} 表示不做补推）。
     *
     * @param eventStore 事件缓冲区，可为 {@code null}
     */
    public void setEventStore(@Nullable SseEventStore eventStore) {
        this.eventStore = eventStore;
    }

    /**
     * 当前断线补推事件缓冲区。
     *
     * <p>装配用例据此断言「容器里的缓冲区真的被回填进了管理器」——只看 Bean 存在无法证明这一点，
     * 而补推失效恰恰是「Bean 在、管理器没拿到」这种装配问题（见 {@code SseAutoConfiguration} 的接线 Bean）。</p>
     *
     * @return 事件缓冲区；未启用补推时为 {@code null}
     */
    @Nullable
    public SseEventStore getEventStore() {
        return eventStore;
    }

    /**
     * 当前扇出载荷编解码器（发布侧与订阅侧<strong>唯一</strong>的 codec 来源）。
     *
     * <p>发布时写进帧的 {@code codecId} 与 {@link SseFanoutSubscriber} 的比对/解码都取这里，故
     * 「管理器与订阅者用不同 codec ⇒ 跨实例帧被整批丢弃」在结构上不可能发生。方法声明为
     * {@code final} 是有意的：子类覆盖它会重新打开这个缺陷；同理本类<strong>不提供</strong>
     * codec setter——运行期换 codec 会让已发布帧与新解码器错配，需要换请在构造时传入（4 参构造器）。</p>
     *
     * @return codec
     */
    public final SseFanoutCodec getCodec() {
        return codec;
    }

    private static ExecutorService buildSendExecutor() {
        return Executors.newThreadPerTaskExecutor(
            Thread.ofVirtual().name("ypbin-sse-send-", 0).factory());
    }

    /**
     * 为指定用户建立一个 SSE 连接并注册。
     *
     * <p>建连后启动心跳（定期发送 {@code : ping} 注释帧）保活中间代理、尽早暴露死连接；心跳发送失败
     * 即回收连接。连接完成/超时/异常时取消心跳并摘除。</p>
     *
     * @param userId 用户标识
     * @return 新建的 SseEmitter，交给 Controller 返回给客户端
     */
    public SseEmitter connect(String userId) {
        return connectAudience(userId);
    }

    /**
     * 为指定用户建立 SSE 连接，并按客户端上报的 {@code Last-Event-ID} 补发积压事件。
     *
     * <p>补推是<strong>同步</strong>的（在返回 emitter 之前完成），这样客户端拿到的响应里积压事件一定排在
     * 实时事件之前，不会出现乱序。缓冲区未启用时等价于 {@link #connect(String)}。</p>
     *
     * @param userId      用户标识（扇出目标键）
     * @param lastEventId 客户端上报的最后事件 ID（可为 {@code null} 或空串，表示不补推）
     * @return 新建的 SseEmitter，交给 Controller 返回给客户端
     */
    public SseEmitter connect(String userId, @Nullable String lastEventId) {
        return connectAll(Set.of(userId), lastEventId);
    }

    /**
     * 为指定扇出维度建立一个 SSE 连接并注册（新增 API；{@link #connect(String)} 的特例是
     * {@code audience = userId}）。
     *
     * <p>语义与 {@link #connect(String)} 完全一致，只是注册键换成任意 audience。需要一条连接
     * 同时挂多个维度（如「该用户」+「该用户所属租户」）时<strong>不要</strong>多次调用本方法——
     * 用 {@link #connectAll(Set)}：HTTP 响应只能带回一个 emitter，多建出来的连接永远挂不到响应上。</p>
     *
     * @param audience 扇出目标键（非空；建议带类型前缀避免不同维度撞键，如 {@code "tenant:7"}）
     * @return 新建的 SseEmitter，交给 Controller 返回给客户端
     */
    public SseEmitter connectAudience(String audience) {
        return connectAll(Set.of(audience));
    }

    /**
     * 启动心跳任务：每隔 {@code heartbeatIntervalMillis} 发送一条 {@code : ping} 注释帧。
     *
     * <p>发送成功说明连接存活（同时保活中间代理）；失败说明连接已死，取消自身并从<strong>所有</strong>
     * 已注册维度摘除该连接。心跳无法重置容器异步总超时（配了有限 {@code timeout} 时到点仍会回收，
     * 但回收已静默化）。</p>
     *
     * <p><strong>心跳发送不在调度线程里做</strong>：{@code SseEmitter.send} 会阻塞在响应的写锁上，
     * 一个不读数据的客户端就能把单线程调度器占住、让全实例的心跳一起停摆。这里把实际发送丢给
     * {@link #sendExecutor}（虚拟线程），并用 {@code inFlight} 保证同一连接最多一个在途心跳，
     * 慢客户端不会堆积任务、也不影响其它连接。</p>
     *
     * @param audiences 该连接注册的全部扇出目标键
     * @param emitter   连接
     * @return 心跳任务（未启用时返回 {@code null}）
     */
    @Nullable
    private ScheduledFuture<?> startHeartbeat(Collection<String> audiences, SseEmitter emitter) {
        if (heartbeatIntervalMillis <= 0) {
            return null;
        }
        ScheduledFuture<?>[] self = new ScheduledFuture<?>[1];
        AtomicBoolean inFlight = new AtomicBoolean(false);
        ScheduledFuture<?> future = scheduler().scheduleAtFixedRate(() -> {
            if (!inFlight.compareAndSet(false, true)) {
                // 上一次心跳仍阻塞在这个慢客户端的写锁上：跳过本轮，绝不让调度线程陪着阻塞
                return;
            }
            try {
                sendExecutor.execute(() -> {
                    try {
                        emitter.send(SseEmitter.event().comment("ping"));
                    } catch (Exception e) {
                        // 保留 debug 且不带堆栈：心跳失败绝大多数是客户端已断开（每次断开必现，属高频预期降级），
                        // 升 WARN 会按连接数刷屏；连接回收本身是正确处置，不影响功能正确性
                        log.debug("[ypbin-starter] SSE 心跳失败，回收连接：audiences={}", audiences, e);
                        if (self[0] != null) {
                            self[0].cancel(false);
                        }
                        audiences.forEach(audience -> remove(audience, emitter));
                    } finally {
                        inFlight.set(false);
                    }
                });
            } catch (RejectedExecutionException e) {
                // 容器关闭中：执行器已不再接收任务，心跳随之结束
                inFlight.set(false);
            }
        }, heartbeatIntervalMillis, heartbeatIntervalMillis, TimeUnit.MILLISECONDS);
        self[0] = future;
        return future;
    }

    /**
     * 心跳调度器（懒创建单例）。
     *
     * <p>JDK 21 虚拟线程工厂：心跳任务以 I/O 阻塞（慢客户端写入）为主，虚拟线程可弹性承载，
     * 无需预设固定线程数；保留 daemon 语义由虚拟线程工厂的 thread builder 设置。</p>
     *
     * @return 调度器
     */
    private ScheduledExecutorService scheduler() {
        ScheduledExecutorService s = scheduler;
        if (s == null) {
            synchronized (this) {
                s = scheduler;
                if (s == null) {
                    Thread.Builder.OfVirtual builder = Thread.ofVirtual().name("ypbin-sse-heartbeat-", 0);
                    s = Executors.newScheduledThreadPool(1, builder.factory());
                    scheduler = s;
                }
            }
        }
        return s;
    }

    /**
     * 取消心跳任务。
     *
     * @param heartbeat 心跳任务（可为 {@code null}）
     */
    private static void cancelHeartbeat(@Nullable ScheduledFuture<?> heartbeat) {
        if (heartbeat != null) {
            heartbeat.cancel(false);
        }
    }

    /**
     * 心跳是否启用（间隔配置大于 0）。
     *
     * @return 启用返回 true
     */
    boolean isHeartbeatEnabled() {
        return heartbeatIntervalMillis > 0;
    }

    /**
     * 为多个扇出目标建立一个连接并注册到每个目标（同一订阅挂多个维度时用）。
     *
     * <p><strong>必须是「一条连接、多个注册键」</strong>：Spring MVC 只能把一个 {@link SseEmitter}
     * 交给响应处理器，其余 emitter 的 {@code handler} 恒为 {@code null}——它们发不出任何帧
     * （事件只是堆进无上限的 early-send 缓冲），完成/超时/异常回调也永远不会触发，注册表条目
     * 无法摘除。因此这里建<strong>一条</strong>连接，把它加入集合里的每个 audience；
     * 断连时从所有键摘除，心跳只归这条连接所有。</p>
     *
     * <p>广播按连接身份去重，避免同一条连接注册在多个维度时收到重复事件。</p>
     *
     * @param audiences 扇出目标键集合（非空）
     * @return 新建的 SseEmitter，交给 Controller 返回给客户端
     */
    public SseEmitter connectAll(Set<String> audiences) {
        return connectAll(audiences, null);
    }

    /**
     * 为多个扇出目标建立一个连接并注册，并按 {@code Last-Event-ID} 补发积压事件。
     *
     * @param audiences   扇出目标键集合（非空）
     * @param lastEventId 客户端上报的最后事件 ID（可为 {@code null} 或空串，表示不补推）
     * @return 新建的 SseEmitter，交给 Controller 返回给客户端
     */
    public SseEmitter connectAll(Set<String> audiences, @Nullable String lastEventId) {
        if (audiences == null || audiences.isEmpty()) {
            // 调用方契约要求非空集合；真出现空集合时抛异常而不是静默建一条 userId 连接（避免掩盖调用错误）
            throw new IllegalArgumentException("audiences 不能为空");
        }
        List<String> keys = List.copyOf(audiences);
        SseEmitter emitter = newEmitter();
        keys.forEach(audience ->
            emitters.computeIfAbsent(audience, k -> ConcurrentHashMap.newKeySet()).add(emitter));

        Runnable unregister = () -> keys.forEach(audience -> remove(audience, emitter));
        ScheduledFuture<?> heartbeat = startHeartbeat(keys, emitter);
        emitter.onCompletion(() -> {
            cancelHeartbeat(heartbeat);
            unregister.run();
        });
        emitter.onTimeout(() -> {
            cancelHeartbeat(heartbeat);
            unregister.run();
        });
        emitter.onError(e -> {
            cancelHeartbeat(heartbeat);
            unregister.run();
        });
        // 建连即发一条注释帧，触发浏览器 EventSource onopen，并尽早暴露断连
        try {
            emitter.send(SseEmitter.event().comment("connected"));
        } catch (IOException e) {
            cancelHeartbeat(heartbeat);
            unregister.run();
            return emitter;
        }
        // 补推在「连接已注册」之后、返回 emitter 之前完成：积压事件先于任何实时事件到达客户端。
        // 补推发送失败说明连接已死，与初始帧失败同等处置（回收连接），不把死连接留在注册表里。
        if (!isBlank(lastEventId) && !replayBacklog(keys, emitter, lastEventId)) {
            cancelHeartbeat(heartbeat);
            unregister.run();
        }
        return emitter;
    }

    /**
     * 向新连接补发缓冲区里积压的事件。
     *
     * <p>一条连接可能注册在多个 audience 下（{@link #connectAll(Set)}），跨 audience 的缓冲可能包含同一条
     * 事件（同一次推送同时命中多个维度），故按事件 ID 去重后再发，避免客户端收到重复帧。</p>
     *
     * @param audiences   该连接注册的扇出目标键
     * @param emitter     新连接
     * @param lastEventId 客户端上报的最后事件 ID（{@code null}/空白表示「不补推」，由调用方先判空）
     * @return 全部补发成功返回 {@code true}；任一帧发送失败返回 {@code false}（调用方回收连接）
     */
    private boolean replayBacklog(List<String> audiences, SseEmitter emitter, @Nullable String lastEventId) {
        SseEventStore store = eventStore;
        if (store == null) {
            // 未启用缓冲：按既有行为建连即返回，不假装补偿（静默补 0 条与「没这能力」对外都无法区分）
            log.debug("[ypbin-starter] SSE 未启用事件缓冲，跳过断线补推：audiences={}, lastEventId={}",
                audiences, lastEventId);
            return true;
        }
        if (isBlank(lastEventId)) {
            // 无游标（首次连接）：不补推，避免把整个缓冲当成新事件重复下发
            return true;
        }
        Set<String> replayed = new LinkedHashSet<>();
        for (String audience : audiences) {
            for (SseEvent event : store.since(audience, lastEventId)) {
                if (!replayed.add(event.id())) {
                    continue;
                }
                try {
                    SseEmitter.SseEventBuilder builder = SseEmitter.event()
                        .id(event.id())
                        .name(event.eventType());
                    if (event.data() != null) {
                        builder.data(event.data());
                    }
                    emitter.send(builder);
                } catch (Exception e) {
                    // 与 doSend 同口径：发送失败即客户端已断开，保留 debug（每次断开必现，升 WARN 会刷屏）
                    log.debug("[ypbin-starter] SSE 断线补推发送失败，回收连接：audience={}, eventId={}",
                        audience, event.id(), e);
                    return false;
                }
            }
        }
        if (!replayed.isEmpty()) {
            log.debug("[ypbin-starter] SSE 断线补推完成：audiences={}, lastEventId={}, replayed={}",
                audiences, lastEventId, replayed.size());
        }
        return true;
    }

    /**
     * 入参是否「没有可用游标」。
     *
     * @param value 游标文本（可为 {@code null}）
     * @return {@code null} 或全空白返回 {@code true}
     */
    private static boolean isBlank(@Nullable String value) {
        return value == null || value.isBlank();
    }

    /**
     * 向指定用户的所有连接推送，并（存在扇出桥时）跨实例扇出。
     *
     * <p>每条连接在独立虚拟线程里发送，互相隔离，慢客户端不阻塞其他连接。跨实例部分：本地连接由本方法
     * 直接投递；其它实例的连接由订阅方投递，订阅方会丢弃本实例发布的帧（避免回环重复投递）。</p>
     *
     * @param userId    用户标识（扇出目标键）
     * @param eventName 事件名
     * @param data      载荷
     */
    public void sendToUser(String userId, String eventName, Object data) {
        sendToAudience(userId, eventName, data);
    }

    /**
     * 向指定扇出维度的所有连接推送，并跨实例扇出（新增 API，既有签名不受影响）。
     *
     * <p>{@code audience} 是任意扇出目标键，例如 {@code "user:42"}、{@code "tenant:7"}；
     * {@link #sendToUser(String, String, Object)} 就是 {@code audience = userId} 的特例。</p>
     *
     * @param audience  扇出目标键
     * @param eventName 事件名
     * @param data      载荷
     */
    public void sendToAudience(String audience, String eventName, Object data) {
        dispatchLocal(audience, eventName, data);
        publishFanout(eventName, audience, data);
    }

    /**
     * 向全体在线连接广播，并跨实例扇出。
     *
     * <p>每条连接在独立虚拟线程里发送，互相隔离，慢客户端不阻塞其他连接。</p>
     *
     * @param eventName 事件名
     * @param data      载荷
     */
    public void broadcast(String eventName, Object data) {
        dispatchBroadcastLocal(eventName, data);
        publishFanout(eventName, null, data);
    }

    /**
     * 广播给本实例的全部连接。
     *
     * <p>按<strong>连接身份</strong>去重：{@link #connectAll(Set)} 让一条连接注册在多个 audience 下，
     * 若按注册键逐个发送，同一客户端会收到重复事件。</p>
     */
    private void dispatchBroadcastLocal(String eventName, @Nullable Object data) {
        // 广播没有 audience 维度，无法按 audience 回放，故只发号、不落补推缓冲（见类注释）
        String eventId = nextEventId();
        Set<SseEmitter> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        emitters.forEach((audience, set) -> set.forEach(emitter -> {
            if (seen.add(emitter)) {
                sendExecutor.execute(() -> doSend(audience, emitter, eventId, eventName, data));
            }
        }));
    }

    /**
     * 把其它实例扇出过来的消息投给<strong>本实例</strong>的连接（由 {@link SseFanoutSubscriber} 调用）。
     *
     * <p><strong>不再发布</strong>（否则会形成回环风暴）：只做本地投递。载荷由订阅方用同一 codec 解码后传入。</p>
     *
     * @param message 已解码的扇出消息
     * @param data    已解码的载荷
     */
    public void deliverLocal(SseFanoutMessage message, @Nullable Object data) {
        if (message.broadcast()) {
            dispatchBroadcastLocal(message.event(), data);
            return;
        }
        String audience = message.audience();
        if (audience == null) {
            return;
        }
        // 跨实例投递也进补推缓冲：本实例客户端断线重连时要能补回「别人实例发来、我已投递过」的事件
        String eventId = remember(audience, message.event(), data);
        Set<SseEmitter> set = emitters.get(audience);
        if (set == null || set.isEmpty()) {
            return;
        }
        for (SseEmitter emitter : set) {
            sendExecutor.execute(() -> doSend(audience, emitter, eventId, message.event(), data));
        }
    }

    /** 只投本实例连接（不发布）。 */
    private void dispatchLocal(String audience, String eventName, Object data) {
        // 先入缓冲再投递：客户端若在投递途中断开，重连时仍能补到这条（缓冲里有、手上没有）
        String eventId = remember(audience, eventName, data);
        Set<SseEmitter> set = emitters.get(audience);
        if (set == null || set.isEmpty()) {
            return;
        }
        for (SseEmitter emitter : set) {
            sendExecutor.execute(() -> doSend(audience, emitter, eventId, eventName, data));
        }
    }

    /**
     * 记录一条定向事件到补推缓冲，并返回本次派发的事件 ID。
     *
     * <p>未启用缓冲时<strong>仍然发号</strong>：客户端照常能拿到 {@code id:} 行、照常会在重连时回传
     * {@code Last-Event-ID}，只是服务端不保留历史（补推为空）。这样「先开缓冲再观察 ID 是否连续」
     * 不需要改客户端。</p>
     *
     * @param audience  扇出目标键
     * @param eventName 事件名
     * @param data      载荷（可为 {@code null}）
     * @return 事件 ID
     */
    private String remember(String audience, String eventName, @Nullable Object data) {
        String eventId = nextEventId();
        SseEventStore store = eventStore;
        if (store != null) {
            store.store(audience, new SseEvent(eventId, eventName, data, Instant.now()));
        }
        return eventId;
    }

    /**
     * 为本次派发生成事件 ID（单调递增的十进制字符串）。
     *
     * @return 事件 ID
     */
    private String nextEventId() {
        return Long.toString(eventSequence.incrementAndGet());
    }

    /**
     * 发布跨实例扇出消息（桥不存在时静默跳过 = 单实例行为）。
     *
     * <p>载荷无法被 codec 编码时记 WARN 并<strong>只投本实例</strong>：跨实例部分显式丢失，不静默降级成
     * 垃圾帧（见 {@link SseFanoutCodec#encode(Object)}）。<strong>codec 抛异常与「无法编码」同等处理</strong>：
     * 自定义 codec 的 bug 不得反向抛回业务发布线程（实时流是业务写入的旁路），只记 WARN + 完整堆栈。</p>
     */
    private void publishFanout(String eventName, @Nullable String audience, Object data) {
        SseFanoutBridge bridge = fanoutBridge;
        if (bridge == null) {
            return;
        }
        String encoded;
        try {
            encoded = codec.encode(data).orElse(null);
        } catch (Exception e) {
            // 宿主自定义 codec 可能抛任意运行时异常：本实例投递已在调用本方法前完成，
            // 跨实例部分显式丢失即可，绝不能把编码器缺陷反向抛给业务发布线程
            log.warn("[ypbin-starter] SSE 载荷编码异常，仅投本实例（跨实例部分丢失）："
                + "event={}, audience={}, codec={}, payloadType={}",
                eventName, audience, codec.id(), payloadType(data), e);
            return;
        }
        if (encoded == null) {
            log.warn("[ypbin-starter] SSE 载荷无法被 codec={} 编码，仅投本实例（跨实例部分丢失）："
                + "event={}, audience={}, payloadType={}",
                codec.id(), eventName, audience, payloadType(data));
            return;
        }
        try {
            bridge.publish(new SseFanoutMessage(eventName, audience, codec.id(), encoded));
        } catch (Exception e) {
            // 实时流是业务写入的旁路：跨实例发布失败不能反向拖垮调用方，但必须留下可排查的 WARN
            log.warn("[ypbin-starter] SSE 跨实例扇出发布失败（本实例投递不受影响）：event={}, audience={}",
                eventName, audience, e);
        }
    }

    /**
     * 载荷类型名（仅用于日志；{@code data} 允许为 {@code null}，日志语句不得自行 NPE）。
     *
     * @param data 载荷
     * @return 类型名；{@code null} 载荷返回 {@code "null"}
     */
    private static String payloadType(@Nullable Object data) {
        return data == null ? "null" : data.getClass().getName();
    }

    /**
     * 指定用户是否在线。
     *
     * @param userId 用户标识
     * @return 是否在线
     */
    public boolean isOnline(String userId) {
        Set<SseEmitter> set = emitters.get(userId);
        return set != null && !set.isEmpty();
    }

    /**
     * 在线扇出目标键数。
     *
     * <p>默认只按 userId 建连时即在线用户数（同一用户多设备/多标签页仍算一个键）。
     * 启用多维度订阅（{@link #connectAll(Set)}）后，同一条连接会按维度各计一次，此时该值表示
     * 「在线扇出目标键数」而非人数。</p>
     *
     * @return 在线扇出目标键数
     */
    public int onlineCount() {
        return emitters.size();
    }

    /**
     * Spring 容器关闭时释放心跳调度器资源。
     */
    @Override
    public void destroy() {
        // 先停止新推送入队，再等进行中的 doSend 完成（最多 5s），保证优雅关闭
        sendExecutor.shutdown();
        try {
            if (!sendExecutor.awaitTermination(5, TimeUnit.SECONDS)) {
                sendExecutor.shutdownNow();
            }
        } catch (InterruptedException ignored) {
            sendExecutor.shutdownNow();
            Thread.currentThread().interrupt();
        }
        ScheduledExecutorService s = scheduler;
        if (s != null) {
            s.shutdownNow();
        }
    }

    /**
     * 向单条连接发送一帧。
     *
     * @param audience  扇出目标键（仅用于日志与摘除）
     * @param emitter   连接
     * @param eventId   事件 ID（写进帧的 {@code id:} 行，客户端重连时回传为 {@code Last-Event-ID}）
     * @param eventName 事件名
     * @param data      载荷（可为 {@code null}）
     */
    private void doSend(String audience, SseEmitter emitter, String eventId, String eventName,
                        @Nullable Object data) {
        try {
            // SseEventBuilder.data(...) 不接受 null（NullAway 亦不允许）。null 载荷在本模块有明确语义：
            // 「事件名 + 空数据」——多实例扇出时对象载荷无法被默认 codec 承载，订阅方解码得到 null，
            // 此时应把事件名照常投出去（客户端按事件名处理），而不是整个事件都不发。
            SseEmitter.SseEventBuilder builder = SseEmitter.event().id(eventId).name(eventName);
            if (data != null) {
                builder.data(data);
            }
            emitter.send(builder);
        } catch (Exception e) {
            // 发送失败通常意味着客户端已断开，摘除该连接
            log.debug("[ypbin-starter] SSE 推送失败，摘除连接：audience={}, event={}", audience, eventName);
            remove(audience, emitter);
        }
    }

    // 包级可见：供测试替换 emitter 实现（如记录「收到了什么」的替身、复现发送失败）。
    // 生产路径始终返回真实的 SseEmitter；包级可见不属于公开 API（japicmp 只比对 public/protected）。
    SseEmitter newEmitter() {
        return new SseEmitter(timeoutMillis);
    }

    // 包级可见：连接完成/超时/异常回调触发；亦供并发测试直接复现竞态路径
    void remove(String audience, SseEmitter emitter) {
        Set<SseEmitter> set = emitters.get(audience);
        if (set == null) {
            return;
        }
        set.remove(emitter);
        // 该目标已无连接时移除键，避免内存泄漏。用 computeIfPresent 在 bin 锁内原子重判：
        // 若判空到删除之间有新连接并发加入（connect 复用同一 set 引用），此处 v 非空则保留，
        // 避免 remove(key, value) 仅比对引用而误删含新连接的 set，导致新连接成孤儿、收不到推送。
        if (set.isEmpty()) {
            emitters.computeIfPresent(audience, (k, v) -> v.isEmpty() ? null : v);
        }
    }

    /**
     * 当前所有在线扇出目标键（只读快照）。
     *
     * @return 扇出目标键集合
     * @deprecated 与 {@link #onlineAudiences()} 完全等价；「users」在按 audience 建连的语义下会误导，
     *     保留仅为二进制兼容，新代码请用 {@link #onlineAudiences()}
     */
    @Deprecated(since = "4.3.0")
    public Collection<String> onlineUsers() {
        return onlineAudiences();
    }

    /**
     * 当前所有在线扇出目标键（只读快照；语义化命名的新增 API）。
     *
     * @return 扇出目标键集合
     */
    public Collection<String> onlineAudiences() {
        return Set.copyOf(emitters.keySet());
    }
}
