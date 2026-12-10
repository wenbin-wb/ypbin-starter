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

import cn.ypbin.starter.core.exception.GlobalErrorCode;
import cn.ypbin.starter.core.model.R;
import com.alibaba.csp.sentinel.adapter.gateway.sc.callback.BlockRequestHandler;
import java.nio.charset.StandardCharsets;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.server.ServerResponse;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/**
 * 网关（Reactive）被 Sentinel 限流/降级时的统一响应处理器。
 *
 * <p>Sentinel 默认 {@code BlockRequestHandler} 返回 {@code 429 text/plain}，违反
 * {@code CONTRACT.md §2.1}（所有错误响应必须是 {@code R<T>} 信封 + HTTP 200）；经 Feign/WebClient
 * 调用时对端解析失败并级联抛 {@code FeignException}（issue #225）。本类把它替换为与 Servlet 侧
 * {@link RBlockExceptionHandler} 同口径的 JSON。</p>
 *
 * <p><b>为什么直接写 DataBuffer 而不是 {@code bodyValue(R)}</b>：{@code bodyValue} 依赖容器里的
 * {@code HttpMessageWriter} 与宿主序列化配置，与 Servlet 侧「自备 {@link ObjectMapper}」的口径不一致；
 * 直接写字节可以保证两条路径的输出逐字节相同（同 code、同文案、同结构）。</p>
 *
 * @author wenbin
 * @since 2026-12-11
 */
public class RBlockRequestHandler implements BlockRequestHandler {

    /** 序列化兜底：容器序列化器不可用时使用的最小 JSON（与 {@link RBlockExceptionHandler} 同文）。 */
    private static final String FALLBACK_BODY =
        "{\"code\":" + GlobalErrorCode.TOO_MANY_REQUESTS.getCode() + ",\"message\":\"请求过于频繁，请稍后再试\",\"success\":false}";

    private final ObjectMapper objectMapper;

    private final String blockMessage;

    public RBlockRequestHandler(ObjectMapper objectMapper, String blockMessage) {
        this.objectMapper = objectMapper;
        this.blockMessage = blockMessage;
    }

    @Override
    public Mono<ServerResponse> handleRequest(ServerWebExchange exchange, Throwable t) {
        byte[] bytes = toJsonBytes();
        return ServerResponse.status(HttpStatus.OK)
            .contentType(MediaType.APPLICATION_JSON)
            .body((outputMessage, context) -> outputMessage.writeWith(Mono.just(buffer(exchange, bytes))));
    }

    private byte[] toJsonBytes() {
        R<Void> body = R.fail(GlobalErrorCode.TOO_MANY_REQUESTS.getCode(), blockMessage);
        try {
            return objectMapper.writeValueAsBytes(body);
        } catch (JacksonException e) {
            // 拒绝响应本身就是可观测性关键路径：序列化失败也必须返回合法 R 信封而不是 500
            return FALLBACK_BODY.getBytes(StandardCharsets.UTF_8);
        }
    }

    private static DataBuffer buffer(ServerWebExchange exchange, byte[] bytes) {
        return exchange.getResponse().bufferFactory().wrap(bytes);
    }
}
