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

import cn.ypbin.starter.core.util.PathNormalizer;
import cn.ypbin.starter.web.util.WebRequestUtils;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import org.springframework.util.AntPathMatcher;
import org.springframework.util.PathMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * XSS 过滤器。
 *
 * <p>对进入的请求包装为 {@link XssHttpServletRequestWrapper}，使下游读取参数/请求头时自动清洗。
 * 命中排除路径的请求直接放行，不做包装。</p>
 *
 * <p><strong>范围：</strong>仅覆盖 Query/表单参数与请求头；请求体（含 JSON body）不在清洗范围，
 * 详见 {@link XssHttpServletRequestWrapper} 说明。</p>
 *
 * @author wenbin
 * @since 2026-07-30
 */
public class XssFilter extends OncePerRequestFilter {

    private final List<String> excludes;
    private final PathMatcher pathMatcher = new AntPathMatcher();

    public XssFilter(List<String> excludes) {
        this.excludes = excludes;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
        throws ServletException, IOException {
        if (isExcluded(request)) {
            chain.doFilter(request, response);
            return;
        }
        chain.doFilter(new XssHttpServletRequestWrapper(request), response);
    }

    private boolean isExcluded(HttpServletRequest request) {
        if (excludes == null || excludes.isEmpty()) {
            return false;
        }
        // 用剥离 context-path 后的路径匹配：否则设置了 server.servlet.context-path 时排除规则全部失配。
        // 先严格归一化：%61、矩阵参数、.. 与下游容器解码后的真实路由一致，才判定排除；畸形路径按不排除处理
        String normalized = PathNormalizer.normalizeStrict(WebRequestUtils.pathWithoutContext(request));
        if (normalized == null) {
            return false;
        }
        for (String pattern : excludes) {
            if (pathMatcher.match(pattern, normalized)) {
                return true;
            }
        }
        return false;
    }
}
