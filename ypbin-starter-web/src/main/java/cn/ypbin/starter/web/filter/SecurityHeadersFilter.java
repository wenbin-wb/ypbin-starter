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

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * HTTP 安全响应头过滤器（issue #256）。
 *
 * <p>为所有响应注入一组安全头（默认 {@code X-Content-Type-Options: nosniff}、
 * {@code X-Frame-Options: SAMEORIGIN}、{@code Referrer-Policy: strict-origin-when-cross-origin}），
 * 由 {@code ypbin.web.security-headers.headers} 覆盖或禁用单个头。这些头本身不改动业务数据，
 * 只影响浏览器如何处理响应，属于「默认开启也几乎无副作用」的一类加固。</p>
 *
 * <p><b>为什么在 {@code doFilter} 之前写头</b>：一旦下游提交响应（写 body 后 flush），
 * {@code setHeader} 会被容器忽略；必须在下游执行前写入。若下游显式设置了同名头，
 * 后写入生效即覆盖本过滤器——这是期望行为，业务方对单个响应有最终决定权。</p>
 *
 * <p><b>执行顺序</b>：{@link #ORDER} 低于本仓的安全过滤器与 XSS 清洗（更晚执行），
 * 同时又远早于 MVC，具体取值理由见常量说明。</p>
 *
 * @author wenbin
 * @since 2026-12-22
 */
@Order(SecurityHeadersFilter.ORDER)
public class SecurityHeadersFilter extends OncePerRequestFilter {

    /**
     * 过滤器顺序：排在本仓安全过滤器之后（「低于」= 更晚执行），但仍早于 Web 容器与 MVC 的常规过滤器。
     *
     * <p>本仓安全链路的顺序都收敛在 {@link Ordered#HIGHEST_PRECEDENCE} 附近：
     * 身份头 {@code HIGHEST_PRECEDENCE}、内部令牌与管理端点守卫 {@code HIGHEST_PRECEDENCE + 10}、
     * XSS 清洗 {@code HIGHEST_PRECEDENCE + 100}。取 {@code + 300} 即「安全判定与清洗都跑完之后」
     * 再统一加固响应头，同时相对 {@code 0} 仍是极早执行，绝大多数响应（含异常处理器写出的错误响应）
     * 都能被覆盖。</p>
     *
     * <p>顺序值比较的是数值：{@code HIGHEST_PRECEDENCE + 300} 比 {@code + 100} 大，
     * 所以它在 XSS 之后执行——不要在只看「加了 300 看起来更靠前」的直觉下改回更小的值。</p>
     */
    public static final int ORDER = Ordered.HIGHEST_PRECEDENCE + 300;

    private final Map<String, String> headers;

    /**
     * 创建过滤器。
     *
     * @param headers 头名 → 头值；值为 {@code null}/空白时不注入该头
     */
    public SecurityHeadersFilter(Map<String, String> headers) {
        // 用不可修改的 LinkedHashMap 而不是 Map.copyOf：后者拒绝 null 值，
        // 而「宿主把某个头配成 null」应当等价于关闭该头，不能在启动期直接 NPE
        this.headers = Collections.unmodifiableMap(new LinkedHashMap<>(headers));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
        throws ServletException, IOException {
        for (Map.Entry<String, String> entry : headers.entrySet()) {
            String value = entry.getValue();
            // 空白值视为「宿主明确关闭该头」：不写空头，避免响应里出现无意义的 `X-Frame-Options:`
            if (value != null && !value.isBlank()) {
                response.setHeader(entry.getKey(), value);
            }
        }
        filterChain.doFilter(request, response);
    }
}
