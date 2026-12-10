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

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

/**
 * {@link NacosEnvironmentPostProcessor}（早期阶段）单元测试。
 *
 * <p>只覆盖「必须在 ConfigData 之前注入」的两项；其余默认值与 profile 校验见
 * {@link NacosLateEnvironmentPostProcessorTest}（issue #185 拆分）。</p>
 *
 * @author wenbin
 * @since 2026-07-31
 */
class NacosEnvironmentPostProcessorTest {

    private final NacosEnvironmentPostProcessor processor = new NacosEnvironmentPostProcessor();

    @Test
    @DisplayName("注入 spring.profiles.default 与 spring.config.import")
    void shouldAddConfigImportDefaults() {
        StandardEnvironment environment = new StandardEnvironment();

        processor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty("spring.profiles.default")).isEqualTo("dev");
        assertThat(environment.getProperty("spring.config.import"))
            .isEqualTo("optional:nacos:application.yaml,optional:nacos:application-dev.yaml");
        assertThat(environment.getProperty("spring.cloud.nacos.config.import-check.enabled")).isEqualTo("false");
    }

    @Test
    @DisplayName("早期阶段不注入其余默认值（它们属于晚期处理器）")
    void earlyPhaseShouldNotInjectLateDefaults() {
        StandardEnvironment environment = new StandardEnvironment();

        processor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty("nacos.logging.default.config.enabled")).isNull();
        assertThat(environment.getProperty("management.info.process.enabled")).isNull();
        assertThat(environment.getProperty("spring.main.allow-bean-definition-overriding")).isNull();
    }

    @Test
    @DisplayName("显式 spring.config.import 不被覆盖")
    void explicitImportShouldWin() {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().addFirst(new MapPropertySource("test",
            Map.of("spring.config.import", "optional:nacos:custom.yaml")));

        processor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty("spring.config.import")).isEqualTo("optional:nacos:custom.yaml");
    }

    @Test
    @DisplayName("use configured application name for import")
    void shouldUseConfiguredApplicationNameForNacosImport() {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().addFirst(new MapPropertySource("test", Map.of(
            "ypbin.cloud.nacos.application-name", "order-service",
            "spring.profiles.active", "prod"
        )));

        processor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty("spring.config.import"))
            .contains("optional:nacos:application.yaml")
            .contains("optional:nacos:application-prod.yaml")
            .contains("optional:nacos:order-service-prod.yaml");
    }

    @Test
    @DisplayName("enabled=false 时完全不注入")
    void shouldSkipWhenDisabled() {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().addFirst(new MapPropertySource("test",
            Map.of("ypbin.cloud.nacos.enabled", "false")));

        processor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty("spring.config.import")).isNull();
    }
}
