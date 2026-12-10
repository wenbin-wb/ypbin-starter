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
package cn.ypbin.starter.json.ref;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import cn.ypbin.starter.core.model.R;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 泛型响应体中的 {@link RefText} 预加载回归测试。
 *
 * <p>issue #183 的两个独立缺陷：<br>
 * A. {@code genericContainsRefText} 不处理 {@code TypeVariable}（{@code R<T>} 的 {@code T}），
 *    {@code containsRefText(R.class)} 返回 false，整条预加载被剪枝；<br>
 * B. {@code collect} 按字段<b>声明类型</b>判定叶子，{@code data} 的声明类型擦除后是 {@code Object}，
 *    被判成 JDK 叶子类型而跳过整个业务对象。</p>
 *
 * @author wenbin
 * @since 2026-12-10
 */
class RefTextResolverGenericTest {

    @Test
    @DisplayName("R<T> 响应体里的 @RefText 字段必须被预加载（Bug A + Bug B）")
    void genericResponseBodyShouldBeScanned() {
        RefTextManager manager = mock(RefTextManager.class);
        RefTextResolver resolver = new RefTextResolver(manager);

        resolver.preload(R.ok(new OrderVo(9L)));

        verify(manager).preload(eq("user"), any());
    }

    @Test
    @DisplayName("嵌套一层泛型包装同样要扫描")
    void nestedWrapperShouldBeScanned() {
        RefTextManager manager = mock(RefTextManager.class);
        RefTextResolver resolver = new RefTextResolver(manager);

        resolver.preload(R.ok(new PageVo(java.util.List.of(new OrderVo(11L)))));

        verify(manager).preload(eq("user"), any());
    }

    @Test
    @DisplayName("不含 @RefText 的普通响应不被预加载（剪枝仍有效）")
    void plainResponseShouldStayPruned() {
        RefTextManager manager = mock(RefTextManager.class);
        RefTextResolver resolver = new RefTextResolver(manager);

        resolver.preload(new PlainVo("hello"));

        verifyNoInteractions(manager);
        assertThat(resolver.containsRefText(PlainVo.class)).isFalse();
    }

    /** 带 @RefText 字段的业务对象。 */
    private static final class OrderVo {

        @RefText("user")
        private final Long userId;

        private OrderVo(Long userId) {
            this.userId = userId;
        }
    }

    /** 泛型分页包装。 */
    private static final class PageVo {

        private final java.util.List<OrderVo> records;

        private PageVo(java.util.List<OrderVo> records) {
            this.records = records;
        }
    }

    /** 无 @RefText 的普通对象。 */
    private static final class PlainVo {

        private final String name;

        private PlainVo(String name) {
            this.name = name;
        }
    }
}
