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
package cn.ypbin.starter.core.util;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * {@link PathNormalizer} 单元测试。
 *
 * @author wenbin
 * @since 2026-12-22
 */
class PathNormalizerTest {

    @Test
    void shouldDecodePercentEncodingAndStripMatrixParams() {
        assertThat(PathNormalizer.normalize("/%61ctuator/env")).isEqualTo("/actuator/env");
        assertThat(PathNormalizer.normalize("/actuator;x=1/heapdump")).isEqualTo("/actuator/heapdump");
        assertThat(PathNormalizer.normalizeStrict("/%61ctuator/env")).isEqualTo("/actuator/env");
        assertThat(PathNormalizer.normalizeStrict("/actuator;x=1/heapdump")).isEqualTo("/actuator/heapdump");
    }

    @Test
    void shouldResolveDotSegmentsAndDuplicateSlashes() {
        assertThat(PathNormalizer.normalize("/public/../api/pay")).isEqualTo("/api/pay");
        assertThat(PathNormalizer.normalize("//api//./order")).isEqualTo("/api/order");
        assertThat(PathNormalizer.normalizeStrict("/public/../api/pay")).isEqualTo("/api/pay");
        assertThat(PathNormalizer.normalizeStrict("//api//./order")).isEqualTo("/api/order");
    }

    @Test
    void strictShouldRejectEncodedSeparatorsAndMalformedEscapes() {
        assertThat(PathNormalizer.normalizeStrict("/api/a%2fb")).isNull();
        assertThat(PathNormalizer.normalizeStrict("/api/a%5Cb")).isNull();
        assertThat(PathNormalizer.normalizeStrict("/actuator/health/..%2fenv")).isNull();
        assertThat(PathNormalizer.normalizeStrict("/api/%ZZ")).isNull();
    }

    @Test
    void lenientShouldDecodeRepeatedEncodingAndPreservePlus() {
        assertThat(PathNormalizer.normalize("/system/%252finternal/keys")).isEqualTo("/system/internal/keys");
        assertThat(PathNormalizer.normalize("/api/a+b")).isEqualTo("/api/a+b");
        assertThat(PathNormalizer.normalize("/api/order?x=1")).isEqualTo("/api/order");
    }
}
