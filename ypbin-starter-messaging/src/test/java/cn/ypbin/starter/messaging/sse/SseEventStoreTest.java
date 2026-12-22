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

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * {@link SseEventStore} 单元测试。
 *
 * <p>覆盖四类语义：容量淘汰、按 id 增量补推、游标不可比较时的有界回放、空结果非 {@code null}。</p>
 *
 * @author wenbin
 * @since 2026-12-22
 */
class SseEventStoreTest {

    private static SseEvent event(String id) {
        return new SseEvent(id, "notice", "payload-" + id, Instant.parse("2026-12-22T00:00:00Z"));
    }

    private static void storeIds(SseEventStore store, String audience, String... ids) {
        for (String id : ids) {
            store.store(audience, event(id));
        }
    }

    @Test
    void shouldReturnEventsNewerThanCursor() {
        SseEventStore store = new SseEventStore(10);
        storeIds(store, "user:1", "1", "2", "3", "4");

        List<SseEvent> events = store.since("user:1", "2");

        assertThat(events).extracting(SseEvent::id).containsExactly("3", "4");
    }

    /** 游标恰好是最新一条 ⇒ 一条都不缺，必须返回空集合（返回全量会让每次重连都重复推送一遍）。 */
    @Test
    void shouldReturnEmptyWhenCursorIsUpToDate() {
        SseEventStore store = new SseEventStore(10);
        storeIds(store, "user:1", "1", "2", "3");

        assertThat(store.since("user:1", "3")).isEmpty();
    }

    @Test
    void shouldReturnAllWhenCursorMissingOrNotNumeric() {
        SseEventStore store = new SseEventStore(10);
        storeIds(store, "user:1", "1", "2");

        assertThat(store.since("user:1", null)).extracting(SseEvent::id).containsExactly("1", "2");
        assertThat(store.since("user:1", "  ")).extracting(SseEvent::id).containsExactly("1", "2");
        assertThat(store.since("user:1", "abc")).extracting(SseEvent::id).containsExactly("1", "2");
    }

    /**
     * 游标大于缓冲内最大 id：事件号来自另一条序列（进程重启从 1 重新发号、或另一实例各自发号）。
     * 此时无法判断先后，按「回放整个缓冲」处理——宁可少量重复，也不静默丢消息。
     */
    @Test
    void shouldReplayWholeBufferWhenCursorBelongsToAnotherSequence() {
        SseEventStore store = new SseEventStore(10);
        storeIds(store, "user:1", "1", "2");

        assertThat(store.since("user:1", "57")).extracting(SseEvent::id).containsExactly("1", "2");
    }

    /** 事件 ID 必须按数值比较：字典序会把 "10" 排在 "9" 之前，导致补推顺序错乱。 */
    @Test
    void shouldCompareEventIdsNumericallyNotLexicographically() {
        SseEventStore store = new SseEventStore(10);
        storeIds(store, "user:1", "8", "9", "10", "11");

        assertThat(store.since("user:1", "9")).extracting(SseEvent::id).containsExactly("10", "11");
    }

    @Test
    void shouldEvictOldestWhenExceedingCapacity() {
        SseEventStore store = new SseEventStore(2);
        storeIds(store, "user:1", "1", "2", "3");

        assertThat(store.since("user:1", null)).extracting(SseEvent::id).containsExactly("2", "3");
    }

    @Test
    void shouldClampNonPositiveCapacityToAtLeastOne() {
        SseEventStore store = new SseEventStore(0);
        storeIds(store, "user:1", "1", "2");

        assertThat(store.since("user:1", null)).extracting(SseEvent::id).containsExactly("2");
    }

    @Test
    void shouldIsolateAudiences() {
        SseEventStore store = new SseEventStore(10);
        store.store("user:1", event("1"));
        store.store("user:2", event("2"));

        assertThat(store.since("user:1", null)).extracting(SseEvent::id).containsExactly("1");
        assertThat(store.since("user:2", null)).extracting(SseEvent::id).containsExactly("2");
    }

    @Test
    void shouldReturnEmptyListForUnknownAudience() {
        SseEventStore store = new SseEventStore(10);

        assertThat(store.since("nobody", "1")).isNotNull().isEmpty();
    }

    @Test
    void shouldKeepInsertionOrderForSameAudience() {
        SseEventStore store = new SseEventStore(5);
        storeIds(store, "user:1", "3", "1", "2");

        assertThat(store.since("user:1", null)).extracting(SseEvent::id).containsExactly("3", "1", "2");
    }
}
