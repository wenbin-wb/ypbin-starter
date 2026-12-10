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
package cn.ypbin.starter.excel.util;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * Sheet 名称分配器：清洗非法字符、截断到 Excel 上限、并保证同一工作簿内不重名。
 *
 * <p><b>为什么必须做</b>：sheet 名通常来自外部（导出标题、文件名、用户输入）。实测（POI 6.0.0 +
 * Fesod 2.1.0）三条行为如下，且都不会「提前」报错到调用方看得懂的位置：</p>
 * <ul>
 *   <li><b>非法字符</b>（{@code [ ] : * ? / \} 与控制字符）与首尾单引号：POI 抛
 *       {@code IllegalArgumentException}，一路冒泡到全局异常处理器就是 HTTP 500；</li>
 *   <li><b>超长</b>：Fesod 会静默截断到 31 字符——不报错，但两个前缀相同的长标题会被截成同一个名字；</li>
 *   <li><b>重名</b>：不报错，后一个 sheet 的数据被<b>并进前一个同名 sheet</b>（实测两个同名 sheet
 *       只产出一个，行被追加），属于静默的数据结构破坏。</li>
 * </ul>
 *
 * <p><b>处理策略</b>：非法字符与控制字符替换为 {@code _}（保留可读性），去掉首尾单引号（POI 拒绝），
 * 按<b>码点</b>截断到 31 字符（不劈开代理对，避免产生非法 UTF-16），空名给默认值，重名追加
 * {@code (2)}、{@code (3)}…… 后缀本身也受 31 字符上限约束。重名判定按大小写不敏感处理——Excel 认为
 * {@code Sheet} 与 {@code sheet} 是同一个名字。</p>
 *
 * @author wenbin
 * @since 2026-12-10
 */
final class SheetNameAllocator {

    /** Excel/POI 的 sheet 名长度上限（含重名后缀）。 */
    static final int MAX_SHEET_NAME_LENGTH = 31;

    /** 清洗后为空（空串、纯空白、全是单引号）时使用的默认名。 */
    static final String DEFAULT_SHEET_NAME = "Sheet";

    /** POI 视为非法的字符集合。 */
    private static final String ILLEGAL_CHARS = "[]:*?/\\";

    /** 非法字符的替换字符：可读且不再是非法字符。 */
    private static final char REPLACEMENT = '_';

    /** POI 拒绝 sheet 名以单引号开头或结尾。 */
    private static final char APOSTROPHE = '\'';

    /** 控制字符上界（不含）：POI 同样拒绝，且它们会让导出文件在表格软件里显示为方块。 */
    private static final int CONTROL_CHAR_LIMIT = 0x20;

    private static final String CONFLICT_SUFFIX_PREFIX = "(";

    private static final String CONFLICT_SUFFIX_SUFFIX = ")";

    /** 重名后缀起始序号。 */
    private static final int CONFLICT_SEQUENCE_START = 2;

    /** 已占用名称（小写形式，按 Excel 的大小写不敏感语义去重）。 */
    private final Set<String> usedNames = new HashSet<>();

    /**
     * 分配一个当前工作簿内唯一的合法 sheet 名。
     *
     * @param rawName 调用方传入的名称（可空）
     * @return 合法且唯一的 sheet 名（长度 1–31）
     */
    String allocate(@Nullable String rawName) {
        String base = sanitize(rawName);
        String candidate = base;
        int sequence = CONFLICT_SEQUENCE_START;
        while (!usedNames.add(keyOf(candidate))) {
            candidate = withConflictSuffix(base, sequence);
            sequence++;
        }
        return candidate;
    }

    /**
     * 清洗名称：非法字符替换、去首尾单引号、按码点截断、空名兜底。
     *
     * @param rawName 原始名称（可空）
     * @return 合法 sheet 名
     */
    static String sanitize(@Nullable String rawName) {
        if (rawName == null) {
            return DEFAULT_SHEET_NAME;
        }
        StringBuilder cleaned = new StringBuilder(rawName.length());
        for (int index = 0; index < rawName.length(); index++) {
            char ch = rawName.charAt(index);
            boolean illegal = ch < CONTROL_CHAR_LIMIT || ILLEGAL_CHARS.indexOf(ch) >= 0;
            cleaned.append(illegal ? REPLACEMENT : ch);
        }
        // 截断可能把「结尾的单引号」重新推到末尾，故去引号做两次
        String name = stripApostrophes(truncate(cleaned.toString()));
        name = stripApostrophes(name);
        if (name.isBlank()) {
            return DEFAULT_SHEET_NAME;
        }
        return name;
    }

    /**
     * 生成带序号的重名后缀名，并保证总长度不超过上限。
     *
     * @param base     清洗后的基础名
     * @param sequence 序号（从 2 开始）
     * @return 形如 {@code 名称(2)} 的唯一候选名
     */
    private static String withConflictSuffix(String base, int sequence) {
        String suffix = CONFLICT_SUFFIX_PREFIX + sequence + CONFLICT_SUFFIX_SUFFIX;
        int headLength = Math.max(MAX_SHEET_NAME_LENGTH - suffix.length(), 1);
        return stripApostrophes(truncate(base, headLength)) + suffix;
    }

    /**
     * 按码点截断到上限（不劈开代理对，否则会写出非法 UTF-16）。
     *
     * @param name 原始名
     * @return 截断后的名
     */
    private static String truncate(String name) {
        return truncate(name, MAX_SHEET_NAME_LENGTH);
    }

    private static String truncate(String name, int maxCodePoints) {
        if (name.codePointCount(0, name.length()) <= maxCodePoints) {
            return name;
        }
        return name.substring(0, name.offsetByCodePoints(0, maxCodePoints));
    }

    private static String stripApostrophes(String name) {
        int start = 0;
        int end = name.length();
        while (start < end && name.charAt(start) == APOSTROPHE) {
            start++;
        }
        while (end > start && name.charAt(end - 1) == APOSTROPHE) {
            end--;
        }
        return name.substring(start, end);
    }

    private static String keyOf(String name) {
        return name.toLowerCase(Locale.ROOT);
    }
}
