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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

/**
 * {@link NacosLateEnvironmentPostProcessor}（晚期阶段）单元测试。
 *
 * <p>issue #185 的核心验收：application.yml 里的同名配置必须**优先于**默认值——早期处理器做不到
 * （那时 yml 还没加载），晚期可以。</p>
 *
 * @author wenbin
 * @since 2026-12-11
 */
class NacosLateEnvironmentPostProcessorTest {

    private final NacosLateEnvironmentPostProcessor processor = new NacosLateEnvironmentPostProcessor();

    @Test
    @DisplayName("执行顺序晚于 ConfigData（否则 yml 覆盖不了默认值）")
    void orderShouldBeAfterConfigData() {
        assertThat(processor.getOrder()).isGreaterThan(ConfigDataEnvironmentPostProcessor.ORDER);
    }

    @Test
    @DisplayName("application.yml 中的同名配置优先于默认值（#185 核心）")
    void ymlValueShouldWinOverDefault() {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().addFirst(new MapPropertySource("application.yml", Map.of(
            "nacos.logging.default.config.enabled", "true",
            "management.info.process.enabled", "false"
        )));

        processor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty("nacos.logging.default.config.enabled")).isEqualTo("true");
        assertThat(environment.getProperty("management.info.process.enabled")).isEqualTo("false");
    }

    @Test
    @DisplayName("未配置时写入文档化的默认值")
    void shouldFillDefaultsWhenAbsent() {
        StandardEnvironment environment = new StandardEnvironment();

        processor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty("nacos.logging.default.config.enabled")).isEqualTo("false");
        assertThat(environment.getProperty("management.info.process.enabled")).isEqualTo("true");
        assertThat(environment.getProperty("spring.main.allow-bean-definition-overriding")).isEqualTo("false");
    }

    @Test
    @DisplayName("配置了应用信息时补 info.desc / info.version")
    void shouldAddApplicationInfoWhenConfigured() {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().addFirst(new MapPropertySource("test", Map.of(
            "ypbin.cloud.nacos.application-name", "order-service",
            "ypbin.cloud.nacos.application-description", "Order Service",
            "ypbin.cloud.nacos.service-version", "1.2.3"
        )));

        processor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty("spring.application.name")).isEqualTo("order-service");
        assertThat(environment.getProperty("info.desc")).isEqualTo("Order Service");
        assertThat(environment.getProperty("info.version")).isEqualTo("1.2.3");
    }

    @Test
    @DisplayName("同时激活多个预置环境时启动失败")
    void shouldRejectMultiplePresetProfiles() {
        StandardEnvironment environment = new StandardEnvironment();
        environment.setActiveProfiles("dev", "prod");

        assertThatThrownBy(() -> processor.postProcessEnvironment(environment, new SpringApplication()))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("只能同时激活 dev/test/prod 中的一个环境");
    }

    @Test
    @DisplayName("yml 中激活多个预置环境同样被拒绝（晚期能看到 yml）")
    void shouldRejectProfilesConfiguredInYml() {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().addFirst(new MapPropertySource("application.yml",
            Map.of("spring.profiles.active", "dev,prod")));

        assertThatThrownBy(() -> processor.postProcessEnvironment(environment, new SpringApplication()))
            .isInstanceOf(IllegalStateException.class);
    }
}
