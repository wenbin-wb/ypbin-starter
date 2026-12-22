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
package cn.ypbin.starter.core.util;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Deque;
import org.jspecify.annotations.Nullable;

/**
 * 请求路径归一化工具：解码、剥离矩阵参数、折叠反斜杠与重复分隔符、消解点段。
 *
 * <p>安全入口（管理端点守卫、验签跳过规则、XSS 排除规则等）必须使用
 * {@link #normalizeStrict(String)}：编码分隔符（{@code %2F} / {@code %5C}）、非法百分号编码
 * 一律视为不可信返回 {@code null}，调用方按 fail-closed 处理——否则原始路径与下游容器规范化后的
 * 真实路由不一致，可能被用来绕过白名单/排除规则。</p>
 *
 * @author wenbin
 * @since 2026-12-22
 */
public final class PathNormalizer {

    private static final String PATH_SEPARATOR = "/";

    private static final char MATRIX_PARAM_SEPARATOR = ';';

    private static final int MAX_DECODE_PASSES = 3;

    private PathNormalizer() {
    }

    /**
     * 宽松归一化：用于黑名单等「必须尽量命中」的匹配场景。
     *
     * <p>最多连续解码 {@value #MAX_DECODE_PASSES} 次（覆盖 {@code %252f} 双重编码），剥离矩阵参数、
     * 反斜杠折叠为斜杠、折叠重复斜杠并消解 {@code .} / {@code ..} 段。非法百分号编码按当前值继续归一化，
     * 不返回 {@code null}。</p>
     *
     * @param rawPath 原始路径（可为 {@code null}）
     * @return 归一化路径（以 {@code /} 开头）；{@code null} 输入返回空串
     */
    public static String normalize(@Nullable String rawPath) {
        if (rawPath == null) {
            return "";
        }
        String value = stripQuery(rawPath).trim();
        for (int pass = 0; pass < MAX_DECODE_PASSES; pass++) {
            String decoded = decode(value);
            if (decoded == null || decoded.equals(value)) {
                break;
            }
            value = decoded;
        }
        value = value.replace('\\', '/');
        Deque<String> segments = new ArrayDeque<>();
        for (String rawSegment : value.split(PATH_SEPARATOR, -1)) {
            int matrix = rawSegment.indexOf(MATRIX_PARAM_SEPARATOR);
            String segment = matrix >= 0 ? rawSegment.substring(0, matrix) : rawSegment;
            addSegment(segments, segment);
        }
        return join(segments);
    }

    /**
     * 严格归一化：安全白名单/排除规则匹配专用。
     *
     * <p>与 {@link #normalize(String)} 的归一化步骤相同，但额外拒绝：非法百分号编码、解码后（任意
     * 一轮）含 {@code /} 或 {@code \} 的编码分隔符。返回 {@code null} 表示路径不可信，调用方必须按
     * fail-closed 处理（例如不得命中放行/排除规则，按受保护路径拒绝）。</p>
     *
     * @param rawPath 原始路径（可为 {@code null}）
     * @return 归一化路径；不可信时为 {@code null}
     */
    @Nullable
    public static String normalizeStrict(@Nullable String rawPath) {
        if (rawPath == null) {
            return null;
        }
        String value = stripQuery(rawPath);
        Deque<String> segments = new ArrayDeque<>();
        for (String rawSegment : value.split("[/\\\\]", -1)) {
            String decoded = decodeSegmentStrict(rawSegment);
            if (decoded == null) {
                return null;
            }
            int matrix = decoded.indexOf(MATRIX_PARAM_SEPARATOR);
            String segment = matrix >= 0 ? decoded.substring(0, matrix) : decoded;
            addSegment(segments, segment);
        }
        return join(segments);
    }

    private static @Nullable String decodeSegmentStrict(String rawSegment) {
        String current = rawSegment;
        for (int pass = 0; pass < MAX_DECODE_PASSES; pass++) {
            String decoded = decode(current);
            if (decoded == null) {
                // 第一轮即非法编码 => 不可信；后续轮失败说明前面解码出了字面 %（如 %25），按字面值接受
                return pass == 0 ? null : current;
            }
            if (decoded.indexOf(PATH_SEPARATOR) >= 0 || decoded.indexOf('\\') >= 0) {
                return null;
            }
            if (decoded.equals(current)) {
                return decoded;
            }
            current = decoded;
        }
        return current;
    }

    private static @Nullable String decode(String value) {
        try {
            // '+' 在路径里是字面量而不是空格：先转义再交给 URLDecoder，避免把合法路径改坏
            return URLDecoder.decode(value.replace("+", "%2B"), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private static String stripQuery(String rawPath) {
        int query = rawPath.indexOf('?');
        return query >= 0 ? rawPath.substring(0, query) : rawPath;
    }

    private static void addSegment(Deque<String> segments, String segment) {
        if (segment.isEmpty() || ".".equals(segment)) {
            return;
        }
        if ("..".equals(segment)) {
            if (!segments.isEmpty()) {
                segments.removeLast();
            }
            return;
        }
        segments.addLast(segment);
    }

    private static String join(Deque<String> segments) {
        return segments.isEmpty() ? PATH_SEPARATOR : PATH_SEPARATOR + String.join(PATH_SEPARATOR, segments);
    }
}
