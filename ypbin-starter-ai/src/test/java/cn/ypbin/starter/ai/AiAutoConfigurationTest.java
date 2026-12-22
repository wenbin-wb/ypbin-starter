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
package cn.ypbin.starter.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import cn.ypbin.starter.ai.autoconfigure.AiProperties;
import cn.ypbin.starter.ai.autoconfigure.chat.AiChatAutoConfiguration;
import cn.ypbin.starter.ai.autoconfigure.chat.AiStreamOptionsMissingIncludeUsageAutoConfiguration;
import cn.ypbin.starter.ai.autoconfigure.memory.AiMemoryAutoConfiguration;
import cn.ypbin.starter.ai.autoconfigure.rag.AiRagAutoConfiguration;
import cn.ypbin.starter.ai.autoconfigure.rag.AiVectorStoreAutoConfiguration;
import cn.ypbin.starter.ai.chat.AiChatService;
import cn.ypbin.starter.ai.rag.AiRagService;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/**
 * ypbin-starter-ai 自动配置验证测试。
 *
 * @author wenbin
 * @since 2026-08-15
 */
class AiAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(
            AiMemoryAutoConfiguration.class,
            AiChatAutoConfiguration.class,
            AiRagAutoConfiguration.class
        ));

    @Test
    void aiDisabledWhenPropertyFalse() {
        runner.withPropertyValues("ypbin.ai.enabled=false")
            .run(ctx -> assertThat(ctx).doesNotHaveBean(AiChatService.class));
    }

    @Test
    void chatDisabledWhenPropertyFalse() {
        runner.withPropertyValues("ypbin.ai.chat.enabled=false")
            .run(ctx -> assertThat(ctx).doesNotHaveBean(AiChatService.class));
    }

    @Test
    void ragNotLoadedWithoutVectorStore() {
        // 没有 VectorStore Bean 时，AiRagService 不应被装配
        runner.withPropertyValues("ypbin.ai.rag.enabled=true")
            .run(ctx -> assertThat(ctx).doesNotHaveBean(AiRagService.class));
    }

    /**
     * 伞开关必须覆盖 RAG：只关 {@code ypbin.ai.rag.enabled} 不够，{@code ypbin.ai.enabled=false}
     * 时即便显式开了 rag、容器里有 VectorStore，也不得装配（旧实现只覆盖 memory/tool）。
     */
    @Test
    void umbrellaDisabledAlsoBlocksRag() {
        runner.withPropertyValues("ypbin.ai.enabled=false", "ypbin.ai.rag.enabled=true")
            .withBean(VectorStore.class, () -> mock(VectorStore.class))
            .run(ctx -> assertThat(ctx).doesNotHaveBean(AiRagService.class));
    }

    /** 伞开关关闭时，向量库装配同样必须让位（vector-store 配置也吃同一把伞）。 */
    @Test
    void umbrellaDisabledAlsoBlocksVectorStore() {
        new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(AiVectorStoreAutoConfiguration.class))
            .withPropertyValues("ypbin.ai.enabled=false", "ypbin.ai.rag.enabled=true")
            .run(ctx -> {
                assertThat(ctx).hasNotFailed();
                assertThat(ctx).doesNotHaveBean(VectorStore.class);
            });
    }

    /**
     * 伞开关默认开启时，向量库装配确实会生效：缺扩展点 {@code AiEmbeddingConfigResolver} 时按
     * 明确错误失败，而不是静默不装配（后者会让「配了却没生效」无从察觉）。
     */
    @Test
    void vectorStoreAssemblyIsControlledByUmbrellaSwitch() {
        new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(AiVectorStoreAutoConfiguration.class))
            .withPropertyValues("ypbin.ai.rag.enabled=true")
            .run(ctx -> {
                assertThat(ctx).hasFailed();
                assertThat(ctx.getStartupFailure())
                    .hasStackTraceContaining("AiEmbeddingConfigResolver");
            });
    }

    /** 伞开关关闭时，连「stream-options 用量告警」这类无 ``@Bean`` 的 AI 配置也不应注册。 */
    @Test
    void umbrellaDisabledAlsoBlocksStreamOptionsAdvice() {
        new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(AiStreamOptionsMissingIncludeUsageAutoConfiguration.class))
            .withPropertyValues("ypbin.ai.enabled=false")
            .run(ctx -> {
                assertThat(ctx).hasNotFailed();
                assertThat(ctx).doesNotHaveBean(AiStreamOptionsMissingIncludeUsageAutoConfiguration.class);
            });
    }
    /** 伞开关开启（默认）时 {@code AiProperties} 必须绑定成 Bean（宿主能注入，不再是「配了却拿不到」）。 */
    @Test
    void aiPropertiesBoundWhenEnabled() {
        runner.run(ctx -> assertThat(ctx).hasSingleBean(AiProperties.class));
    }

    @Test
    void inMemoryChatMemoryLoadedByDefault() {
        runner.run(ctx -> {
            // ChatMemory 应在 Memory 配置中默认装配（InMemory）
            assertThat(ctx).hasSingleBean(ChatMemory.class);
            assertThat(ctx).hasSingleBean(AiChatService.class);
        });
    }

    /** 伞开关关闭时，AiToolAutoConfiguration 不应注册 ToolCallbackProvider。 */
    @Test
    void toolAutoConfigurationNotLoadedWhenAiEnabledFalse() {
        new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                AiMemoryAutoConfiguration.class,
                AiChatAutoConfiguration.class,
                AiRagAutoConfiguration.class,
                cn.ypbin.starter.ai.autoconfigure.tool.AiToolAutoConfiguration.class
            ))
            .withPropertyValues("ypbin.ai.enabled=false")
            .run(ctx -> {
                assertThat(ctx).hasNotFailed();
                assertThat(ctx).doesNotHaveBean("toolCallbackProvider");
            });
    }

    /** AiVectorStoreAutoConfiguration 单独导入时必须绑定 AiProperties（防止与其他 AI 配置隔离时属性不可用）。 */
    @Test
    void aiVectorStoreAutoConfigurationBindsAiProperties() {
        new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(AiVectorStoreAutoConfiguration.class))
            .withPropertyValues("ypbin.ai.rag.enabled=true")
            .run(ctx -> {
                // 因缺少 AiEmbeddingConfigResolver 失败，但错误须来自扩展点缺失而非 AiProperties 未绑定
                assertThat(ctx).hasFailed();
                assertThat(ctx.getStartupFailure()).hasStackTraceContaining("AiEmbeddingConfigResolver");
            });
    }
}
