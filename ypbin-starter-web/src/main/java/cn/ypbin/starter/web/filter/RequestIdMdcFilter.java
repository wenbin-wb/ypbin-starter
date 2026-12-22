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
package cn.ypbin.starter.web.filter;

import cn.ypbin.starter.core.util.RequestIdUtils;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.jspecify.annotations.Nullable;
import org.slf4j.MDC;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 单体 Web 请求链路 ID 与 MDC 关联过滤器（issue #256）。
 *
 * <p>从请求头读取链路 ID（默认 {@code X-Request-Id}），缺失或不合法时生成新值；写入 SLF4J MDC，
 * 使同一请求的所有日志行携带该 ID，便于日志检索与跨服务串联；同时把最终采用的 ID 回写到响应头，
 * 让客户端/网关能把它带进后续调用链。</p>
 *
 * <p><b>可信性</b>：请求头是客户端可控输入，直接写 MDC 等于把日志注入能力（CRLF 伪造日志行、
 * ANSI 转义、超长值污染）交给调用方。故一律经
 * {@link RequestIdUtils#sanitizeOrGenerate(String)} 校验长度与字符集，非法值静默替换为新生成的 ID。</p>
 *
 * <p><b>MDC 清理</b>：请求结束后必须移除本过滤器写入的键，否则 Servlet 线程池复用会把上一个请求的
 * ID 带到下一个请求。清理放在 {@code finally}，即使下游抛异常也执行；若进入本过滤器前该键已有值
 * （如上游过滤器/测试预置），清理时恢复原值而不是无条件清空——避免破坏他人的上下文。</p>
 *
 * <p><b>与 {@code ypbin-starter-cloud-observability} 的关系</b>：该模块（L3 微服务可观测性）提供了
 * 职责相同的过滤器。web 模块（L1）不得依赖 L3，因此两边只靠 Bean 名协调：
 * {@code WebAutoConfiguration} 中的注册 Bean 以 {@code @ConditionalOnMissingBean} 对
 * {@code requestIdMdcFilter} / {@code requestIdMdcFilterRegistration} 两个名字让位，
 * 引入 cloud-observability 时由它接管，不会重复注册。</p>
 *
 * @author wenbin
 * @since 2026-12-22
 */
public class RequestIdMdcFilter extends OncePerRequestFilter {

    private final String headerName;

    private final String mdcKey;

    /**
     * 创建过滤器。
     *
     * @param headerName 请求/响应头名称
     * @param mdcKey     写入 MDC 的键名
     */
    public RequestIdMdcFilter(String headerName, String mdcKey) {
        this.headerName = headerName;
        this.mdcKey = mdcKey;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
        throws ServletException, IOException {
        String requestId = RequestIdUtils.sanitizeOrGenerate(request.getHeader(headerName));
        String previous = MDC.get(mdcKey);
        MDC.put(mdcKey, requestId);
        // 回写响应头在 doFilter 之前：下游一旦提交响应，setHeader 会被容器忽略
        response.setHeader(headerName, requestId);
        try {
            filterChain.doFilter(request, response);
        } finally {
            restore(previous);
        }
    }

    /**
     * 恢复 MDC：进入本过滤器前无值则移除，有值则还原，避免污染线程池中的后续请求。
     *
     * @param previous 进入本过滤器前的 MDC 值（可为 {@code null}）
     */
    private void restore(@Nullable String previous) {
        if (previous == null) {
            MDC.remove(mdcKey);
        } else {
            MDC.put(mdcKey, previous);
        }
    }
}
