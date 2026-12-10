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
package cn.ypbin.starter.security.internal;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * issue #194 验收：spring-webmvc 缺席时 {@link InternalTokenGuardAutoConfiguration} 不得抛
 * {@code NoClassDefFoundError}，且 WebMvc 语义整块跳过。
 *
 * @author wenbin
 * @since 2026-12-10
 */
class InternalTokenGuardWebMvcIsolationTest {

    private final WebApplicationContextRunner runner = new WebApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(InternalTokenGuardAutoConfiguration.class))
        .withPropertyValues(
            "ypbin.security.internal-token.guard-enabled=true",
            "ypbin.security.internal-token.token=test-internal-token");

    @Test
    @DisplayName("webmvc 缺席时 ENVELOPE 语义整块跳过，自动配置不失败")
    void shouldSkipWebMvcEnvelopeWhenWebMvcMissing() {
        runner.withClassLoader(new FilteredClassLoader(WebMvcConfigurer.class, HandlerInterceptor.class))
            .run(context -> {
                assertThat(context).as("缺 spring-webmvc 不得让自动配置失败").hasNotFailed();
                assertThat(context).doesNotHaveBean(InternalTokenGuardWebMvcConfigurer.class);
            });
    }

    @Test
    @DisplayName("公开 API 兼容方法仍可用（不注册 Bean，仅保留签名）")
    void compatMethodShouldStillWork() {
        InternalTokenProperties properties = new InternalTokenProperties();
        assertThat(new InternalTokenGuardAutoConfiguration()
            .internalTokenGuardWebMvcConfigurer(properties)).isNotNull();
    }

    @Test
    @DisplayName("webmvc 存在时 ENVELOPE 语义正常装配（回归）")
    void shouldRegisterWebMvcEnvelopeWhenWebMvcPresent() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(InternalTokenGuardWebMvcConfigurer.class);
        });
    }
}
