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
package cn.ypbin.starter.nacos.autoconfigure;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.util.StringUtils;

/**
 * 两个 Nacos {@code EnvironmentPostProcessor} 共用的读取/写入工具（issue #185）。
 *
 * <p>为什么需要拆分（见 {@link NacosEnvironmentPostProcessor} 与
 * {@link NacosLateEnvironmentPostProcessor}）：{@code spring.config.import} 与
 * {@code spring.profiles.default} 必须在 ConfigData 之前注入，而其余默认值注入得越晚越好——
 * 晚注入时 application.yml 已经加载，{@code addIfAbsent} 才能真正让 yml 覆盖默认值。</p>
 *
 * @author wenbin
 * @since 2026-12-11
 */
final class NacosEnvironmentDefaults {

    /** ypbin 侧配置前缀（与 {@link NacosProperties#PREFIX} 同值）。 */
    static final String PREFIX = NacosProperties.PREFIX;

    private NacosEnvironmentDefaults() {
    }

    /**
     * 读取 {@code ypbin.cloud.nacos.<key>} 布尔值。
     *
     * @param environment  环境
     * @param key          键（不含前缀）
     * @param defaultValue 缺省值
     * @return 取值
     */
    static Boolean getBoolean(ConfigurableEnvironment environment, String key, boolean defaultValue) {
        return environment.getProperty(PREFIX + "." + key, Boolean.class, defaultValue);
    }

    /**
     * 读取 {@code ypbin.cloud.nacos.<key>} 字符串。
     *
     * @param environment  环境
     * @param key          键（不含前缀）
     * @param defaultValue 缺省值
     * @return 取值
     */
    @Nullable
    static String getString(ConfigurableEnvironment environment, String key, @Nullable String defaultValue) {
        // 用「带类型」的重载（返回可空）再回落默认值：双参数 getProperty 的 defaultValue 声明为非空
        String value = environment.getProperty(PREFIX + "." + key, String.class);
        return value != null ? value : defaultValue;
    }

    /**
     * 当前激活的 profile（含 {@code spring.profiles.active} 中逗号分隔的部分）。
     *
     * @param environment 环境
     * @return 去重后的 profile 集合（保持顺序）
     */
    static Set<String> activeProfiles(ConfigurableEnvironment environment) {
        Set<String> profiles = new LinkedHashSet<>();
        for (String profile : environment.getActiveProfiles()) {
            if (StringUtils.hasText(profile)) {
                profiles.add(profile.trim());
            }
        }
        String configuredProfiles = environment.getProperty("spring.profiles.active");
        if (StringUtils.hasText(configuredProfiles)) {
            for (String part : configuredProfiles.split(",")) {
                if (StringUtils.hasText(part)) {
                    profiles.add(part.trim());
                }
            }
        }
        return profiles;
    }

    /**
     * 遍历字符串配置值中的每一段（逗号分隔），返回去空白后的非空项。
     *
     * @param value 配置值
     * @return 非空项列表
     */
    static List<String> splitTrimmed(@Nullable String value) {
        if (!StringUtils.hasText(value)) {
            return List.of();
        }
        return Arrays.stream(value.split(","))
            .map(String::trim)
            .filter(StringUtils::hasText)
            .toList();
    }

    /**
     * 仅当环境中不存在该键时写入默认值。
     *
     * @param environment 环境
     * @param defaults    待写入的默认值
     * @param key         键
     * @param value       值
     */
    static void addIfAbsent(ConfigurableEnvironment environment, Map<String, Object> defaults,
            String key, String value) {
        if (!environment.containsProperty(key)) {
            defaults.put(key, value);
        }
    }
}
