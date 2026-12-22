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
package cn.ypbin.starter.ai.chat;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;

/**
 * {@link DefaultAiChatService} 单元测试。
 *
 * @author wenbin
 * @since 2026-08-28
 */
class DefaultAiChatServiceTest {

    @Test
    void chat_throwsException_whenNoModelConfigured() {
        DefaultAiChatService chatService = new DefaultAiChatService(
                null, null, null, null, "Default System", false, 10000, null);

        assertThatThrownBy(() -> chatService.chat("conv-1", "你好"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("未配置可用的模型");
    }

    @Test
    void chatStream_throwsExceptionOnSubscribe_whenNoModelConfigured() {
        DefaultAiChatService chatService = new DefaultAiChatService(
                null, null, null, null, "Default System", false, 10000, null);

        // 资源创建延迟到订阅：调用时不抛，订阅时才失败（避免未订阅时创建客户端泄漏）
        Flux<String> flux = chatService.chatStream("conv-1", "你好");
        assertThatThrownBy(flux::blockLast)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("未配置可用的模型");
    }

    @Test
    void chatWithKnowledge_throwsExceptionOnSubscribe_whenNoModelConfigured() {
        DefaultAiChatService chatService = new DefaultAiChatService(
                null, null, null, null, "Default System", false, 10000, null);

        Flux<String> flux = chatService.chatWithKnowledge("conv-1", "你好", "kb-100");
        assertThatThrownBy(flux::blockLast)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("未配置可用的模型");
    }

    @Test
    void chatStreamShouldNotResolveClientUntilSubscribed() {
        AiModelConfigResolver resolver = mock(AiModelConfigResolver.class);
        DefaultAiChatService chatService = new DefaultAiChatService(
                null, null, null, resolver, "Default System", false, 10000, null);

        Flux<String> flux = chatService.chatStream("conv-1", "你好");

        verifyNoInteractions(resolver);
        assertThatThrownBy(flux::blockLast).isInstanceOf(IllegalStateException.class);
        verify(resolver).resolve();
    }

    @Test
    void chatWithSystemPromptShouldNotResolveClientUntilSubscribed() {
        AiModelConfigResolver resolver = mock(AiModelConfigResolver.class);
        DefaultAiChatService chatService = new DefaultAiChatService(
                null, null, null, resolver, "Default System", false, 10000, null);

        Flux<String> flux = chatService.chatWithSystemPrompt("conv-1", "sys", "你好");

        verifyNoInteractions(resolver);
    }
}
