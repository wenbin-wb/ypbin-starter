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
package cn.ypbin.starter.web.xss;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * XSS 请求包装器。
 *
 * <p>对请求参数（Query / 表单）与请求头逐一调用 {@link XssCleaner#clean}：按危险片段黑名单
 * <strong>删除</strong>{@code <script>}、{@code javascript:}、事件属性等内容（并非整体 HTML 转义）。
 * 未覆盖的方法（如 {@code getInputStream}/{@code getReader}）保持透传。</p>
 *
 * <p><strong>范围边界：JSON 请求体不在本过滤器清洗范围。</strong>本包装器不读取/改写请求体；
 * Jackson 反序列化层也未接入字符串清洗器——JSON body 中的脚本内容会原样进入业务层。需要清洗
 * JSON 字符串字段时，请接入自定义的 Jackson {@code String} 反序列化清洗器（本模块当前未内置），
 * 或由业务层对字段做白名单校验。</p>
 *
 * @author wenbin
 * @since 2026-07-30
 */
public class XssHttpServletRequestWrapper extends HttpServletRequestWrapper {

    public XssHttpServletRequestWrapper(HttpServletRequest request) {
        super(request);
    }

    @Override
    @Nullable
    public String getParameter(String name) {
        return XssCleaner.clean(super.getParameter(name));
    }

    @Override
    public String @Nullable [] getParameterValues(String name) {
        String[] values = super.getParameterValues(name);
        if (values == null) {
            return null;
        }
        String[] cleaned = new String[values.length];
        for (int i = 0; i < values.length; i++) {
            cleaned[i] = XssCleaner.clean(values[i]);
        }
        return cleaned;
    }

    @Override
    public Map<String, String[]> getParameterMap() {
        Map<String, String[]> origin = super.getParameterMap();
        Map<String, String[]> cleaned = new LinkedHashMap<>(origin.size());
        origin.forEach((key, values) -> {
            String[] cleanValues = new String[values.length];
            for (int i = 0; i < values.length; i++) {
                cleanValues[i] = XssCleaner.clean(values[i]);
            }
            cleaned.put(key, cleanValues);
        });
        return cleaned;
    }

    @Override
    @Nullable
    public String getHeader(String name) {
        return XssCleaner.clean(super.getHeader(name));
    }

    /**
     * 同名单头多值读取（如 {@code Accept}、{@code Cookie}）。
     *
     * <p>Servlet 允许同名头出现多次，{@code getHeader} 只返回第一个值、{@code getHeaders} 才能拿到
     * 全部。此前只重写了 {@code getHeader}，用 {@code getHeaders} 或 {@code getHeaderNames} 枚举读取
     * 的下游代码拿到的是<strong>未清洗</strong>的原始值——同一个头两种读法结果不同，防护是否生效
     * 取决于调用方用了哪个 API。</p>
     *
     * @param name 请求头名
     * @return 逐值清洗后的枚举；容器返回 {@code null} 时返回空枚举（不返回 {@code null}）
     */
    @Override
    public Enumeration<String> getHeaders(String name) {
        Enumeration<String> values = super.getHeaders(name);
        if (values == null) {
            return Collections.emptyEnumeration();
        }
        List<String> cleaned = new ArrayList<>();
        while (values.hasMoreElements()) {
            cleaned.add(XssCleaner.clean(values.nextElement()));
        }
        return Collections.enumeration(cleaned);
    }
}
