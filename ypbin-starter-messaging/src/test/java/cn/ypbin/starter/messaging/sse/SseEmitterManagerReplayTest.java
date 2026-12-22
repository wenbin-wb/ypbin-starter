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

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Test;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitter;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * {@link SseEmitterManager} 断线补推（{@code Last-Event-ID}）单元测试。
 *
 * <p>用「记录帧内容」的 {@link SseEmitter} 替身替换真实连接（{@link SseEmitterManager#newEmitter()} 是
 * 包级可见的替换点），从而在不启动容器的前提下断言「客户端确实收到了哪些帧」。补推发生在
 * {@code connect} 调用线程内，天然可同步断言；实时推送走虚拟线程，用轮询等待落地。</p>
 *
 * @author wenbin
 * @since 2026-12-22
 */
class SseEmitterManagerReplayTest {

    /** 建连时下发的那条注释帧（触发浏览器 {@code onopen}）。 */
    private static final String CONNECTED_FRAME = ":connected";

    /** 异步推送的最长等待时间（毫秒）。 */
    private static final long AWAIT_TIMEOUT_MILLIS = 2000L;

    private final RecordingManager manager = new RecordingManager();

    @Test
    void shouldReplayBufferedEventsNewerThanLastEventIdOnConnect() {
        manager.setEventStore(storeOf("user:1", "1", "2", "3"));

        manager.connect("user:1", "1");

        // 第 0 帧是建连注释帧，其后按缓冲区顺序补发 id=2、id=3
        assertThat(manager.created()).hasSize(1);
        RecordingEmitter emitter = manager.created().get(0);
        assertThat(emitter.frames).hasSize(3);
        assertThat(emitter.frames.get(0)).isEqualTo(CONNECTED_FRAME);
        assertThat(emitter.frames.get(1)).contains("id:2").contains("event:notice").contains("payload-2");
        assertThat(emitter.frames.get(2)).contains("id:3").contains("payload-3");
    }

    @Test
    void shouldNotReplayWithoutLastEventId() {
        manager.setEventStore(storeOf("user:1", "1", "2"));

        manager.connect("user:1");

        assertThat(manager.created().get(0).frames).containsExactly(CONNECTED_FRAME);
    }

    @Test
    void shouldNotReplayWhenEventStoreAbsent() {
        // 未装配缓冲区（如 ypbin.sse.event-store.enabled=false）：连上即可，不补推、不报错
        manager.connect("user:1", "1");

        assertThat(manager.created().get(0).frames).containsExactly(CONNECTED_FRAME);
    }

    @Test
    void shouldIgnoreBlankLastEventId() {
        manager.setEventStore(storeOf("user:1", "1"));

        manager.connect("user:1", "   ");

        assertThat(manager.created().get(0).frames).containsExactly(CONNECTED_FRAME);
    }

    /**
     * 一条连接挂在多个 audience 上时，两个缓冲可能包含同一条事件（一次推送同时命中多个维度）；
     * 补推必须按事件 ID 去重，否则客户端会收到重复帧。
     */
    @Test
    void shouldDeduplicateReplayedEventsAcrossAudiences() {
        SseEventStore store = new SseEventStore(10);
        SseEvent shared = new SseEvent("1", "notice", "payload", Instant.now());
        store.store("user:1", shared);
        store.store("tenant:7", shared);
        manager.setEventStore(store);

        manager.connectAll(Set.of("user:1", "tenant:7"), "0");

        assertThat(manager.created().get(0).frames).hasSize(2);
        assertThat(manager.created().get(0).frames.get(1)).contains("id:1").contains("payload");
    }

    /** 补推发送失败说明连接已死：必须回收注册，不能把死连接留在注册表里等下次推送再炸。 */
    @Test
    void shouldUnregisterConnectionWhenReplaySendFails() {
        // 缓冲里 id=1、2；客户端游标 1 ⇒ 补推 id=2 时连接已断
        manager.setEventStore(storeOf("user:1", "1", "2"));
        // 只放行第 1 次发送（建连注释帧），补推那一帧抛 IOException 模拟客户端已断开
        manager.allowSends = 1;

        manager.connect("user:1", "1");

        assertThat(manager.isOnline("user:1")).isFalse();
        assertThat(manager.created().get(0).frames).as("补推帧未送达，只应有建连注释帧").hasSize(1);
    }

    /** 定向推送必须带事件 ID 且写入缓冲区，否则客户端没有可回传的 {@code Last-Event-ID}。 */
    @Test
    void shouldStoreTargetedEventWithIdAndSendItInFrame() {
        manager.setEventStore(new SseEventStore(10));
        manager.connect("user:1");

        manager.sendToUser("user:1", "notice", "hello");

        awaitUntil("事件写入缓冲区", () -> !manager.getEventStore().since("user:1", null).isEmpty());
        List<SseEvent> buffered = manager.getEventStore().since("user:1", null);
        assertThat(buffered).hasSize(1);
        String eventId = buffered.get(0).id();
        assertThat(eventId).isNotBlank();
        assertThat(buffered.get(0).eventType()).isEqualTo("notice");
        assertThat(buffered.get(0).data()).isEqualTo("hello");

        awaitUntil("帧下发到连接", () -> manager.created().get(0).frames.size() >= 2);
        assertThat(manager.created().get(0).frames.get(1))
            .contains("id:" + eventId)
            .contains("event:notice")
            .contains("hello");
    }

    /** 断线期间没有在线连接也必须继续入缓冲：这正是「重连能补回」的前提。 */
    @Test
    void shouldBufferTargetedEventEvenWithoutOnlineConnection() {
        manager.setEventStore(new SseEventStore(10));

        manager.sendToAudience("user:offline", "notice", "late");

        assertThat(manager.getEventStore().since("user:offline", null))
            .extracting(SseEvent::data)
            .containsExactly("late");
    }

    /**
     * 广播没有 audience 维度，按 audience 回放会重复投给同一客户端；故广播只发号、不入缓冲
     * （类注释已声明该边界，此处钉死行为），但实时帧仍要带 id 供客户端排序。
     */
    @Test
    void shouldNotBufferBroadcastButStillTagFrameWithId() {
        manager.setEventStore(new SseEventStore(10));
        manager.connect("user:1");

        manager.broadcast("system", Map.of("k", "v"));

        awaitUntil("广播帧下发到连接", () -> manager.created().get(0).frames.size() >= 2);
        assertThat(manager.created().get(0).frames.get(1)).contains("id:").contains("event:system");
        assertThat(manager.getEventStore().since("user:1", null)).isEmpty();
    }

    /** 构造「某 audience 已缓冲 n 条事件」的缓冲区。 */
    private static SseEventStore storeOf(String audience, String... ids) {
        SseEventStore store = new SseEventStore(10);
        Instant now = Instant.now();
        for (String id : ids) {
            store.store(audience, new SseEvent(id, "notice", "payload-" + id, now));
        }
        return store;
    }

    private static void awaitUntil(String description, BooleanSupplier condition) {
        long deadline = System.currentTimeMillis() + AWAIT_TIMEOUT_MILLIS;
        while (System.currentTimeMillis() < deadline) {
            if (condition.getAsBoolean()) {
                return;
            }
            try {
                Thread.sleep(10L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError("等待「" + description + "」时被中断", e);
            }
        }
        throw new AssertionError("等待超时：" + description);
    }

    /** 记录帧内容的连接替身。 */
    static final class RecordingEmitter extends SseEmitter {

        private final List<String> frames = new CopyOnWriteArrayList<>();

        private final AtomicInteger sends = new AtomicInteger();

        private final int allowSends;

        RecordingEmitter(int allowSends) {
            super(60_000L);
            this.allowSends = allowSends;
        }

        @Override
        public void send(SseEventBuilder builder) throws IOException {
            if (sends.incrementAndGet() > allowSends) {
                throw new IOException("client gone");
            }
            StringBuilder frame = new StringBuilder();
            for (ResponseBodyEmitter.DataWithMediaType part : builder.build()) {
                frame.append(part.getData());
            }
            // 帧内容按行拼装、以空行结尾：去掉首尾空白便于逐帧断言（断言的是语义，不是空行个数）
            frames.add(frame.toString().trim());
        }
    }

    /** 用替身连接 + 可观测缓冲区替换生产实现的管理器。 */
    static final class RecordingManager extends SseEmitterManager {

        private final List<RecordingEmitter> created = new CopyOnWriteArrayList<>();

        /** 允许的发送次数，用于模拟「补推时连接已断」；默认不限。 */
        private int allowSends = Integer.MAX_VALUE;

        RecordingManager() {
            // 心跳间隔 0：测试不起调度线程
            super(60_000L, 0);
        }

        @Override
        SseEmitter newEmitter() {
            RecordingEmitter emitter = new RecordingEmitter(allowSends);
            created.add(emitter);
            return emitter;
        }

        List<RecordingEmitter> created() {
            return created;
        }

        @Override
        public SseEventStore getEventStore() {
            SseEventStore store = super.getEventStore();
            if (store == null) {
                throw new AssertionError("测试期望已装配事件缓冲区");
            }
            return store;
        }
    }
}
