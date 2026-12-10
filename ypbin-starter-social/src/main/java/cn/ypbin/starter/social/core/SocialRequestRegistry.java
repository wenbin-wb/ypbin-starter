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
package cn.ypbin.starter.social.core;

import java.util.Locale;
import java.util.Set;
import me.zhyd.oauth.request.AuthRequest;
import org.jspecify.annotations.Nullable;

/**
 * OAuth 授权请求注册表。
 *
 * <p>负责按平台标识动态注册、移除和查找授权请求。
 *
 * @author wenbin
 * @since 2026-08-08
 */
public interface SocialRequestRegistry {

    /**
     * 归一化平台标识：去首尾空白并转小写。
     *
     * <p>注册表键与 OAuth {@code state} 作用域键共用本口径——若两处口径分叉，会出现「授权时用
     * {@code GitHub}、回调时用 {@code github}」被判成两个平台：轻则 state 校验恒失败，重则绑定失效、
     * 跨平台重放重新可行。</p>
     *
     * @param source 平台标识（可空：由调用方决定是否先校验）
     * @return 归一化后的平台标识
     */
    static String normalizeSource(@Nullable String source) {
        if (source == null || source.isBlank()) {
            throw new IllegalArgumentException("第三方登录平台标识不能为空");
        }
        return source.trim().toLowerCase(Locale.ROOT);
    }

    /**
     * 注册或替换指定平台的授权请求。
     *
     * @param source 平台标识
     * @param request 授权请求
     */
    void register(String source, AuthRequest request);

    /**
     * 移除指定平台的授权请求。
     *
     * @param source 平台标识
     * @return 被移除的授权请求，不存在时返回 {@code null}
     */
    /**
     * 移除并返回指定平台的注册信息。
     *
     * @param source 平台标识
     * @return 被移除的注册信息；此前未注册时为 {@code null}
     */
    @Nullable
    AuthRequest remove(String source);

    /**
     * 获取指定平台的授权请求，不存在时显式抛出异常。
     *
     * @param source 平台标识
     * @return 授权请求
     */
    AuthRequest require(String source);

    /**
     * 获取已注册平台标识的不可变快照。
     *
     * @return 平台标识集合
     */
    Set<String> sources();
}
