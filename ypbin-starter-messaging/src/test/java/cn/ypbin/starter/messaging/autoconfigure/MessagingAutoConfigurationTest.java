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
package cn.ypbin.starter.messaging.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;

import cn.ypbin.starter.messaging.template.MessageTemplateRenderer;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * {@link MessagingAutoConfiguration} 装配测试。
 *
 * @author wenbin
 * @since 2026-12-22
 */
class MessagingAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(MessagingAutoConfiguration.class));

    @Test
    void registersTemplateRendererByDefault() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(MessageTemplateRenderer.class);
            assertThat(context.getBean(MessageTemplateRenderer.class).render("{a}", java.util.Map.of("a", "b")))
                .isEqualTo("b");
        });
    }

    @Test
    void backsOffWhenHostDefinesOwnRenderer() {
        runner.withUserConfiguration(CustomRendererConfig.class).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(MessageTemplateRenderer.class))
                .as("宿主自定义实现必须胜出（@ConditionalOnMissingBean）")
                .isInstanceOf(CustomRenderer.class);
        });
    }

    /** 宿主自定义渲染器（内容无关紧要，只验证「谁被选中」）。 */
    static class CustomRenderer extends MessageTemplateRenderer {
    }

    @Configuration(proxyBeanMethods = false)
    static class CustomRendererConfig {
        @Bean
        MessageTemplateRenderer customRenderer() {
            return new CustomRenderer();
        }
    }
}
