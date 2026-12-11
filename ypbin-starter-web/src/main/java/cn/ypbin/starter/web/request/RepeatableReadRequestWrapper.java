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

import cn.ypbin.starter.core.exception.BusinessException;
import cn.ypbin.starter.core.exception.GlobalErrorCode;
import cn.ypbin.starter.core.util.LogSanitizer;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URLDecoder;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 可重复读取请求体的包装器。
 *
 * <p>Servlet 的请求 InputStream 只能读一次。本包装器在构造时缓存请求体字节，使签名校验、
 * 日志采集、Controller 等多方都能各自完整读取，避免"body 被上游读走后下游读为空"。作为
 * 通用基础能力放在 web 模块，供 XSS、签名等下游复用（见 {@code RepeatableReadRequestFilter}）。</p>
 *
 * <p>缓存受字节上限约束（默认 {@link #DEFAULT_MAX_BODY_BYTES}，10MB，可配
 * {@code ypbin.web.repeatable-read.max-body-bytes}）：读取时只探测上限 +1 字节，未超限的请求
 * 全程不受影响；超限则记录 error 并抛 {@link BusinessException}（413 语义）拒绝继续读取，
 * 防止超大请求体被整段读入内存造成资源耗尽。</p>
 *
 * <p><b>请求参数（本次修复起由本类接管）：</b>Servlet 规范允许容器在读取过
 * {@link #getInputStream()} 之后放弃解析表单体（Tomcat 即如此：{@code parseParameters()} 检测到
 * {@code usingInputStream} 直接返回）。而本包装器构造期就必须把 body 读完，因此
 * {@code application/x-www-form-urlencoded} 请求的 {@code getParameter*} 曾整体读不到值
 * （表单提交的参数、以及同一请求的 query string 参数一起丢失；URL 带 query 时 Tomcat 会先解析
 * query 再跳过 body，故这两种参数是分别丢失的），且没有任何报错。
 * 现由本类从已缓存的 body 与 {@code getQueryString()} 自行解析并以内存视图接管
 * {@code getParameter*} 系列方法；容器已解析过参数时（{@code getParameterMap()} 非空）仍以容器结果
 * 为准，不重复解析。multipart 不缓存也不接管，仍交给容器。</p>
 *
 * @author wenbin
 * @since 2026-07-30
 */
public class RepeatableReadRequestWrapper extends HttpServletRequestWrapper {

    private static final Logger log = LoggerFactory.getLogger(RepeatableReadRequestWrapper.class);

    /** 可缓存请求体的默认最大字节数：10MB */
    public static final long DEFAULT_MAX_BODY_BYTES = 10L * 1024 * 1024;

    /** 表单编码类型（容器会据此解析 body 参数） */
    private static final String FORM_CONTENT_TYPE = "application/x-www-form-urlencoded";

    /** 表单体里的参数分隔符 */
    private static final String PARAM_SEPARATOR = "&";

    private final byte[] cachedBody;

    /**
     * 接管后的请求参数视图（query + 表单体），构造期一次性算好。
     *
     * <p>不可变快照：既不返回 {@code null}（本仓规范），也不让下游通过 {@code getParameterMap()}
     * 反改包装器状态。</p>
     */
    private final Map<String, String[]> parameters;

    /**
     * 以默认上限（{@link #DEFAULT_MAX_BODY_BYTES}）缓存请求体。
     *
     * @param request 原始请求
     * @throws IOException 读取请求体失败时抛出
     */
    public RepeatableReadRequestWrapper(HttpServletRequest request) throws IOException {
        this(request, DEFAULT_MAX_BODY_BYTES);
    }

    /**
     * 以指定上限缓存请求体。
     *
     * @param request      原始请求
     * @param maxBodyBytes 允许缓存的最大字节数（须为正数）；超限时拒绝读取并抛异常
     * @throws IOException 读取请求体失败时抛出
     */
    public RepeatableReadRequestWrapper(HttpServletRequest request, long maxBodyBytes) throws IOException {
        super(request);
        this.cachedBody = readBodyBounded(request, maxBodyBytes);
        this.parameters = resolveParameters(request, cachedBody);
    }

    private static byte[] readBodyBounded(HttpServletRequest request, long maxBodyBytes)
        throws IOException {
        if (maxBodyBytes <= 0) {
            throw new IllegalArgumentException("可重复读缓存上限必须为正数：" + maxBodyBytes);
        }
        ServletInputStream input = request.getInputStream();
        // 只多读 1 字节探测是否超限：未超限时行为与原 readAllBytes 完全一致，请求解析流程不受影响
        long probeLength = maxBodyBytes + 1L;
        byte[] body;
        if (probeLength > Integer.MAX_VALUE) {
            // 配置上限超过 int 表示范围时退化为全量读取（实际配置不会达到该值，此处仅为防御）
            body = input.readAllBytes();
        } else {
            body = input.readNBytes((int) probeLength);
        }
        if (body.length > maxBodyBytes) {
            log.error("[ypbin-starter] 请求体超过可重复读缓存上限（{} 字节），拒绝缓存并中止读取：{} {}",
                maxBodyBytes, LogSanitizer.sanitize(request.getMethod()),
                LogSanitizer.sanitize(request.getRequestURI()));
            throw new BusinessException(GlobalErrorCode.PAYLOAD_TOO_LARGE,
                "请求体超过可重复读缓存上限（" + maxBodyBytes + " 字节）");
        }
        return body;
    }

    /**
     * 生成请求参数视图。
     *
     * <p><b>表单请求以「自行解析」为唯一完整来源</b>：本包装器构造期已读走 {@code InputStream}，容器
     * 此后不会再解析 body（Tomcat 的 {@code parseParameters()} 先解析 query string、再检测
     * {@code usingInputStream} 跳过 body），所以容器的参数表对表单请求天生不完整。若改用「容器结果与
     * 自行解析的 query 是否一致」来判断要不要补 body，只要两边对 query 的解码有任何差异（非法转义、
     * 空参数名、容器参数上限截断），就会误判成「容器已解析」而把 body 整批丢掉——等于又退回到本类
     * 要修的缺陷。故直接对表单请求取「query + body」自解析结果，不依赖这类启发式。</p>
     *
     * <p><b>非表单请求</b>（JSON 等）body 不产生请求参数，容器解析出的 query 与自行解析同源，优先用
     * 容器结果以避免解码细节分叉。</p>
     *
     * <p><b>兜底：</b>若表单请求读到空 body 而容器已有参数（说明上游在包装前就解析过、body 已被消费），
     * 以容器结果为准，避免 body 那部分参数整批丢失。</p>
     *
     * @param request 原始请求
     * @param body    已缓存的请求体
     * @return 不可变的参数视图
     */
    private static Map<String, String[]> resolveParameters(HttpServletRequest request, byte[] body) {
        Charset charset = resolveCharset(request);
        Map<String, String[]> containerParameters = request.getParameterMap();
        if (!isFormUrlEncoded(request.getContentType())) {
            if (!containerParameters.isEmpty()) {
                return immutableCopy(containerParameters);
            }
            Map<String, List<String>> queryOnly = new LinkedHashMap<>();
            parseFormUrlEncoded(request.getQueryString(), charset, queryOnly);
            return toImmutable(queryOnly);
        }
        // 读到空 body 且容器已有参数 = 上游在包装前就解析过、body 已被消费：此时自解析只剩 query，
        // 直接退回容器结果，否则 body 那部分参数会整批丢失（判据必须是「body 为空」而不是「结果为空」，
        // 因为 query 有值时结果同样非空，会把丢失掩盖掉）
        if (body.length == 0 && !containerParameters.isEmpty()) {
            return immutableCopy(containerParameters);
        }
        Map<String, List<String>> merged = new LinkedHashMap<>();
        parseFormUrlEncoded(request.getQueryString(), charset, merged);
        parseFormUrlEncoded(new String(body, charset), charset, merged);
        return toImmutable(merged);
    }

    private static Map<String, String[]> toImmutable(Map<String, List<String>> source) {
        Map<String, String[]> result = new LinkedHashMap<>(source.size());
        source.forEach((name, values) -> result.put(name, values.toArray(new String[0])));
        return Collections.unmodifiableMap(result);
    }

    /** 按请求声明的字符集解码参数；未声明时按 UTF-8（Spring Boot 默认的表单编码）。 */
    private static Charset resolveCharset(HttpServletRequest request) {
        String encoding = request.getCharacterEncoding();
        if (encoding == null || encoding.isBlank()) {
            return StandardCharsets.UTF_8;
        }
        try {
            return Charset.forName(encoding);
        } catch (IllegalArgumentException ex) {
            log.warn("[ypbin-starter] 请求声明的字符集不可用，按 UTF-8 解析参数：encoding={}",
                LogSanitizer.sanitize(encoding), ex);
            return StandardCharsets.UTF_8;
        }
    }

    private static boolean isFormUrlEncoded(@Nullable String contentType) {
        return contentType != null && contentType.toLowerCase().startsWith(FORM_CONTENT_TYPE);
    }

    /**
     * 解析 {@code application/x-www-form-urlencoded} 文本并追加到参数表。
     *
     * @param raw     待解析文本（query string 或表单体），可为 {@code null}
     * @param charset 解码字符集
     * @param target  目标参数表（同名参数按出现顺序追加）
     */
    private static void parseFormUrlEncoded(@Nullable String raw, Charset charset, Map<String, List<String>> target) {
        if (raw == null || raw.isEmpty()) {
            return;
        }
        for (String pair : raw.split(PARAM_SEPARATOR)) {
            if (pair.isEmpty()) {
                continue;
            }
            int separator = pair.indexOf('=');
            String name = separator < 0 ? decode(pair, charset) : decode(pair.substring(0, separator), charset);
            if (name.isEmpty()) {
                continue;
            }
            String value = separator < 0 ? "" : decode(pair.substring(separator + 1), charset);
            target.computeIfAbsent(name, key -> new ArrayList<>()).add(value);
        }
    }

    /**
     * 解码单个参数名/值。
     *
     * <p>非法转义（如 {@code %zz}）保留原文并记 warn：容器对这类输入同样是宽松处理，此处直接抛异常
     * 会把整条请求打成 500，代价大于收益；但也不能静默跳过，否则排查不到参数为何"缺值"。</p>
     */
    private static String decode(String value, Charset charset) {
        try {
            return URLDecoder.decode(value, charset);
        } catch (IllegalArgumentException ex) {
            log.warn("[ypbin-starter] 请求参数包含非法转义，保留原文：value={}", LogSanitizer.sanitize(value), ex);
            return value;
        }
    }

    private static Map<String, String[]> immutableCopy(Map<String, String[]> source) {
        Map<String, String[]> copy = new LinkedHashMap<>(source.size());
        source.forEach((name, values) -> copy.put(name, values == null ? new String[0] : values.clone()));
        return Collections.unmodifiableMap(copy);
    }

    /**
     * 获取缓存的请求体字符串（UTF-8）。
     *
     * @return 请求体内容
     */
    public String getBodyAsString() {
        return new String(cachedBody, StandardCharsets.UTF_8);
    }

    /**
     * 获取缓存的请求体字节。
     *
     * @return 请求体字节数组
     */
    public byte[] getBodyAsBytes() {
        return cachedBody;
    }

    @Override
    public @Nullable String getParameter(String name) {
        String[] values = parameters.get(name);
        return values == null || values.length == 0 ? null : values[0];
    }

    @Override
    public String @Nullable [] getParameterValues(String name) {
        String[] values = parameters.get(name);
        return values == null ? null : values.clone();
    }

    @Override
    public Map<String, String[]> getParameterMap() {
        return parameters;
    }

    @Override
    public Enumeration<String> getParameterNames() {
        return Collections.enumeration(parameters.keySet());
    }

    @Override
    public ServletInputStream getInputStream() {
        ByteArrayInputStream bais = new ByteArrayInputStream(cachedBody);
        return new ServletInputStream() {
            @Override
            public boolean isFinished() {
                return bais.available() == 0;
            }

            @Override
            public boolean isReady() {
                return true;
            }

            @Override
            public void setReadListener(ReadListener readListener) {
                // 同步读取，无需异步监听
            }

            @Override
            public int read() {
                return bais.read();
            }
        };
    }

    @Override
    public BufferedReader getReader() {
        return new BufferedReader(new InputStreamReader(new ByteArrayInputStream(cachedBody), StandardCharsets.UTF_8));
    }
}
