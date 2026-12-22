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

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * 一条已发出的 SSE 事件快照（断线补推的最小单元）。
 *
 * <p>{@link SseEventStore} 用它承载「事件 ID + 事件名 + 载荷 + 入缓冲时刻」，客户端带
 * {@code Last-Event-ID} 重连时即可按 id 顺序补发积压事件。</p>
 *
 * @param id        事件 ID，对应 SSE 帧的 {@code id:} 行；本模块由
 *                  {@link SseEmitterManager} 按单实例单调递增的十进制字符串下发
 * @param eventType 事件名，对应帧的 {@code event:} 行
 * @param data      载荷；{@code null} 表示「只有事件名、无数据」（与
 *                  {@link SseEmitterManager} 对 {@code null} 载荷的既有语义一致）
 * @param timestamp 事件进入缓冲区的时刻（仅供排查，<strong>不参与</strong> id 先后比较）
 * @author wenbin
 * @since 2026-12-22
 */
public record SseEvent(String id, String eventType, @Nullable Object data, Instant timestamp) {
}
