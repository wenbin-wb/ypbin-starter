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
package cn.ypbin.starter.web.autoconfigure;

import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * HTTP 安全响应头配置项（issue #256）。
 *
 * <p>默认注入三条低风险、可无条件开启的基础头：</p>
 * <ul>
 *   <li>{@code X-Content-Type-Options: nosniff} —— 禁止浏览器按内容嗅探改判 Content-Type，
 *       阻断「上传图片被当作脚本执行」这一类 XSS 变体；</li>
 *   <li>{@code X-Frame-Options: SAMEORIGIN} —— 禁止第三方站点用 iframe 嵌入本站页面，降低点击劫持风险。
 *       选择 {@code SAMEORIGIN} 而不是 {@code DENY}：同源嵌入（如内嵌报表）仍可用；</li>
 *   <li>{@code Referrer-Policy: strict-origin-when-cross-origin} —— 跨源只带 origin、不带路径与查询串，
 *       避免 URL 里的敏感参数通过 Referer 泄露给第三方。</li>
 * </ul>
 *
 * <p><b>为什么不默认注入 CSP 或 HSTS</b>：这两条与具体部署强相关（CSP 需要梳理页面资源来源，
 * HSTS 需要全站 HTTPS 且不可轻易回退），默认开启极易把宿主站点打挂，故只提供可配置覆盖，
 * 由宿主按实际情况追加。</p>
 *
 * <p><b>配置形态</b>：{@link #headers} 为「头名 → 头值」映射，默认值即上述三条。覆盖某个头只写该键；
 * <strong>把值配成空字符串表示不注入该头</strong>（Spring 的 Map 绑定会把键并入默认映射，
 * 因此清空单个头无需重写整张表）。头名区分大小写，请保持 HTTP 规范的标准写法。</p>
 *
 * @author wenbin
 * @since 2026-12-22
 */
@ConfigurationProperties(prefix = SecurityHeadersProperties.PREFIX)
public class SecurityHeadersProperties {

    public static final String PREFIX = "ypbin.web.security-headers";

    /** {@code X-Content-Type-Options} 头名 */
    public static final String HEADER_CONTENT_TYPE_OPTIONS = "X-Content-Type-Options";

    /** {@code X-Frame-Options} 头名 */
    public static final String HEADER_FRAME_OPTIONS = "X-Frame-Options";

    /** {@code Referrer-Policy} 头名 */
    public static final String HEADER_REFERRER_POLICY = "Referrer-Policy";

    /** 默认 {@code X-Content-Type-Options} 取值 */
    public static final String DEFAULT_CONTENT_TYPE_OPTIONS = "nosniff";

    /** 默认 {@code X-Frame-Options} 取值 */
    public static final String DEFAULT_FRAME_OPTIONS = "SAMEORIGIN";

    /** 默认 {@code Referrer-Policy} 取值 */
    public static final String DEFAULT_REFERRER_POLICY = "strict-origin-when-cross-origin";

    /** 是否启用安全响应头过滤器，默认开启 */
    private boolean enabled = true;

    /** 头名 → 头值；值为空字符串表示不注入该头 */
    private Map<String, String> headers = defaultHeaders();

    /**
     * 构造默认头集合。
     *
     * <p>用可变 {@code LinkedHashMap} 而非 {@code Map.of}：Spring 绑定会把用户配置的键并入本实例，
     * 不可变映射会在绑定时抛 {@code UnsupportedOperationException}；顺序固定也便于测试与日志可读。</p>
     *
     * @return 默认可变头映射
     */
    public static Map<String, String> defaultHeaders() {
        Map<String, String> defaults = new LinkedHashMap<>(4);
        defaults.put(HEADER_CONTENT_TYPE_OPTIONS, DEFAULT_CONTENT_TYPE_OPTIONS);
        defaults.put(HEADER_FRAME_OPTIONS, DEFAULT_FRAME_OPTIONS);
        defaults.put(HEADER_REFERRER_POLICY, DEFAULT_REFERRER_POLICY);
        return defaults;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public Map<String, String> getHeaders() {
        return headers;
    }

    public void setHeaders(Map<String, String> headers) {
        this.headers = headers;
    }
}
