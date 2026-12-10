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
package cn.ypbin.starter.log.aspect;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import cn.ypbin.starter.log.autoconfigure.AccessLogProperties;
import java.util.Map;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.reflect.MethodSignature;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/**
 * 访问日志参数脱敏与内部令牌头掩码断言（issue #201）。
 *
 * @author wenbin
 * @since 2026-12-10
 */
class AccessLogAspectPayloadMaskTest {

    private final AccessLogAspect aspect =
        new AccessLogAspect(JsonMapper.builder().build(), new AccessLogProperties());

    @Test
    @DisplayName("Map 参数中的 password / 嵌套 token 必须脱敏")
    void mapParamsShouldBeMasked() {
        ProceedingJoinPoint point = pointWith("body",
            Map.of("password", "p@ssw0rd", "nested", Map.of("token", "tok-123"), "ok", "visible"));

        String json = aspect.buildParams(point);

        assertThat(json).doesNotContain("p@ssw0rd");
        assertThat(json).doesNotContain("tok-123");
        assertThat(json).contains("******");
        assertThat(json).contains("visible");
    }

    @Test
    @DisplayName("无参数名时同样脱敏")
    void paramsWithoutNamesShouldBeMasked() {
        ProceedingJoinPoint point = pointWith(null, Map.of("accessToken", "abc", "name", "bob"));

        String json = aspect.buildParams(point);

        assertThat(json).doesNotContain("abc");
        assertThat(json).contains("bob");
    }

    @Test
    @DisplayName("内部令牌头默认被掩码，不会出现在日志里")
    void gatewaySignedHeaderShouldBeMasked() {
        AccessLogProperties properties = new AccessLogProperties();
        assertThat(properties.getMaskHeaders()).contains("x-gateway-signed");
        assertThat(aspect.maskIfSensitive("X-Gateway-Signed", "internal-secret")).isEqualTo("******");
    }

    private static ProceedingJoinPoint pointWith(String name, Object arg) {
        MethodSignature signature = mock(MethodSignature.class);
        when(signature.getParameterNames()).thenReturn(name == null ? null : new String[] {name});
        ProceedingJoinPoint point = mock(ProceedingJoinPoint.class);
        when(point.getSignature()).thenReturn(signature);
        when(point.getArgs()).thenReturn(new Object[] {arg});
        return point;
    }
}
