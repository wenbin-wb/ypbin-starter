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
package cn.ypbin.starter.sentinel.handler;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.codec.HttpMessageWriter;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.http.server.reactive.MockServerHttpResponse;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.reactive.function.server.HandlerStrategies;
import org.springframework.web.reactive.function.server.ServerResponse;
import org.springframework.web.reactive.result.view.ViewResolver;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@link RBlockRequestHandler} 的响应断言（issue #225）。
 *
 * <p>要求：HTTP 200 + {@code application/json} + {@code R} 信封（与 Servlet 侧同口径），
 * 而不是 Sentinel 默认的 {@code 429 text/plain}。</p>
 *
 * @author wenbin
 * @since 2026-12-11
 */
class RBlockRequestHandlerTest {

    private static final ServerResponse.Context CONTEXT = new ServerResponse.Context() {
        @Override
        public List<HttpMessageWriter<?>> messageWriters() {
            return HandlerStrategies.withDefaults().messageWriters();
        }

        @Override
        public List<ViewResolver> viewResolvers() {
            return HandlerStrategies.withDefaults().viewResolvers();
        }
    };

    @Test
    @DisplayName("熔断响应为 HTTP 200 + application/json + R 信封")
    void shouldWriteEnvelopeInsteadOfPlain429() {
        RBlockRequestHandler handler = new RBlockRequestHandler(JsonMapper.builder().build(), "请求过于频繁，请稍后再试");
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/demo"));

        handler.handleRequest(exchange, new IllegalStateException("blocked")).block()
            .writeTo(exchange, CONTEXT).block();

        MockServerHttpResponse response = exchange.getResponse();
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_JSON);
        String body = response.getBodyAsString().block();
        assertThat(body).contains("\"code\":429").contains("请求过于频繁").contains("\"success\":false");
    }
}
