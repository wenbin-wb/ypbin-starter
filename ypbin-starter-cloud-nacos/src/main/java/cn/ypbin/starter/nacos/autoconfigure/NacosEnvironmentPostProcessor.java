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

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.util.StringUtils;

/**
 * Nacos 启动默认属性注入器（<b>早期阶段</b>：ConfigData 之前）。
 *
 * <p>只负责两件「必须在 application.yml 之前」的事：</p>
 * <ul>
 *     <li>{@code spring.profiles.default}：ConfigData 用它决定加载哪些 profile 文档；</li>
 *     <li>{@code spring.config.import}：ConfigData 必须看到它才会导入 Nacos 配置。</li>
 * </ul>
 *
 * <p>其余默认值（日志、管理端点、bean 覆盖、{@code info.*}）与 profile 合法性校验移到
 * {@link NacosLateEnvironmentPostProcessor}（ConfigData 之后）——早期阶段 application.yml 尚未加载，
 * 那时写默认值只能读到系统属性/环境变量，宿主在 yml 里配置的同名项会被这里的默认值「抢先」，
 * 表现为「配了也不生效」（issue #185）。</p>
 *
 * @author wenbin
 * @since 2026-07-31
 */
public class NacosEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

    private static final String PROPERTY_SOURCE_NAME = "ypbinNacosDefaults";

    private static final String SPRING_CONFIG_IMPORT = "spring.config.import";

    private static final String SPRING_APPLICATION_NAME = "spring.application.name";

    private static final String SPRING_PROFILES_DEFAULT = "spring.profiles.default";

    private static final String NACOS_IMPORT_CHECK = "spring.cloud.nacos.config.import-check.enabled";

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        if (environment.getPropertySources().contains(PROPERTY_SOURCE_NAME)) {
            return;
        }
        if (!NacosEnvironmentDefaults.getBoolean(environment, "enabled", true)) {
            return;
        }

        Map<String, Object> defaults = new HashMap<>();
        addDefaultProfile(environment, defaults);
        addNacosConfigImport(environment, defaults);
        if (!defaults.isEmpty()) {
            environment.getPropertySources().addLast(new MapPropertySource(PROPERTY_SOURCE_NAME, defaults));
        }
    }

    private void addDefaultProfile(ConfigurableEnvironment environment, Map<String, Object> defaults) {
        if (!NacosEnvironmentDefaults.getBoolean(environment, "default-profile-enabled", true)) {
            return;
        }
        if (NacosEnvironmentDefaults.activeProfiles(environment).isEmpty()
                && !environment.containsProperty(SPRING_PROFILES_DEFAULT)) {
            String defaultProfile = NacosEnvironmentDefaults.getString(environment, "default-profile", "dev");
            if (StringUtils.hasText(defaultProfile)) {
                defaults.put(SPRING_PROFILES_DEFAULT, defaultProfile.trim());
            }
        }
    }

    private void addNacosConfigImport(ConfigurableEnvironment environment, Map<String, Object> defaults) {
        if (!NacosEnvironmentDefaults.getBoolean(environment, "config-import-enabled", true)) {
            return;
        }
        if (!StringUtils.hasText(environment.getProperty(SPRING_CONFIG_IMPORT))) {
            String configuredImport = NacosEnvironmentDefaults.getString(environment, "config-import", null);
            defaults.put(SPRING_CONFIG_IMPORT, StringUtils.hasText(configuredImport)
                ? configuredImport.trim()
                : buildNacosConfigImport(environment));
        }
        NacosEnvironmentDefaults.addIfAbsent(environment, defaults, NACOS_IMPORT_CHECK,
            String.valueOf(NacosEnvironmentDefaults.getBoolean(environment, "config-import-check-enabled", false)));
    }

    private String buildNacosConfigImport(ConfigurableEnvironment environment) {
        String prefix = NacosEnvironmentDefaults.getString(environment, "config-prefix", "application");
        String extension = NacosEnvironmentDefaults.getString(environment, "config-file-extension", "yaml");
        String appName = environment.getProperty(SPRING_APPLICATION_NAME);
        if (!StringUtils.hasText(appName)) {
            appName = NacosEnvironmentDefaults.getString(environment, "application-name", null);
        }
        if (!StringUtils.hasText(prefix)) {
            prefix = "application";
        }
        if (!StringUtils.hasText(extension)) {
            extension = "yaml";
        }
        String profile = currentProfile(environment);
        List<String> imports = new ArrayList<>();
        imports.add(dataId(prefix.trim(), extension.trim()));
        if (StringUtils.hasText(profile)
                && NacosEnvironmentDefaults.getBoolean(environment, "include-profile-config", true)) {
            imports.add(dataId(prefix.trim() + "-" + profile.trim(), extension.trim()));
        }
        if (StringUtils.hasText(appName) && StringUtils.hasText(profile)
                && NacosEnvironmentDefaults.getBoolean(environment, "include-application-profile-config", true)) {
            imports.add(dataId(appName.trim() + "-" + profile.trim(), extension.trim()));
        }
        return String.join(",", imports);
    }

    @Nullable
    private String currentProfile(ConfigurableEnvironment environment) {
        Set<String> activeProfiles = NacosEnvironmentDefaults.activeProfiles(environment);
        if (!activeProfiles.isEmpty()) {
            return activeProfiles.iterator().next();
        }
        return NacosEnvironmentDefaults.getBoolean(environment, "default-profile-enabled", true)
            ? NacosEnvironmentDefaults.getString(environment, "default-profile", "dev")
            : null;
    }

    private String dataId(String name, String extension) {
        return "optional:nacos:" + name + "." + extension;
    }

    @Override
    public int getOrder() {
        // 必须早于 Spring Boot 的 ConfigDataEnvironmentPostProcessor，spring.config.import 默认值才会参与加载。
        return Ordered.HIGHEST_PRECEDENCE + 5;
    }
}
