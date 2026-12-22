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

import cn.ypbin.starter.web.autoconfigure.SecurityHeadersProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.core.Ordered;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * {@link SecurityHeadersFilter} 单元测试：默认头、覆盖、空值关闭与顺序约束。
 *
 * @author wenbin
 * @since 2026-12-22
 */
class SecurityHeadersFilterTest {

    @Test
    void shouldInjectDefaultHeaders() throws Exception {
        SecurityHeadersFilter filter = new SecurityHeadersFilter(SecurityHeadersProperties.defaultHeaders());
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(new MockHttpServletRequest("GET", "/api"), response, new MockFilterChain());

        assertThat(response.getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(response.getHeader("X-Frame-Options")).isEqualTo("SAMEORIGIN");
        assertThat(response.getHeader("Referrer-Policy")).isEqualTo("strict-origin-when-cross-origin");
    }

    @Test
    void shouldSkipHeaderWithBlankValue() throws Exception {
        // 空字符串 = 宿主显式关闭该头：不得写出 `X-Frame-Options:` 这种空头
        Map<String, String> headers = new LinkedHashMap<>(SecurityHeadersProperties.defaultHeaders());
        headers.put(SecurityHeadersProperties.HEADER_FRAME_OPTIONS, "");
        SecurityHeadersFilter filter = new SecurityHeadersFilter(headers);
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(new MockHttpServletRequest("GET", "/api"), response, new MockFilterChain());

        assertThat(response.getHeader("X-Frame-Options")).isNull();
        assertThat(response.getHeader("X-Content-Type-Options")).as("其余头不受影响").isEqualTo("nosniff");
    }

    @Test
    void shouldSkipHeaderWithNullValue() throws Exception {
        Map<String, String> headers = new LinkedHashMap<>(SecurityHeadersProperties.defaultHeaders());
        headers.put(SecurityHeadersProperties.HEADER_REFERRER_POLICY, null);
        SecurityHeadersFilter filter = new SecurityHeadersFilter(headers);
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(new MockHttpServletRequest("GET", "/api"), response, new MockFilterChain());

        assertThat(response.getHeader("Referrer-Policy")).isNull();
    }

    @Test
    void shouldApplyConfiguredOverrideValue() throws Exception {
        Map<String, String> headers = new LinkedHashMap<>(SecurityHeadersProperties.defaultHeaders());
        headers.put(SecurityHeadersProperties.HEADER_FRAME_OPTIONS, "DENY");
        headers.put("Content-Security-Policy", "default-src 'self'");
        SecurityHeadersFilter filter = new SecurityHeadersFilter(headers);
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(new MockHttpServletRequest("GET", "/api"), response, new MockFilterChain());

        assertThat(response.getHeader("X-Frame-Options")).isEqualTo("DENY");
        assertThat(response.getHeader("Content-Security-Policy")).isEqualTo("default-src 'self'");
    }

    @Test
    void shouldAllowDownstreamToOverrideHeader() throws Exception {
        // 业务方对单个响应有最终决定权：过滤器先写，下游后写即覆盖
        SecurityHeadersFilter filter = new SecurityHeadersFilter(SecurityHeadersProperties.defaultHeaders());
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = new MockFilterChain() {
            @Override
            public void doFilter(ServletRequest req, ServletResponse res) throws IOException {
                ((MockHttpServletResponse) res).setHeader("X-Frame-Options", "DENY");
            }
        };

        filter.doFilter(new MockHttpServletRequest("GET", "/api"), response, chain);

        assertThat(response.getHeader("X-Frame-Options")).isEqualTo("DENY");
    }

    @Test
    void orderShouldSitAfterSecurityAndXssButBeforeMvc() {
        // 顺序值越大越晚执行：必须在安全过滤器（HIGHEST_PRECEDENCE / +10）与 XSS（+100）之后，
        // 同时又远早于 MVC 与普通过滤器（0 起），否则错误响应拿不到安全头
        assertThat(SecurityHeadersFilter.ORDER).isGreaterThan(Ordered.HIGHEST_PRECEDENCE + 100);
        assertThat(SecurityHeadersFilter.ORDER).isLessThan(0);
    }
}
