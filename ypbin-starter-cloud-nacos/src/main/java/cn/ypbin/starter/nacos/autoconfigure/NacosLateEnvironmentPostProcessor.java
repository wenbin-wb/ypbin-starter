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

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.util.StringUtils;

/**
 * Nacos 启动默认属性注入器（<b>晚期阶段</b>：ConfigData 之后，issue #185）。
 *
 * <p>与 {@link NacosEnvironmentPostProcessor} 的分工：早期只注入「ConfigData 必须先看到」的两项
 * （{@code spring.profiles.default}、{@code spring.config.import}），其余默认值在这里注入——此时
 * application.yml 已加载，{@code addIfAbsent} 才会真正让宿主配置生效，而不是被默认值抢先。</p>
 *
 * <p>这些默认值仍以最低优先级追加（{@code addLast}），不会覆盖命令行/环境变量/yml 的显式配置。</p>
 *
 * @author wenbin
 * @since 2026-12-11
 */
public class NacosLateEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

    private static final String PROPERTY_SOURCE_NAME = "ypbinNacosDefaultsLate";

    private static final String SPRING_APPLICATION_NAME = "spring.application.name";

    private static final List<String> PRESET_PROFILES = List.of("dev", "test", "prod");

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        if (environment.getPropertySources().contains(PROPERTY_SOURCE_NAME)) {
            return;
        }
        if (!NacosEnvironmentDefaults.getBoolean(environment, "enabled", true)) {
            return;
        }
        validatePresetProfiles(environment);

        Map<String, Object> defaults = new HashMap<>();
        addApplicationInfo(environment, defaults);
        NacosEnvironmentDefaults.addIfAbsent(environment, defaults, "nacos.logging.default.config.enabled",
            String.valueOf(NacosEnvironmentDefaults.getBoolean(environment, "logging-default-config-enabled", false)));
        NacosEnvironmentDefaults.addIfAbsent(environment, defaults, "management.info.process.enabled",
            String.valueOf(NacosEnvironmentDefaults.getBoolean(environment, "management-info-process-enabled", true)));
        NacosEnvironmentDefaults.addIfAbsent(environment, defaults, "spring.main.allow-bean-definition-overriding",
            String.valueOf(NacosEnvironmentDefaults.getBoolean(environment, "bean-definition-overriding-enabled", false)));

        if (!defaults.isEmpty()) {
            environment.getPropertySources().addLast(new MapPropertySource(PROPERTY_SOURCE_NAME, defaults));
        }
    }

    /**
     * 校验不能同时激活多个预置环境（fail-fast，避免按错 profile 启动）。
     *
     * <p>放在晚期是因为这一步依赖 {@code spring.profiles.active} 的最终取值（yml 里的设置也要算上）。</p>
     *
     * @param environment 环境
     */
    private void validatePresetProfiles(ConfigurableEnvironment environment) {
        if (!NacosEnvironmentDefaults.getBoolean(environment, "fail-on-multiple-preset-profiles", true)) {
            return;
        }
        Set<String> activeProfiles = NacosEnvironmentDefaults.activeProfiles(environment);
        List<String> matched = activeProfiles.stream()
            .filter(PRESET_PROFILES::contains)
            .toList();
        if (matched.size() > 1) {
            throw new IllegalStateException("只能同时激活 dev/test/prod 中的一个环境，当前为：" + matched);
        }
    }

    private void addApplicationInfo(ConfigurableEnvironment environment, Map<String, Object> defaults) {
        String applicationName = NacosEnvironmentDefaults.getString(environment, "application-name", null);
        if (StringUtils.hasText(applicationName)) {
            NacosEnvironmentDefaults.addIfAbsent(environment, defaults, SPRING_APPLICATION_NAME, applicationName.trim());
            NacosEnvironmentDefaults.addIfAbsent(environment, defaults, "info.desc", applicationName.trim());
        }
        String description = NacosEnvironmentDefaults.getString(environment, "application-description", null);
        if (StringUtils.hasText(description)) {
            NacosEnvironmentDefaults.addIfAbsent(environment, defaults, "info.desc", description.trim());
        }
        String serviceVersion = NacosEnvironmentDefaults.getString(environment, "service-version", null);
        if (StringUtils.hasText(serviceVersion)) {
            NacosEnvironmentDefaults.addIfAbsent(environment, defaults, "info.version", serviceVersion.trim());
        }
    }

    @Override
    public int getOrder() {
        // 必须晚于 ConfigData：application.yml 已加载，addIfAbsent 才能让宿主配置优先于默认值（issue #185）
        return ConfigDataEnvironmentPostProcessor.ORDER + 10;
    }
}
