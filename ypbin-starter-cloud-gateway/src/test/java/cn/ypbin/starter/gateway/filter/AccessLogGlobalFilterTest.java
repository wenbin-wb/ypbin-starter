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

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.time.Instant;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * {@link AccessLogGlobalFilter} 单元测试。
 *
 * <p>用 Logback {@link ListAppender} 抓取真实日志事件，断言「级别 + 字段」两侧：级别决定告警能否触发，
 * 字段决定日志能否被检索与串起链路，只断言其中一侧都等于没测。</p>
 *
 * @author wenbin
 * @since 2026-12-22
 */
class AccessLogGlobalFilterTest {

    /** 从日志正文里取时间字段，用于验证 ISO-8601 格式（不是「看起来像时间」）。 */
    private static final Pattern TIME_FIELD = Pattern.compile("time=(\\S+)");

    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

    private Logger logger;

    @BeforeEach
    void attachAppender() {
        logger = (Logger) LoggerFactory.getLogger(AccessLogGlobalFilter.class);
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void detachAppender() {
        logger.detachAppender(appender);
        appender.stop();
    }

    private static AccessLogGlobalFilter filter() {
        return new AccessLogGlobalFilter(new AccessLogProperties(), GatewayConstants.REQUEST_ID_HEADER);
    }

    @Test
    void shouldLogInfoWithAllFieldsForSuccessfulRequest() {
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/users"));

        filter().filter(exchange, e -> Mono.empty()).block();

        ILoggingEvent event = single();
        assertThat(event.getLevel()).isEqualTo(Level.INFO);
        String message = event.getFormattedMessage();
        assertThat(message).contains("method=GET").contains("path=/api/users").contains("status=200")
            .contains("requestId=-").contains("cost=");
        // 请求时间必须是可解析的 ISO-8601（含时区标记），而不是本地化格式
        assertThat(Instant.parse(timeField(message))).isNotNull();
    }

    @Test
    void shouldLogWarnForClientError() {
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/order"));
        exchange.getResponse().setStatusCode(HttpStatus.NOT_FOUND);

        filter().filter(exchange, e -> Mono.empty()).block();

        ILoggingEvent event = single();
        assertThat(event.getLevel()).isEqualTo(Level.WARN);
        assertThat(event.getFormattedMessage()).contains("status=404");
    }

    @Test
    void shouldLogErrorForServerError() {
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/order"));
        exchange.getResponse().setStatusCode(HttpStatus.SERVICE_UNAVAILABLE);

        filter().filter(exchange, e -> Mono.empty()).block();

        ILoggingEvent event = single();
        assertThat(event.getLevel()).isEqualTo(Level.ERROR);
        assertThat(event.getFormattedMessage()).contains("status=503");
    }

    /**
     * 链路异常（未写出响应体）时状态码仍是默认 200：只按状态码判级会把失败请求记成 INFO，
     * 正是「最该告警的请求最安静」的形态。
     */
    @Test
    void shouldLogErrorWhenChainFailsBeforeResponseIsWritten() {
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/broken"));

        filter().filter(exchange, e -> Mono.error(new IllegalStateException("downstream reset")))
            .onErrorResume(ex -> Mono.empty())
            .block();

        ILoggingEvent event = single();
        assertThat(event.getLevel()).isEqualTo(Level.ERROR);
        assertThat(event.getFormattedMessage()).contains("method=GET").contains("path=/api/broken");
    }

    @Test
    void shouldLogRequestIdWhenPresent() {
        MockServerWebExchange exchange = MockServerWebExchange.from(
            MockServerHttpRequest.get("/api/users").header(GatewayConstants.REQUEST_ID_HEADER, "req-42"));

        filter().filter(exchange, e -> Mono.empty()).block();

        assertThat(single().getFormattedMessage()).contains("requestId=req-42");
    }

    /** 路径来自客户端：超长必须截断，否则一条请求就能把日志撑爆（脱敏工具同时挡日志注入）。 */
    @Test
    void shouldSanitizeAndTruncateOverlongPath() {
        String longPath = "/api/" + "a".repeat(600);
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get(longPath));

        filter().filter(exchange, e -> Mono.empty()).block();

        String message = single().getFormattedMessage();
        assertThat(message).contains("...(truncated)");
        assertThat(message).doesNotContain("a".repeat(500));
    }

    /** 一次请求只记一行（重复记录会让 QPS 类统计翻倍，且淹没真实信号）。 */
    @Test
    void shouldLogExactlyOncePerRequest() {
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/users"));

        filter().filter(exchange, e -> Mono.empty()).block();

        assertThat(appender.list).hasSize(1);
    }

    @Test
    void shouldUseConfiguredOrder() {
        AccessLogProperties properties = new AccessLogProperties();

        assertThat(properties.getOrder())
            .as("默认顺序：排到接近末位，才能读到鉴权/限流/黑名单改写后的最终状态")
            .isEqualTo(Ordered.LOWEST_PRECEDENCE - 100);
        assertThat(new AccessLogGlobalFilter(properties, GatewayConstants.REQUEST_ID_HEADER).getOrder())
            .isEqualTo(Ordered.LOWEST_PRECEDENCE - 100);

        properties.setOrder(7);
        assertThat(new AccessLogGlobalFilter(properties, GatewayConstants.REQUEST_ID_HEADER).getOrder())
            .isEqualTo(7);
    }

    @Test
    void shouldBeEnabledByDefault() {
        assertThat(new AccessLogProperties().isEnabled())
            .as("字段默认值是配置元数据 defaultValue 的唯一来源，必须与 matchIfMissing 一致")
            .isTrue();
    }

    /** 断言只产生了一条日志并返回它（多于一条直接失败）。 */
    private ILoggingEvent single() {
        assertThat(appender.list).hasSize(1);
        return appender.list.get(0);
    }

    private static String timeField(String message) {
        Matcher matcher = TIME_FIELD.matcher(message);
        assertThat(matcher.find()).as("日志必须包含 time= 字段").isTrue();
        return matcher.group(1);
    }

    /** 测试常量集中处：请求 ID 头名与生产默认值同源。 */
    private static final class GatewayConstants {

        private static final String REQUEST_ID_HEADER = "X-Request-Id";

        private GatewayConstants() {
        }
    }
}
