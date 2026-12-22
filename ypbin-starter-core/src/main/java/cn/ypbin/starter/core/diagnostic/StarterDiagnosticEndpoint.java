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
package cn.ypbin.starter.core.diagnostic;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.TreeSet;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringBootVersion;
import org.springframework.boot.actuate.endpoint.annotation.Endpoint;
import org.springframework.boot.actuate.endpoint.annotation.ReadOperation;
import org.springframework.boot.autoconfigure.condition.ConditionEvaluationReport;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.util.ClassUtils;

/**
 * ypbin-starter 自诊断与装配自省 Actuator 端点。
 *
 * <p>通过 {@code /actuator/ypbin} 端点输出当前应用中激活的 Starter 列表、
 * 运行基线版本与关键基础设施装配状态，方便排查组件加载情况。</p>
 *
 * @author wenbin
 * @since 2026-08-28
 */
@Endpoint(id = "ypbin")
public class StarterDiagnosticEndpoint {

    private static final Logger log = LoggerFactory.getLogger(StarterDiagnosticEndpoint.class);

    private static final String AUTO_CONFIGURATION_IMPORTS =
            "META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports";

    /** 打包时由 Maven 资源过滤填充版本号（见 ypbin-starter-core/pom.xml）。 */
    private static final String VERSION_RESOURCE = "META-INF/ypbin-starter.properties";

    private final ApplicationContext applicationContext;

    public StarterDiagnosticEndpoint(ApplicationContext applicationContext) {
        this.applicationContext = applicationContext;
    }

    /**
     * 读取 starter 诊断全景信息。
     *
     * @return 诊断数据 Map
     */
    @ReadOperation
    public Map<String, Object> diagnosticInfo() {
        Map<String, Object> info = new LinkedHashMap<>();
        info.put("framework", "ypbin-starter");
        info.put("version", resolveStarterVersion());
        info.put("javaVersion", System.getProperty("java.version"));
        info.put("springBootVersion", SpringBootVersion.getVersion());

        List<String> declaredConfigs = resolveDeclaredAutoConfigurations();
        List<String> activeConfigs = resolveActiveAutoConfigurations();
        info.put("declaredAutoConfigurations", declaredConfigs);
        info.put("declaredConfigurationCount", declaredConfigs.size());
        info.put("activeAutoConfigurations", activeConfigs);
        info.put("activeConfigurationCount", activeConfigs.size());
        info.put("features", probeFeatures());

        return info;
    }

    /**
     * 解析 starter 自身版本。
     *
     * <p>取值顺序：① jar 清单的 {@code Implementation-Version}；② 打包时填充的
     * {@code META-INF/ypbin-starter.properties}；③ 都没有时返回 {@code unknown}。
     * <b>绝不回落到硬编码版本号</b>——曾经的常量 {@code 1.4.0} 会让端点对外自报一个与制品无关的
     * 历史版本（发布制品通常没有 {@code Implementation-Version}，等于恒错）。</p>
     *
     * @return 版本号或 {@code unknown}
     */
    private String resolveStarterVersion() {
        Package pkg = StarterDiagnosticEndpoint.class.getPackage();
        if (pkg != null && pkg.getImplementationVersion() != null) {
            return pkg.getImplementationVersion();
        }
        String fromResource = readVersionResource();
        return fromResource != null ? fromResource : "unknown";
    }

    @Nullable
    private String readVersionResource() {
        Properties properties = new Properties();
        try (InputStream input = StarterDiagnosticEndpoint.class.getClassLoader()
                .getResourceAsStream(VERSION_RESOURCE)) {
            if (input == null) {
                return null;
            }
            properties.load(input);
            String version = properties.getProperty("version");
            // 未经过资源过滤时值为 "${project.version}" 字面量，不能当作版本对外暴露
            if (version == null || version.isBlank() || version.startsWith("${")) {
                return null;
            }
            return version;
        } catch (IOException e) {
            log.warn("[ypbin-starter] 读取 {} 失败，版本按 unknown 处理", VERSION_RESOURCE, e);
            return null;
        }
    }

    /**
     * 扫描 classpath 中声明的 starter 自动配置（仅代表「声明」，不代表条件匹配已激活）。
     */
    private List<String> resolveDeclaredAutoConfigurations() {
        TreeSet<String> configs = new TreeSet<>();
        try {
            ClassLoader classLoader = applicationContext != null ? applicationContext.getClassLoader() : null;
            if (classLoader == null) {
                classLoader = ClassUtils.getDefaultClassLoader();
            }
            if (classLoader != null) {
                Enumeration<URL> urls = classLoader.getResources(AUTO_CONFIGURATION_IMPORTS);
                while (urls.hasMoreElements()) {
                    URL url = urls.nextElement();
                    try (BufferedReader reader = new BufferedReader(
                            new InputStreamReader(url.openStream(), StandardCharsets.UTF_8))) {
                        String line;
                        while ((line = reader.readLine()) != null) {
                            line = line.trim();
                            if (!line.isEmpty() && !line.startsWith("#") && line.startsWith("cn.ypbin.starter")) {
                                configs.add(line);
                            }
                        }
                    }
                }
            }
        } catch (Exception e) {
            log.warn("[ypbin-starter] 扫描 AutoConfiguration.imports 失败，declared 列表可能不完整", e);
        }
        return new ArrayList<>(configs);
    }

    /**
     * 从 Boot 的 {@link ConditionEvaluationReport} 读取条件全匹配的真正 active 自动配置
     * （与 {@link StarterStartupSummary} 同口径；classpath 声明但被条件禁用的不计入）。
     */
    private List<String> resolveActiveAutoConfigurations() {
        try {
            if (applicationContext instanceof ConfigurableApplicationContext configurable) {
                ConditionEvaluationReport report = ConditionEvaluationReport.find(configurable.getBeanFactory());
                if (report != null) {
                    return new ArrayList<>(StarterStartupSummary.positiveAutoConfigurations(report));
                }
            }
        } catch (RuntimeException e) {
            log.warn("[ypbin-starter] 读取 ConditionEvaluationReport 失败，activeAutoConfigurations 按空处理", e);
        }
        return new ArrayList<>();
    }

    private Map<String, Object> probeFeatures() {
        Map<String, Object> features = new LinkedHashMap<>();
        features.put("security", isPresent("cn.dev33.satoken.SaManager"));
        features.put("ai", isPresent("org.springframework.ai.chat.client.ChatClient"));
        features.put("excel", isPresent("org.apache.fesod.sheet.FesodSheet"));
        features.put("redis", isPresent("org.springframework.data.redis.core.RedisTemplate"));
        features.put("mybatisPlus", isPresent("com.baomidou.mybatisplus.core.MybatisConfiguration"));
        features.put("tenant", isPresent("cn.ypbin.starter.tenant.core.TenantContext"));
        features.put("gateway", isPresent("org.springframework.cloud.gateway.config.GatewayAutoConfiguration"));
        features.put("license", isPresent("cn.ypbin.starter.license.annotation.LicenseCheck"));
        return Collections.unmodifiableMap(features);
    }

    private boolean isPresent(String className) {
        ClassLoader cl = applicationContext != null ? applicationContext.getClassLoader() : ClassUtils.getDefaultClassLoader();
        return ClassUtils.isPresent(className, cl);
    }
}
