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
package cn.ypbin.starter.tenant.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;

import cn.ypbin.starter.tenant.core.TenantThreadLocalAccessor;
import io.micrometer.context.ThreadLocalAccessor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/**
 * issue #196 验收：{@code context-propagation} 缺席时自动配置不得抛 NoClassDefFoundError。
 *
 * @author wenbin
 * @since 2026-12-10
 */
class TenantContextPropagationIsolationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(TenantAutoConfiguration.class))
        .withPropertyValues("ypbin.tenant.enabled=true");

    @Test
    @DisplayName("ThreadLocalAccessor 缺席时整块跳过，上下文仍正常装配")
    void shouldSkipContextPropagationWhenMicrometerMissing() {
        runner.withClassLoader(new FilteredClassLoader(ThreadLocalAccessor.class))
            .run(context -> {
                assertThat(context).as("缺 context-propagation 不得让自动配置失败").hasNotFailed();
                assertThat(context).doesNotHaveBean(TenantThreadLocalAccessor.class);
            });
    }

    @Test
    @DisplayName("公开 API 兼容方法仍可用（注册到全局 ContextRegistry）")
    void compatMethodShouldStillWork() {
        assertThat(new TenantAutoConfiguration().tenantThreadLocalAccessor()).isNotNull();
    }

    @Test
    @DisplayName("ThreadLocalAccessor 存在时正常装配（回归）")
    void shouldRegisterAccessorWhenMicrometerPresent() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(TenantThreadLocalAccessor.class);
        });
    }
}
