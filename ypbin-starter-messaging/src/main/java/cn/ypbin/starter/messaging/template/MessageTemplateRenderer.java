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
package cn.ypbin.starter.messaging.template;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.util.Assert;

/**
 * 轻量消息模板渲染器。
 *
 * <p>支持在模板中使用 {@code {key}} 占位符，通过 {@link #render(String, Map)} 替换为对应值。
 * 未命中的占位符保留原样（不静默为空，便于排查问题）。</p>
 *
 * <p>提供 {@link #escape(Object)} 方法对值进行 HTML 转义，防止 XSS 注入（适用于发送 HTML 邮件/通知）。</p>
 *
 * <p><strong>非重量级模板引擎</strong>：不依赖 Thymeleaf/Freemarker，仅支持基础占位符替换，
 * 适合简单消息模板场景。</p>
 *
 * <p>使用示例：</p>
 * <pre>{@code
 * MessageTemplateRenderer renderer = new MessageTemplateRenderer();
 * String template = "Hello {name}, your code is {code}.";
 * Map<String, Object> params = Map.of("name", "World", "code", "123456");
 * String result = renderer.render(template, params);
 * // result: "Hello World, your code is 123456."
 *
 * // HTML 转义示例
 * String unsafeTemplate = "<p>Hello {name}</p>";
 * String escaped = renderer.render(unsafeTemplate, Map.of("name", renderer.escape("<script>alert(1)</script>")));
 * }</pre>
 *
 * @author wenbin
 * @since 2026-12-22
 */
public class MessageTemplateRenderer {

    private static final Pattern PLACEHOLDER_PATTERN = Pattern.compile("\\{([^}]+)}");

    /**
     * 渲染模板，将占位符替换为参数值。
     *
     * @param template 模板字符串，可能包含 {@code {key}} 占位符
     * @param params   参数映射，key 对应占位符名（不含花括号），value 为替换值
     * @return 渲染后的字符串；未命中的占位符保留原样
     */
    public String render(String template, @Nullable Map<String, Object> params) {
        // 模板可为空串（回调原样返回空文本），但 null 属调用方契约违约：fail-fast 而非静默当空串
        Assert.notNull(template, "template must not be null");
        if (params == null || params.isEmpty()) {
            return template;
        }

        Matcher matcher = PLACEHOLDER_PATTERN.matcher(template);
        StringBuilder result = new StringBuilder(template.length());
        int lastEnd = 0;

        while (matcher.find()) {
            String key = matcher.group(1);
            result.append(template, lastEnd, matcher.start());
            result.append(params.containsKey(key) ? params.get(key) : matcher.group());
            lastEnd = matcher.end();
        }
        result.append(template.substring(lastEnd));
        return result.toString();
    }

    /**
     * 对值进行 HTML 转义，防止 XSS 注入。
     *
     * <p>转义规则：</p>
     * <ul>
     *   <li>{@code &lt;}</li>
     *   <li>{@code &gt;}</li>
     *   <li>{@code &amp;}</li>
     *   <li>{@code &quot;}</li>
     *   <li>{@code &#x27;}</li>
     * </ul>
     *
     * @param value 原始值（可为 {@code null}）
     * @return HTML 转义后的字符串；null 入参返回 "null"
     */
    public String escape(@Nullable Object value) {
        if (value == null) {
            return "null";
        }
        String text = String.valueOf(value);
        StringBuilder escaped = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '<':
                    escaped.append("&lt;");
                    break;
                case '>':
                    escaped.append("&gt;");
                    break;
                case '&':
                    escaped.append("&amp;");
                    break;
                case '"':
                    escaped.append("&quot;");
                    break;
                case '\'':
                    escaped.append("&#x27;");
                    break;
                default:
                    escaped.append(c);
            }
        }
        return escaped.toString();
    }
}
