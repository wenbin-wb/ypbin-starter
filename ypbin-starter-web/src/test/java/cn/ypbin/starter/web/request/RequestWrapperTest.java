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
package cn.ypbin.starter.web.request;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cn.ypbin.starter.core.exception.BusinessException;
import cn.ypbin.starter.core.exception.GlobalErrorCode;
import cn.ypbin.starter.web.xss.XssHttpServletRequestWrapper;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

/**
 * 请求包装类测试：重复读缓存与 XSS 参数清洗。
 *
 * @author wenbin
 * @since 2026-08-31
 */
class RequestWrapperTest {

    @Test
    void repeatableReadShouldCacheBodyAndAllowMultipleReads() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api");
        request.setContentType("application/json");
        request.setContent("{\"key\":\"value\"}".getBytes());

        RepeatableReadRequestWrapper wrapper = new RepeatableReadRequestWrapper(request);
        assertThat(wrapper.getBodyAsString()).isEqualTo("{\"key\":\"value\"}");
        assertThat(wrapper.getBodyAsString()).isEqualTo("{\"key\":\"value\"}");
        assertThat(wrapper.getBodyAsBytes()).hasSize(15);

        // 输入流可重复读
        BufferedReader reader = new BufferedReader(new InputStreamReader(wrapper.getInputStream()));
        assertThat(reader.readLine()).isEqualTo("{\"key\":\"value\"}");
        assertThat(wrapper.getInputStream().isFinished()).isFalse();
        assertThat(wrapper.getInputStream().isReady()).isTrue();
    }

    @Test
    void xssWrapperShouldCleanParametersAndHeaders() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api");
        request.addParameter("q", "<script>alert(1)</script>");
        request.addParameter("tags", new String[] {"<script>alert(1)</script>", "ok"});
        request.addHeader("X-Forwarded-For", "1.1.1.1 <script>alert(1)</script>");

        XssHttpServletRequestWrapper wrapper = new XssHttpServletRequestWrapper(request);
        assertThat(wrapper.getParameter("q")).doesNotContain("<script>");
        assertThat(wrapper.getParameterValues("tags")[0]).doesNotContain("<script>");
        assertThat(wrapper.getParameterValues("tags")[1]).isEqualTo("ok");
        assertThat(wrapper.getHeader("X-Forwarded-For")).doesNotContain("<script>");
        assertThat(wrapper.getParameterMap()).containsKey("q");
    }

    @Test
    void repeatableReadShouldHandleEmptyBody() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api");
        request.setContentType("application/json");
        request.setContent(new byte[0]);

        RepeatableReadRequestWrapper wrapper = new RepeatableReadRequestWrapper(request);
        assertThat(wrapper.getBodyAsString()).isEmpty();
    }

    @Test
    void repeatableReadShouldRejectBodyOverConfiguredLimit() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api");
        request.setContentType("application/json");
        request.setContent("{\"key\":\"value\"}".getBytes());

        // 超过缓存上限（5 字节）时拒绝读取并抛 413 语义业务异常
        assertThatThrownBy(() -> new RepeatableReadRequestWrapper(request, 5L))
            .isInstanceOf(BusinessException.class)
            .satisfies(ex -> assertThat(((BusinessException) ex).getCode())
                .isEqualTo(GlobalErrorCode.PAYLOAD_TOO_LARGE.getCode()));
    }

    @Test
    void repeatableReadShouldAcceptBodyWithinConfiguredLimit() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api");
        request.setContentType("application/json");
        request.setContent("ok".getBytes());

        RepeatableReadRequestWrapper wrapper = new RepeatableReadRequestWrapper(request, 16L);
        assertThat(wrapper.getBodyAsString()).isEqualTo("ok");
    }

    @Test
    void repeatableReadShouldRejectNonPositiveLimit() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api");
        request.setContent("ok".getBytes());

        assertThatThrownBy(() -> new RepeatableReadRequestWrapper(request, 0L))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void xssWrapperShouldCleanAllValuesOfRepeatedHeaders() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api");
        request.addHeader("Accept", "<script>alert(1)</script>application/json");
        request.addHeader("Accept", "text/plain<script>alert(2)</script>");

        XssHttpServletRequestWrapper wrapper = new XssHttpServletRequestWrapper(request);

        // 同一个头两种读法必须一致：getHeader 取第一个值，getHeaders 取全部值，两者都要清洗
        assertThat(wrapper.getHeader("Accept")).doesNotContain("<script>");
        assertThat(Collections.list(wrapper.getHeaders("Accept")))
            .as("getHeaders 不得绕过清洗")
            .isNotEmpty()
            .allSatisfy(value -> assertThat(value).doesNotContain("<script>"));
    }

    @Test
    void xssWrapperShouldReturnEmptyEnumerationForAbsentHeader() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api");

        XssHttpServletRequestWrapper wrapper = new XssHttpServletRequestWrapper(request);

        assertThat(Collections.list(wrapper.getHeaders("X-Absent"))).isEmpty();
    }

    @Test
    void xssWrapperShouldPreserveCleanValues() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api");
        request.addParameter("name", "张三");
        XssHttpServletRequestWrapper wrapper = new XssHttpServletRequestWrapper(request);
        assertThat(wrapper.getParameter("name")).isEqualTo("张三");
    }

    // ---------- 请求参数接管（本次修复）：容器在 InputStream 被读过后会放弃解析参数 ----------

    @Test
    void shouldExposeFormUrlEncodedBodyParameters() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api");
        request.setContentType("application/x-www-form-urlencoded");
        // 不调用 addParameter：模拟「容器还没解析、包装器先把流读走」的真实形态
        request.setContent("name=bob&age=18".getBytes(StandardCharsets.UTF_8));

        RepeatableReadRequestWrapper wrapper = new RepeatableReadRequestWrapper(request);

        assertThat(wrapper.getParameter("name")).isEqualTo("bob");
        assertThat(wrapper.getParameter("age")).isEqualTo("18");
        assertThat(Collections.list(wrapper.getParameterNames())).containsExactlyInAnyOrder("name", "age");
        // 请求体仍可重复读取（新逻辑不得把缓存吃掉）
        assertThat(wrapper.getBodyAsString()).isEqualTo("name=bob&age=18");
    }

    @Test
    void shouldExposeQueryStringParameters() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api");
        request.setQueryString("trace=abc&page=2");
        request.setContentType("application/json");
        request.setContent("{\"k\":1}".getBytes(StandardCharsets.UTF_8));

        RepeatableReadRequestWrapper wrapper = new RepeatableReadRequestWrapper(request);

        assertThat(wrapper.getParameter("trace")).isEqualTo("abc");
        assertThat(wrapper.getParameter("page")).isEqualTo("2");
    }

    @Test
    void shouldAppendBodyValuesToQueryValuesOfSameName() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api");
        request.setQueryString("tag=a");
        request.setContentType("application/x-www-form-urlencoded");
        request.setContent("tag=b".getBytes(StandardCharsets.UTF_8));

        RepeatableReadRequestWrapper wrapper = new RepeatableReadRequestWrapper(request);

        // 与 Servlet 语义一致：query 值在前、body 值在后，同名参数聚合而不是互相覆盖
        assertThat(wrapper.getParameterValues("tag")).containsExactly("a", "b");
        assertThat(wrapper.getParameter("tag")).isEqualTo("a");
    }

    @Test
    void shouldDecodeParametersWithDeclaredCharset() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api");
        request.setCharacterEncoding("GBK");
        request.setContentType("application/x-www-form-urlencoded");
        request.setContent("name=%D5%C5%C8%FD".getBytes(StandardCharsets.US_ASCII));

        RepeatableReadRequestWrapper wrapper = new RepeatableReadRequestWrapper(request);

        assertThat(wrapper.getParameter("name")).isEqualTo("张三");
    }

    @Test
    void shouldReturnNullOrEmptyForUnknownParameter() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api");
        request.setContentType("application/x-www-form-urlencoded");
        request.setContent("name=bob".getBytes(StandardCharsets.UTF_8));

        RepeatableReadRequestWrapper wrapper = new RepeatableReadRequestWrapper(request);

        // 本仓规范：查询类返回值不返回空集合以外的东西，单值查询按 Servlet 约定返回 null
        assertThat(wrapper.getParameter("absent")).isNull();
        assertThat(wrapper.getParameterValues("absent")).isNull();
        assertThat(wrapper.getParameterMap()).doesNotContainKey("absent");
    }

    @Test
    void shouldKeepRawValueWhenEscapeIsIllegal() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api");
        request.setContentType("application/x-www-form-urlencoded");
        request.setContent("name=%zz&ok=1".getBytes(StandardCharsets.US_ASCII));

        RepeatableReadRequestWrapper wrapper = new RepeatableReadRequestWrapper(request);

        // 非法转义保留原文并记 warn：不能把整条请求打成 500，也不能静默丢参数
        assertThat(wrapper.getParameter("name")).isEqualTo("%zz");
        assertThat(wrapper.getParameter("ok")).isEqualTo("1");
    }

    @Test
    void formParametersShouldBeCleanedByXssWrapper() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api");
        request.setContentType("application/x-www-form-urlencoded");
        request.setContent("q=%3Cscript%3Ealert(1)%3C/script%3E".getBytes(StandardCharsets.US_ASCII));

        // XSS 包装器在外层：它读 super（即本包装器）的参数，清洗必须对表单体参数同样生效
        XssHttpServletRequestWrapper wrapper =
            new XssHttpServletRequestWrapper(new RepeatableReadRequestWrapper(request));

        assertThat(wrapper.getParameter("q"))
            .as("表单体参数同样经过 XSS 清洗（script 标签及其内容都会被移除）")
            .isNotNull()
            .doesNotContain("<script>")
            .doesNotContain("</script>");
    }

    // ---------- 容器只解析了 query（真实 Tomcat 形态）：body 仍须补上 ----------

    @Test
    void shouldAppendBodyParametersWhenContainerParsedOnlyQuery() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api");
        request.setQueryString("q=query-value");
        // 复现真实 Tomcat：先解析 query string，再因 usingInputStream 跳过 body
        request.setContentType("application/x-www-form-urlencoded");
        request.addParameter("q", "query-value");
        request.setContent("name=alice&amount=3".getBytes(StandardCharsets.UTF_8));

        RepeatableReadRequestWrapper wrapper = new RepeatableReadRequestWrapper(request);

        assertThat(wrapper.getParameter("q")).isEqualTo("query-value");
        assertThat(wrapper.getParameter("name"))
            .as("容器只解析 query 时，表单体参数仍必须可读")
            .isEqualTo("alice");
        assertThat(wrapper.getParameter("amount")).isEqualTo("3");
        assertThat(Collections.list(wrapper.getParameterNames()))
            .containsExactlyInAnyOrder("q", "name", "amount");
    }

    @Test
    void shouldMergeSameNameAcrossQueryAndBodyWhenContainerParsedOnlyQuery() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api");
        request.setQueryString("dup=query");
        request.setContentType("application/x-www-form-urlencoded");
        request.addParameter("dup", "query");
        request.setContent("dup=body".getBytes(StandardCharsets.UTF_8));

        RepeatableReadRequestWrapper wrapper = new RepeatableReadRequestWrapper(request);

        assertThat(wrapper.getParameterValues("dup"))
            .as("同名参数按 query 在前、body 在后聚合")
            .containsExactly("query", "body");
    }

    @Test
    void shouldFallBackToContainerWhenBodyAlreadyConsumedUpstream() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api");
        request.setContentType("application/x-www-form-urlencoded");
        // 上游在包装前已解析过参数并把 body 读完：本包装器读到空 body，此时必须退回容器结果
        request.addParameter("name", "fromContainer");
        request.setContent(new byte[0]);

        RepeatableReadRequestWrapper wrapper = new RepeatableReadRequestWrapper(request);

        assertThat(wrapper.getParameterValues("name")).containsExactly("fromContainer");
    }

    @Test
    void shouldPreferContainerForNonFormRequest() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api");
        request.setContentType("application/json");
        // 非表单请求的 body 不产生参数，容器解析出的 query 与自行解析同源，直接沿用容器结果
        request.addParameter("trace", "abc");
        request.setContent("{\"k\":1}".getBytes(StandardCharsets.UTF_8));

        RepeatableReadRequestWrapper wrapper = new RepeatableReadRequestWrapper(request);

        assertThat(wrapper.getParameterValues("trace")).containsExactly("abc");
        assertThat(wrapper.getParameter("k")).isNull();
    }
}
