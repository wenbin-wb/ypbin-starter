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

import java.util.Locale;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * 内部令牌请求头名单：访问日志与操作日志一律<strong>不记录</strong>这些头。
 *
 * <p><strong>为什么必须单独成类</strong>：这些头的值不是业务信息，而是<strong>服务间凭据</strong>
 * （网关身份头来源标记、内部调用凭证）。它们一旦被访问日志/操作日志打印出来，就等于把内部令牌
 * 写进日志文件、日志平台与远端日志采集链路——拿到日志的人可以据此伪造身份头直连业务服务。
 * 头名不命中 {@link SensitiveFieldNames} 的敏感关键字（{@code secret}/{@code token}/{@code credential} 等），
 * 因此只能靠显式名单拦下。</p>
 *
 * <p><strong>头名的唯一事实源在别处</strong>：{@code X-Gateway-Signed} 由
 * {@code ypbin-starter-security} 的 {@code IdentityHeaders#GATEWAY_SIGNED} 定义，{@code X-Internal-Token}
 * 由 {@code ypbin-starter-cloud-core} 的 {@code FeignHeaderInterceptor#DEFAULT_INTERNAL_TOKEN_HEADER} 定义。
 * 本模块不依赖这两个模块（日志能力不该被安全/云模块绑架），故在此复写头名，并以逐字比对测试锁定；
 * 上游改头名时这里必须同步，否则内部令牌会重新泄漏到日志里。</p>
 *
 * <p>匹配按<strong>整名忽略大小写</strong>：HTTP 头名本就大小写不敏感，用「包含」会把
 * {@code X-Gateway-Signed-Count} 之类的无关观测头也一并吞掉。</p>
 *
 * @author wenbin
 * @since 2026-12-10
 */
public final class InternalTokenHeaders {

    /** 网关身份头来源标记（与 {@code IdentityHeaders#GATEWAY_SIGNED} 逐字一致）。 */
    public static final String GATEWAY_SIGNED = "X-Gateway-Signed";

    /** 服务间内部调用凭证（与 {@code FeignHeaderInterceptor#DEFAULT_INTERNAL_TOKEN_HEADER} 逐字一致）。 */
    public static final String INTERNAL_TOKEN = "X-Internal-Token";

    /**
     * 内部令牌头名（全小写）。
     *
     * <p>新增同类内部签名头时在此登记：日志侧是「白名单式记录」的反面，漏登记即等于泄漏。</p>
     */
    private static final Set<String> INTERNAL_TOKEN_HEADER_NAMES =
        Set.of(GATEWAY_SIGNED.toLowerCase(Locale.ROOT), INTERNAL_TOKEN.toLowerCase(Locale.ROOT));

    private InternalTokenHeaders() {
    }

    /**
     * 判断请求头是否为内部令牌头。
     *
     * @param name 请求头名（可为 {@code null}）
     * @return 属于内部令牌头返回 {@code true}
     */
    public static boolean isInternalTokenHeader(@Nullable String name) {
        if (name == null || name.isBlank()) {
            return false;
        }
        return INTERNAL_TOKEN_HEADER_NAMES.contains(name.trim().toLowerCase(Locale.ROOT));
    }
}
