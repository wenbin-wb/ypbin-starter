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

import org.junit.jupiter.api.Test;

/**
 * {@link InternalTokenHeaders} 单元测试：整名忽略大小写匹配、不误伤同前缀观测头。
 *
 * <p>本测试同时锁住与上游模块的头名契约：{@code X-Gateway-Signed} 来自
 * {@code ypbin-starter-security} 的 {@code IdentityHeaders.GATEWAY_SIGNED}，
 * {@code X-Internal-Token} 来自 {@code ypbin-starter-cloud-core} 的
 * {@code FeignHeaderInterceptor.DEFAULT_INTERNAL_TOKEN_HEADER}。上游改名而此处未同步，
 * 内部令牌就会重新泄漏进日志，故用字面量断言兜底。</p>
 *
 * @author wenbin
 * @since 2026-12-10
 */
class InternalTokenHeadersTest {

    @Test
    void constants_shouldMatchUpstreamHeaderNames() {
        assertThat(InternalTokenHeaders.GATEWAY_SIGNED).isEqualTo("X-Gateway-Signed");
        assertThat(InternalTokenHeaders.INTERNAL_TOKEN).isEqualTo("X-Internal-Token");
    }

    @Test
    void isInternalTokenHeader_shouldMatchIgnoringCaseAndSurroundingSpaces() {
        assertThat(InternalTokenHeaders.isInternalTokenHeader("X-Gateway-Signed")).isTrue();
        assertThat(InternalTokenHeaders.isInternalTokenHeader("x-gateway-signed")).isTrue();
        assertThat(InternalTokenHeaders.isInternalTokenHeader("X-GATEWAY-SIGNED")).isTrue();
        assertThat(InternalTokenHeaders.isInternalTokenHeader("X-Internal-Token")).isTrue();
        assertThat(InternalTokenHeaders.isInternalTokenHeader(" x-internal-token ")).isTrue();
    }

    @Test
    void isInternalTokenHeader_shouldNotSwallowLookAlikeHeaders() {
        // 整名匹配而非包含匹配：同前缀的观测头/业务头仍应被正常记录
        assertThat(InternalTokenHeaders.isInternalTokenHeader("X-Gateway-Signed-Count")).isFalse();
        assertThat(InternalTokenHeaders.isInternalTokenHeader("X-Internal-Token-Ttl")).isFalse();
        assertThat(InternalTokenHeaders.isInternalTokenHeader("X-Trace-Id")).isFalse();
        assertThat(InternalTokenHeaders.isInternalTokenHeader(null)).isFalse();
        assertThat(InternalTokenHeaders.isInternalTokenHeader("   ")).isFalse();
    }
}
