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

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * SSE 配置项。
 *
 * @author wenbin
 * @since 2026-07-31
 */
@ConfigurationProperties(prefix = SseProperties.PREFIX)
public class SseProperties {

    public static final String PREFIX = "ypbin.sse";

    /** 内置订阅端点默认路径 */
    public static final String DEFAULT_PATH = "/ypbin/sse/subscribe";

    /** 是否启用 SSE，默认关闭（需显式开启） */
    private boolean enabled = false;

    /** 是否注册内置订阅端点 {@code /ypbin/sse/subscribe} */
    private boolean registerEndpoint = true;

    /** 内置订阅端点路径 */
    private String path = DEFAULT_PATH;

    /** 一次性订阅票据签发端点路径（Header 令牌鉴权场景：先换票再用 ticket 订阅） */
    private String ticketPath = "/ypbin/sse/ticket";

    /** 一次性订阅票据有效期（秒），换票后应尽快用于订阅 */
    private long ticketTtlSeconds = 30L;

    /**
     * 连接超时（毫秒），默认 0 不超时。
     *
     * <p>0 表示长连接不设总超时，由心跳（{@link #getHeartbeatIntervalSeconds()}）负责保活与死连接检测，
     * 适合通知中心等长连接场景（前端已有重连兜底）。配有限值则作为安全网，到点由容器回收连接
     * （回收时全局异常处理器已静默化，不产生 ERROR 噪音）。</p>
     */
    private long timeout = 0L;

    /**
     * 心跳间隔（秒），默认 30。定期向连接发送 {@code : ping} 注释帧，保活中间代理并尽早暴露死连接
     * （发送失败即回收）。0 表示关闭心跳。
     */
    private long heartbeatIntervalSeconds = 30L;

    /**
     * 跨实例扇出开关，默认 true（仅在 classpath 与容器都存在 {@code StringRedisTemplate} 时生效）。
     *
     * <p>关闭即退化为纯单实例投递（连接注册表在内存，仅本实例能收到推送）。</p>
     */
    private boolean fanoutEnabled = true;

    /**
     * 跨实例扇出 Redis 频道名，默认 {@code ypbin:sse:fanout}。
     *
     * <p><strong>多个应用共用同一 Redis 实例时必须改成本应用专属的频道名</strong>（建议含应用标识），
     * 否则会互相收到并不属于自己的扇出帧。</p>
     */
    private String fanoutChannel = "ypbin:sse:fanout";

    /** 断线补推事件缓冲区配置（{@code ypbin.sse.event-store.*}） */
    private EventStore eventStore = new EventStore();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public boolean isRegisterEndpoint() {
        return registerEndpoint;
    }

    public void setRegisterEndpoint(boolean registerEndpoint) {
        this.registerEndpoint = registerEndpoint;
    }

    public String getPath() {
        return path;
    }

    public void setPath(String path) {
        this.path = path;
    }

    public String getTicketPath() {
        return ticketPath;
    }

    public void setTicketPath(String ticketPath) {
        this.ticketPath = ticketPath;
    }

    public long getTicketTtlSeconds() {
        return ticketTtlSeconds;
    }

    public void setTicketTtlSeconds(long ticketTtlSeconds) {
        this.ticketTtlSeconds = ticketTtlSeconds;
    }

    public long getTimeout() {
        return timeout;
    }

    public void setTimeout(long timeout) {
        this.timeout = timeout;
    }

    public long getHeartbeatIntervalSeconds() {
        return heartbeatIntervalSeconds;
    }

    public void setHeartbeatIntervalSeconds(long heartbeatIntervalSeconds) {
        this.heartbeatIntervalSeconds = heartbeatIntervalSeconds;
    }

    public boolean isFanoutEnabled() {
        return fanoutEnabled;
    }

    public void setFanoutEnabled(boolean fanoutEnabled) {
        this.fanoutEnabled = fanoutEnabled;
    }

    public String getFanoutChannel() {
        return fanoutChannel;
    }

    public void setFanoutChannel(String fanoutChannel) {
        this.fanoutChannel = fanoutChannel;
    }

    public EventStore getEventStore() {
        return eventStore;
    }

    public void setEventStore(EventStore eventStore) {
        this.eventStore = eventStore;
    }

    /**
     * 断线补推事件缓冲区配置（{@code ypbin.sse.event-store.*}）。
     *
     * <p>开启后 {@link SseEmitterManager} 会把最近发出的事件留在内存里，客户端带
     * {@code Last-Event-ID} 重连时按 id 顺序补发积压事件（{@link SseEventStore}）。关闭即不做补推，
     * 断线期间的事件按原有语义丢弃（实时推送行为完全不受影响）。</p>
     *
     * @author wenbin
     * @since 2026-12-22
     */
    public static class EventStore {

        /** 配置前缀。 */
        public static final String PREFIX = "ypbin.sse.event-store";

        /** 每个 audience 默认保留的最近事件条数。 */
        public static final int DEFAULT_CAPACITY_PER_AUDIENCE = SseEventStore.DEFAULT_CAPACITY_PER_AUDIENCE;

        /**
         * 是否启用断线补推缓冲，默认开启。
         *
         * <p>默认开启的理由：不补推时客户端断线期间的事件<strong>静默丢失</strong>，而代价只是每个
         * audience 至多 {@value #DEFAULT_CAPACITY_PER_AUDIENCE} 条事件的内存。</p>
         */
        private boolean enabled = true;

        /**
         * 每个 audience 保留的最近事件条数，默认 {@value #DEFAULT_CAPACITY_PER_AUDIENCE}。
         *
         * <p>超出即淘汰最旧一条：容量决定「一次断线最多能补回多少条」，也是内存上限的唯一开关，
         * 调大前先算清「在线目标数 × 条数 × 单条载荷」。</p>
         */
        private int capacityPerAudience = DEFAULT_CAPACITY_PER_AUDIENCE;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public int getCapacityPerAudience() {
            return capacityPerAudience;
        }

        public void setCapacityPerAudience(int capacityPerAudience) {
            this.capacityPerAudience = capacityPerAudience;
        }
    }
}
