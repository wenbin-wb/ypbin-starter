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
package cn.ypbin.starter.storage.strategy;

import cn.ypbin.starter.storage.exception.StorageException;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * 本地存储的上传扩展名策略。
 *
 * <p><b>为什么需要它</b>：本地存储常把根目录直接映射成静态资源目录（Nginx / Tomcat 的 docBase）。
 * 若允许任意后缀落盘，攻击者上传 {@code .jsp} / {@code .php} / {@code .sh} 后即可通过 HTTP 直接
 * 访问或触发执行，等于把「文件上传」变成「远程代码执行」。后缀校验必须是存储策略自身的不变量，
 * 不能依赖业务方记得写处理器——{@link cn.ypbin.starter.storage.processor.FileProcessor} 链是可选的，
 * 漏配即无校验。</p>
 *
 * <p><b>两种模式</b>：</p>
 * <ol>
 *   <li><b>白名单模式</b>（{@code allowed-extensions} 非空）：只放行列出的扩展名，大小写不敏感，
 *       无扩展名的文件同样拒绝。白名单<b>优先</b>于黑名单，用于「明确只允许 pdf/png」这类场景。</li>
 *   <li><b>黑名单模式</b>（默认）：拒绝 {@link #DEFAULT_BLOCKED_EXTENSIONS} 内置集合，并<b>追加</b>
 *       {@code blocked-extensions} 配置项。追加语义保证宿主无法通过配置「减掉」内置项，
 *       要放行内置项只能走白名单模式显式列出。</li>
 * </ol>
 *
 * <p><b>只看最后一段扩展名</b>：{@code shell.jsp.jpg} 的最后一段是 {@code jpg}，策略会放行——
 * 这与 Web 容器的行为一致（容器只按最后一段后缀决定是否解析执行），且默认文件名处理器会把
 * 文件名替换成 UUID，原始名称只保留扩展名。不能替代「存储目录不可执行」这一部署要求。</p>
 *
 * @author wenbin
 * @since 2026-12-10
 */
final class FileExtensionPolicy {

    /**
     * 内置拒绝集合：可执行文件、脚本，以及会被常见 Web 容器直接解析/加载的后缀。
     *
     * <p>不含图片、文档、音视频等业务常见类型，避免默认配置误伤正常上传。</p>
     */
    private static final Set<String> DEFAULT_BLOCKED_EXTENSIONS = Set.of(
        // 服务端脚本：Web 容器可直接解析执行
        "jsp", "jspx", "jspf", "jsw", "jsv", "php", "php3", "php4", "php5", "php7", "phtml", "pht",
        "asp", "aspx", "ascx", "ashx", "asmx", "cer", "cgi", "pl", "py", "pyc", "rb",
        // Shell / 批处理
        "sh", "bash", "zsh", "csh", "ksh", "bat", "cmd", "com", "ps1", "psm1", "vbs", "vbe",
        "wsf", "wsh", "hta", "scr", "pif",
        // 可执行与可加载二进制
        "exe", "dll", "so", "class", "jar", "war", "ear", "msi",
        // 服务器配置注入（Apache / Nginx 会读取）
        "htaccess", "htpasswd");

    /** 扩展名分隔符（点）。 */
    private static final char EXTENSION_SEPARATOR = '.';

    /** Windows 路径分隔符：按分隔符截断再取后缀，避免 {@code shell.php\.jpg} 在 Windows 上绕过校验。 */
    private static final char WINDOWS_SEPARATOR = '\\';

    /** 配置值里允许出现的前导点（{@code .jsp} 与 {@code jsp} 等价）。 */
    private static final char LEADING_DOT = '.';

    /** 白名单为空时使用黑名单模式的判定依据。 */
    private final Set<String> allowedExtensions;

    /** 生效的拒绝集合：内置集合 + 配置追加项。 */
    private final Set<String> blockedExtensions;

    /**
     * 按配置构造策略。
     *
     * @param allowedExtensions 白名单配置（可空；为空表示黑名单模式）
     * @param blockedExtensions 追加的黑名单配置（可空）
     */
    FileExtensionPolicy(@Nullable Collection<String> allowedExtensions, @Nullable Collection<String> blockedExtensions) {
        this.allowedExtensions = normalize(allowedExtensions);
        Set<String> blocked = new LinkedHashSet<>(DEFAULT_BLOCKED_EXTENSIONS);
        blocked.addAll(normalize(blockedExtensions));
        this.blockedExtensions = Set.copyOf(blocked);
    }

    /**
     * 校验待上传路径的扩展名，不通过即抛出 {@link StorageException}。
     *
     * @param relativePath 存储相对路径（目录前缀 + 文件名）
     */
    void verify(String relativePath) {
        String extension = extensionOf(relativePath);
        if (!allowedExtensions.isEmpty()) {
            if (!allowedExtensions.contains(extension)) {
                throw new StorageException(extension.isEmpty()
                    ? "禁止上传无扩展名的文件（当前仅允许：" + allowedExtensions + "）"
                    : "文件扩展名 " + extension + " 不在允许列表内（当前仅允许：" + allowedExtensions + "）");
            }
            return;
        }
        if (blockedExtensions.contains(extension)) {
            throw new StorageException("禁止上传可执行或脚本类型文件（." + extension + "）");
        }
    }

    /**
     * 取最后一段扩展名：小写、不含点；无扩展名返回空串。
     *
     * @param relativePath 存储相对路径
     * @return 扩展名（小写、不含点），无扩展名时为空串
     */
    static String extensionOf(String relativePath) {
        // 先去掉末尾的点：Windows 会把 "x.jsp." 规范化成 "x.jsp"，不先剥离就能绕过黑名单
        int end = relativePath.length();
        while (end > 0 && relativePath.charAt(end - 1) == EXTENSION_SEPARATOR) {
            end--;
        }
        String candidate = relativePath.substring(0, end);
        int separatorIndex = Math.max(candidate.lastIndexOf('/'), candidate.lastIndexOf(WINDOWS_SEPARATOR));
        int dotIndex = candidate.lastIndexOf(EXTENSION_SEPARATOR);
        if (dotIndex <= separatorIndex) {
            return "";
        }
        return candidate.substring(dotIndex + 1).toLowerCase(Locale.ROOT);
    }

    /**
     * 归一化配置值：去空白、小写、去掉前导点，忽略空项。
     *
     * @param raw 原始配置
     * @return 归一化后的扩展名集合（非 null）
     */
    private static Set<String> normalize(@Nullable Collection<String> raw) {
        Set<String> normalized = new LinkedHashSet<>();
        if (raw == null) {
            return normalized;
        }
        for (String value : raw) {
            if (value == null) {
                continue;
            }
            String extension = value.trim().toLowerCase(Locale.ROOT);
            while (!extension.isEmpty() && extension.charAt(0) == LEADING_DOT) {
                extension = extension.substring(1);
            }
            if (!extension.isEmpty()) {
                normalized.add(extension);
            }
        }
        return normalized;
    }
}
