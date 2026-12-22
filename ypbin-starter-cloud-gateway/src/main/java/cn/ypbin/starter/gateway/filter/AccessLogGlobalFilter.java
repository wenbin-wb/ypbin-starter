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
package cn.ypbin.starter.gateway.filter;

import cn.ypbin.starter.core.util.LogSanitizer;
import java.net.URI;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;
import reactor.core.publisher.SignalType;

/**
 * 网关访问日志过滤器。
 *
 * <p><strong>记录什么</strong>：每个经网关的请求一行日志——请求时间（ISO-8601）、HTTP method、path
 * （{@link LogSanitizer#sanitize} 脱敏后）、响应状态码、耗时（毫秒）、{@code X-Request-Id}（若有）。</p>
 *
 * <p><strong>为什么用 {@code doFinally} 而不是 {@code then} 单独挂钩</strong>：网关里「有响应」不等于
 * 「正常完成」——客户端提前断开、下游连接异常都会让链路以 cancel / error 终止。只在正常完成时记日志，
 * 恰好丢掉最需要排查的那批请求（超时、被取消）。{@code doFinally} 对 complete / error / cancel 三种
 * 终止信号都触发一次，天然保证「一次请求恰好一行」。</p>
 *
 * <p><strong>日志级别</strong>：2xx/3xx → INFO；4xx → WARN（客户端/鉴权问题，需关注量级）；
 * 5xx 或链路异常（{@link SignalType#ON_ERROR}，此时可能还没写出响应体、状态码仍是默认 200）→ ERROR。
 * 级别判定读<strong>响应状态码</strong>而非异常类型：网关自身的内置过滤器也会改写状态码，
 * 那才是客户端真正看到的视图。</p>
 *
 * <p><strong>为什么 path 必须脱敏</strong>：路径来自客户端，可携带 CR/LF 与控制字符——不脱敏就变成
 * <em>日志注入</em>（攻击者伪造额外日志行）；{@link LogSanitizer} 同时做换行替换与 500 字符截断，
 * 顺手挡住「超长 URL 打爆日志」。<strong>不记查询串</strong>：{@code ?token=...} 之类的凭据落在日志里
 * 属于敏感信息泄露，查询串的排查价值由请求 ID 与下游日志承担。</p>
 *
 * <p>执行顺序由 {@code ypbin.gateway.access-log.order} 决定（默认
 * {@link AccessLogProperties#DEFAULT_ORDER}），要记录最终响应就应排在鉴权/限流/黑名单之后。</p>
 *
 * @author wenbin
 * @since 2026-12-22
 */
public class AccessLogGlobalFilter implements GlobalFilter, Ordered {

    private static final Logger log = LoggerFactory.getLogger(AccessLogGlobalFilter.class);

    /** 客户端错误（4xx）起始码。 */
    private static final int CLIENT_ERROR_STATUS = 400;

    /** 服务端错误（5xx）起始码。 */
    private static final int SERVER_ERROR_STATUS = 500;

    /** 纳秒 → 毫秒的换算基数（计时用 {@link System#nanoTime()}，避免系统时钟跳变影响耗时）。 */
    private static final long NANOS_PER_MILLI = 1_000_000L;

    /** 响应尚未写出状态码时的假定值：网关默认以 200 应答。 */
    private static final int DEFAULT_STATUS = HttpStatus.OK.value();

    /** 字段缺失时的占位符（保持字段位置稳定，便于日志检索与解析）。 */
    private static final String ABSENT_FIELD = "-";

    /** 请求 URI 无法给出路径时的占位符。 */
    private static final String DEFAULT_PATH = "/";

    private final int order;

    private final String requestIdHeader;

    /**
     * @param properties       访问日志配置项（提供执行顺序）
     * @param requestIdHeader  请求 ID 头名，需与 {@link RequestIdGlobalFilter} 一致
     */
    public AccessLogGlobalFilter(AccessLogProperties properties, String requestIdHeader) {
        this.order = properties.getOrder();
        this.requestIdHeader = requestIdHeader;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        Instant startedAt = Instant.now();
        long startNanos = System.nanoTime();
        return chain.filter(exchange).doFinally(signal -> writeAccessLog(exchange, startedAt, startNanos, signal));
    }

    /**
     * 输出一行访问日志。
     *
     * @param exchange   当前交换（读响应状态码与请求行）
     * @param startedAt  请求进入过滤器的时刻（ISO-8601 记录用）
     * @param startNanos 请求进入过滤器的单调时钟读数（耗时用）
     * @param signal     链路终止信号（complete / error / cancel）
     */
    private void writeAccessLog(ServerWebExchange exchange, Instant startedAt, long startNanos, SignalType signal) {
        HttpStatusCode statusCode = exchange.getResponse().getStatusCode();
        int status = statusCode == null ? DEFAULT_STATUS : statusCode.value();
        long costMillis = (System.nanoTime() - startNanos) / NANOS_PER_MILLI;
        String time = DateTimeFormatter.ISO_INSTANT.format(startedAt);
        String method = methodName(exchange);
        String path = LogSanitizer.sanitize(rawPath(exchange));
        String requestId = requestIdField(exchange);

        if (status >= SERVER_ERROR_STATUS || signal == SignalType.ON_ERROR) {
            // 链路异常时状态码可能还停留在默认 200（响应体未写出）：只按状态码判级会把失败请求记成 INFO
            log.error("[ypbin-starter] 网关访问日志 time={} method={} path={} status={} cost={}ms requestId={}",
                time, method, path, status, costMillis, requestId);
        } else if (status >= CLIENT_ERROR_STATUS) {
            log.warn("[ypbin-starter] 网关访问日志 time={} method={} path={} status={} cost={}ms requestId={}",
                time, method, path, status, costMillis, requestId);
        } else {
            log.info("[ypbin-starter] 网关访问日志 time={} method={} path={} status={} cost={}ms requestId={}",
                time, method, path, status, costMillis, requestId);
        }
    }

    /**
     * 请求方法名。
     *
     * @param exchange 当前交换
     * @return 方法名；缺失时返回 {@value #ABSENT_FIELD}
     */
    private static String methodName(ServerWebExchange exchange) {
        HttpMethod method = exchange.getRequest().getMethod();
        return method == null ? ABSENT_FIELD : method.name();
    }

    /**
     * 请求 ID 字段。
     *
     * <p>缺失时写 {@value #ABSENT_FIELD}，<strong>不</strong>交给 {@link LogSanitizer}（它对 {@code null}
     * 返回字面量 {@code "null"}，会让日志里出现 {@code requestId=null} 这种「看起来有个叫 null 的 ID」的噪音）。</p>
     *
     * @param exchange 当前交换
     * @return 脱敏后的请求 ID；缺失或全空白时为 {@value #ABSENT_FIELD}
     */
    private String requestIdField(ServerWebExchange exchange) {
        String value = exchange.getRequest().getHeaders().getFirst(requestIdHeader);
        return value == null || value.isBlank() ? ABSENT_FIELD : LogSanitizer.sanitize(value);
    }

    /**
     * 请求原始路径（不含查询串；百分号编码保持原样，便于与客户端请求逐字比对）。
     *
     * @param exchange 当前交换
     * @return 原始路径；URI 为不透明形式（无路径）时返回 {@value #DEFAULT_PATH}
     */
    private static String rawPath(ServerWebExchange exchange) {
        URI uri = exchange.getRequest().getURI();
        String rawPath = uri.getRawPath();
        return rawPath == null || rawPath.isEmpty() ? DEFAULT_PATH : rawPath;
    }

    @Override
    public int getOrder() {
        return order;
    }
}
