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
package cn.ypbin.starter.log.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/**
 * {@link LogValueMasker} 单元测试：键名匹配（大小写不敏感）、嵌套 Map / 集合 / 数组递归、
 * {@code char[]} 形态口令、{@code null} 语义与「不改动入参」。
 *
 * @author wenbin
 * @since 2026-12-10
 */
class LogValueMaskerTest {

    @Test
    void mask_shouldMaskAllSensitiveKeyVariantsCaseInsensitively() {
        Map<String, @Nullable Object> form = new LinkedHashMap<>();
        form.put("username", "tom");
        form.put("password", "secret-1");
        form.put("Password", "secret-2");
        form.put("PASSWORD", "secret-3");
        form.put("passwd", "secret-4");
        form.put("pwd", "secret-5");
        form.put("token", "secret-6");
        form.put("accessToken", "secret-7");
        form.put("refreshToken", "secret-8");
        form.put("secret", "secret-9");
        form.put("credential", "secret-10");
        form.put("authorization", "secret-11");
        form.put("apiKey", "secret-12");

        Map<String, @Nullable Object> masked = asMap(LogValueMasker.maskValue(form));

        assertThat(masked).containsEntry("username", "tom");
        assertThat(masked.values()).filteredOn(LogValueMasker.MASK::equals).hasSize(12);
        assertThat(masked.toString()).doesNotContain("secret-");
    }

    @Test
    void mask_shouldRecurseIntoNestedMapsAndCollections() {
        Map<String, @Nullable Object> inner = new LinkedHashMap<>();
        inner.put("refreshToken", "inner-secret");
        inner.put("page", "/order");
        List<Object> list = new ArrayList<>();
        list.add(Map.of("token", "list-secret"));
        list.add("plain-element");
        Object[] array = {Map.of("password", "array-secret"), "plain-array-element"};
        Map<String, @Nullable Object> body = new LinkedHashMap<>();
        body.put("nested", inner);
        body.put("items", list);
        body.put("array", array);

        Object masked = LogValueMasker.maskValue(body);

        assertThat(masked.toString())
            .contains(LogValueMasker.MASK)
            .doesNotContain("inner-secret")
            .doesNotContain("list-secret")
            .doesNotContain("array-secret")
            .contains("plain-element")
            .contains("plain-array-element")
            .contains("/order");
    }

    @Test
    void mask_shouldMaskCharArrayPasswordInsteadOfSerializingIt() {
        char[] password = {'s', '3', 'c', 'r', 'e', 't'};
        Map<String, @Nullable Object> form = new LinkedHashMap<>();
        form.put("password", password);
        form.put("name", "tom");

        Object masked = LogValueMasker.maskValue(form);

        assertThat(asMap(masked)).containsEntry("password", LogValueMasker.MASK);
        assertThat(masked.toString()).doesNotContain("s3cret");
    }

    @Test
    void mask_shouldKeepNullValueAsNull() {
        Map<String, @Nullable Object> form = new LinkedHashMap<>();
        form.put("password", null);

        Object masked = LogValueMasker.maskValue(form);

        assertThat(asMap(masked)).containsEntry("password", null);
        assertThat(LogValueMasker.mask("password", null)).isNull();
        assertThat(LogValueMasker.mask("password", "s3cret")).isEqualTo(LogValueMasker.MASK);
        assertThat(LogValueMasker.maskValue(null)).isNull();
    }

    @Test
    void mask_shouldLeaveNonSensitiveScalarsAndObjectsUntouched() {
        Object bean = new Object();

        assertThat(LogValueMasker.mask("name", "tom")).isEqualTo("tom");
        assertThat(LogValueMasker.mask("age", 18)).isEqualTo(18);
        assertThat(LogValueMasker.mask("payload", bean)).isSameAs(bean);
        assertThat(LogValueMasker.maskValue("plain")).isEqualTo("plain");
    }

    @Test
    void mask_shouldNotMutateOriginalContainers() {
        Map<String, @Nullable Object> inner = new LinkedHashMap<>();
        inner.put("token", "inner-secret");
        Map<String, @Nullable Object> body = new LinkedHashMap<>();
        body.put("password", "pwd-secret");
        body.put("nested", inner);

        LogValueMasker.maskValue(body);

        // 切面只是「读」业务参数：原对象必须保持原样，否则业务拿到的是被改写过的参数
        assertThat(body).containsEntry("password", "pwd-secret");
        assertThat(inner).containsEntry("token", "inner-secret");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, @Nullable Object> asMap(Object masked) {
        return (Map<String, @Nullable Object>) masked;
    }
}
