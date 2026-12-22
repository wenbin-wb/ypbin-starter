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
package cn.ypbin.starter.tools.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import org.junit.jupiter.api.Test;

/**
 * {@link SpelKeyResolver} 单元测试。
 *
 * @author wenbin
 * @since 2026-12-22
 */
class SpelKeyResolverTest {

    static class DemoService {
        public String pay(String id) {
            return id;
        }
    }

    private static Method pay() throws Exception {
        return DemoService.class.getMethod("pay", String.class);
    }

    @Test
    void staticKeyContainingHashShouldStayStatic() throws Exception {
        assertThat(SpelKeyResolver.resolve("order#create", pay(), new Object[] {"42"}))
            .isEqualTo("order#create");
    }

    @Test
    void mixedExpressionShouldBeEvaluatedAsSpel() throws Exception {
        assertThat(SpelKeyResolver.resolve("'order:' + #id", pay(), new Object[] {"42"}))
            .isEqualTo("order:42");
    }

    @Test
    void positionalAliasesShouldBeSupported() throws Exception {
        assertThat(SpelKeyResolver.resolve("'order:' + #p0", pay(), new Object[] {"42"}))
            .isEqualTo("order:42");
        assertThat(SpelKeyResolver.resolve("'order:' + #a0", pay(), new Object[] {"42"}))
            .isEqualTo("order:42");
    }
}
