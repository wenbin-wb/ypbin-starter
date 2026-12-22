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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import jakarta.servlet.ServletException;
import java.io.IOException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * {@link RequestIdMdcFilter} 单元测试：取值、校验兜底、MDC 生命周期与响应头回写。
 *
 * @author wenbin
 * @since 2026-12-22
 */
class RequestIdMdcFilterTest {

    private static final String HEADER = "X-Request-Id";

    private static final String MDC_KEY = "requestId";

    @AfterEach
    void clearMdc() {
        // 用例之间不得互相污染：MDC 是 ThreadLocal，测试线程会被复用
        MDC.clear();
    }

    @Test
    void shouldReuseLegalHeaderValueEverywhere() throws Exception {
        RequestIdMdcFilter filter = new RequestIdMdcFilter(HEADER, MDC_KEY);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/orders");
        request.addHeader(HEADER, "req-123");
        MockHttpServletResponse response = new MockHttpServletResponse();
        String[] observed = new String[1];
        MockFilterChain chain = new MockFilterChain() {
            @Override
            public void doFilter(jakarta.servlet.ServletRequest req, jakarta.servlet.ServletResponse res)
                throws IOException, ServletException {
                observed[0] = MDC.get(MDC_KEY);
                super.doFilter(req, res);
            }
        };

        filter.doFilter(request, response, chain);

        assertThat(observed[0]).as("链路 ID 必须在进入下游前写入 MDC").isEqualTo("req-123");
        assertThat(response.getHeader(HEADER)).as("必须回写响应头，客户端才能带入后续调用").isEqualTo("req-123");
        assertThat(MDC.get(MDC_KEY)).as("请求结束后必须清理，否则线程池复用会串号").isNull();
    }

    @Test
    void shouldGenerateRequestIdWhenHeaderMissing() throws Exception {
        RequestIdMdcFilter filter = new RequestIdMdcFilter(HEADER, MDC_KEY);
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(new MockHttpServletRequest("GET", "/api"), response, new MockFilterChain());

        assertThat(response.getHeader(HEADER)).as("缺失头时必须生成 32 位无连字符 ID")
            .hasSize(32).doesNotContain("-");
    }

    @Test
    void shouldReplaceUntrustedHeaderValue() throws Exception {
        // CRLF 可用于伪造日志行（日志注入），必须被校验挡掉并替换为新生成的 ID
        RequestIdMdcFilter filter = new RequestIdMdcFilter(HEADER, MDC_KEY);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api");
        request.addHeader(HEADER, "abc\r\nfake-log-line");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, new MockFilterChain());

        assertThat(response.getHeader(HEADER)).hasSize(32);
    }

    @Test
    void shouldHonorCustomHeaderNameAndMdcKey() throws Exception {
        RequestIdMdcFilter filter = new RequestIdMdcFilter("X-Trace-Id", "traceId");
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api");
        request.addHeader("X-Trace-Id", "trace-9");
        MockHttpServletResponse response = new MockHttpServletResponse();
        String[] observed = new String[1];
        MockFilterChain chain = new MockFilterChain() {
            @Override
            public void doFilter(jakarta.servlet.ServletRequest req, jakarta.servlet.ServletResponse res)
                throws IOException, ServletException {
                observed[0] = MDC.get("traceId");
                super.doFilter(req, res);
            }
        };

        filter.doFilter(request, response, chain);

        assertThat(observed[0]).isEqualTo("trace-9");
        assertThat(response.getHeader("X-Trace-Id")).isEqualTo("trace-9");
        assertThat(MDC.get("traceId")).isNull();
    }

    @Test
    void shouldRestorePreExistingMdcInsteadOfClearingIt() throws Exception {
        // 上游过滤器/框架可能已写入同名键：清理时必须恢复原值，不能把别人的上下文抹掉
        MDC.put(MDC_KEY, "outer");
        RequestIdMdcFilter filter = new RequestIdMdcFilter(HEADER, MDC_KEY);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api");
        request.addHeader(HEADER, "inner");

        filter.doFilter(request, new MockHttpServletResponse(), new MockFilterChain());

        assertThat(MDC.get(MDC_KEY)).isEqualTo("outer");
    }

    @Test
    void shouldClearMdcEvenWhenChainThrows() {
        RequestIdMdcFilter filter = new RequestIdMdcFilter(HEADER, MDC_KEY);
        MockFilterChain chain = new MockFilterChain() {
            @Override
            public void doFilter(jakarta.servlet.ServletRequest req, jakarta.servlet.ServletResponse res) {
                throw new IllegalStateException("boom");
            }
        };

        assertThatThrownBy(() -> filter.doFilter(new MockHttpServletRequest("GET", "/api"),
            new MockHttpServletResponse(), chain))
            .isInstanceOf(IllegalStateException.class);

        assertThat(MDC.get(MDC_KEY)).as("异常路径也必须清理 MDC（finally）").isNull();
    }
}
