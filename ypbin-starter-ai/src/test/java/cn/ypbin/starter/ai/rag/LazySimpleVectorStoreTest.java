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
package cn.ypbin.starter.ai.rag;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import cn.ypbin.starter.ai.chat.AiEmbeddingConfigResolver;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SimpleVectorStore;

/**
 * {@link LazySimpleVectorStore} 单元测试。
 *
 * @author wenbin
 * @since 2026-08-28
 */
class LazySimpleVectorStoreTest {

    @Test
    void delegate_throwsException_whenNoEmbeddingModelConfigured() {
        AiEmbeddingConfigResolver resolver = mock(AiEmbeddingConfigResolver.class);
        when(resolver.resolve()).thenReturn(null);

        LazySimpleVectorStore vectorStore = new LazySimpleVectorStore(resolver, null);

        assertThatThrownBy(() -> vectorStore.add(List.of(new Document("test"))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("未配置可用的向量化");
    }

    @Test
    void deleteShouldTriggerPersist(@TempDir Path dir) throws Exception {
        Path target = dir.resolve("store.json");
        AiEmbeddingConfigResolver resolver = mock(AiEmbeddingConfigResolver.class);
        LazySimpleVectorStore vectorStore = new LazySimpleVectorStore(resolver, target.toString());
        SimpleVectorStore delegate = mock(SimpleVectorStore.class);
        doAnswer(invocation -> {
            Files.writeString(target, "persisted");
            return null;
        }).when(delegate).save(any(java.io.File.class));
        Field delegateField = LazySimpleVectorStore.class.getDeclaredField("delegate");
        delegateField.setAccessible(true);
        delegateField.set(vectorStore, delegate);

        vectorStore.delete(List.of("doc-1"));

        verify(delegate).delete(List.of("doc-1"));
        assertThat(Files.exists(target)).as("delete 必须触发落盘，否则重启后文档会复活").isTrue();
    }

    @Test
    void destroyShouldCloseInternalHttpClient(@TempDir Path dir) throws Exception {
        AiEmbeddingConfigResolver resolver = mock(AiEmbeddingConfigResolver.class);
        when(resolver.resolve()).thenReturn(
            new AiEmbeddingConfigResolver.AiModelInfo("http://127.0.0.1:18080/v1", "sk-test", "embedding-test"));
        LazySimpleVectorStore vectorStore = new LazySimpleVectorStore(resolver, dir.resolve("store.json").toString());

        // getName 触发懒构建（不访问网络）
        vectorStore.getName();

        Field field = LazySimpleVectorStore.class.getDeclaredField("httpClient");
        field.setAccessible(true);
        assertThat(field.get(vectorStore)).isNotNull();
        vectorStore.destroy();
        assertThat(field.get(vectorStore)).as("destroy 必须关闭并清空内部 HTTP 客户端").isNull();
    }

    @Test
    void delegate_throwsException_whenResolverReturnsEmptyKeys() {
        AiEmbeddingConfigResolver resolver = mock(AiEmbeddingConfigResolver.class);
        when(resolver.resolve()).thenReturn(new AiEmbeddingConfigResolver.AiModelInfo("", "", ""));

        LazySimpleVectorStore vectorStore = new LazySimpleVectorStore(resolver, null);

        assertThatThrownBy(() -> vectorStore.add(List.of(new Document("test"))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("未配置可用的向量化");
    }
}
