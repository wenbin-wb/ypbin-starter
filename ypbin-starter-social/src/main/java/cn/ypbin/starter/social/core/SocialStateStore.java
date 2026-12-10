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

import org.jspecify.annotations.Nullable;

/**
 * OAuth {@code state} 的存储与一次性校验。
 *
 * <p><b>为什么必须存</b>：{@code state} 是 OAuth 的 CSRF 令牌。若发起授权时随机生成、回调时不校验，
 * 攻击者可以把自己在第三方平台完成的授权回调用受害者的会话重放（login CSRF），受害者的账号会被绑定
 * 到攻击者的第三方身份，进而以受害者身份操作或反向窃取数据。故 {@link SocialService#authorizeUrl}
 * 必须登记 state，{@link SocialService#login} 必须<b>先校验再换取用户信息</b>，且校验必须是
 * <b>一次性</b>（校验通过即删除，防重放）。</p>
 *
 * <p><b>state 必须与发起平台绑定</b>：只在全局登记 {@code state} 时，为 A 平台（如 GitHub）流程签发的
 * state 可在 B 平台（如 GitLab）回调里通过校验，等于让「换一个平台」重开一条流程，使 CSRF 令牌的作用域
 * 大于实际流程。故带平台标识的重载 {@link #save(String, String)} / {@link #consume(String, String)}
 * 把 state 与平台一起编码进存储键，回调平台与签发平台不一致即为无效（顺带也不会消耗原平台的 state）。</p>
 *
 * <p><b>存储键形态</b>：带平台标识的重载以 {@code <平台标识长度>:<归一化平台标识>:<state>} 作为键，
 * 例如 {@code 6:github:3f2a...}。长度前缀让编码成为单射：只做 {@code source + ":" + state} 拼接时，
 * {@code ("gitlab", "github:s")} 与 {@code ("gitlab:github", "s")} 会落到同一个键，绑定是否正确
 * 便取决于 {@code state} 的字符集（{@code state} 恰恰来自回调、内容不可信），加长度前缀后与两者字符集
 * 无关。实现方（含宿主的 Redis 实现）只应把该键当作不透明字符串，不要解析或改写它。</p>
 *
 * <p><b>部署形态</b>：默认为进程内实现 {@link InMemorySocialStateStore}，适用于单实例或会话粘滞部署；
 * 多实例无粘滞时必须由宿主提供共享实现（如 Redis），并在自动配置中覆盖本 Bean。</p>
 *
 * @author wenbin
 * @since 2026-11-06
 */
public interface SocialStateStore {

    /**
     * 作用域键的分隔符。实现方若需自行拼装或展示键，使用本常量保证口径一致。
     */
    char SCOPE_SEPARATOR = ':';

    /**
     * 登记一个 state（有效期由实现决定）。
     *
     * <p><b>注意</b>：本重载不绑定发起平台，登记后的 state 可被任意平台的回调消费。业务代码请使用
     * {@link #save(String, String)}；本方法仅供实现方作为「存不透明键」的原语使用。</p>
     *
     * @param state 发起授权时生成的 state
     */
    void save(String state);

    /**
     * 校验并消费 state：存在且未过期返回 {@code true}，同时删除（一次性）。
     *
     * <p><b>注意</b>：本重载不校验发起平台，与 {@link #save(String)} 配对使用。业务代码请使用
     * {@link #consume(String, String)}。</p>
     *
     * @param state 回调携带的 state（可空：回调可能不带 state，一律视为无效）
     * @return 是否有效
     */
    boolean consume(@Nullable String state);

    /**
     * 登记一个与发起平台绑定的 state。
     *
     * <p>键由平台标识归一化后与 state 一起编码，等价于把「这是哪个平台的流程」写进 state 本身，
     * 因此换平台使用必然校验失败。</p>
     *
     * @param source 平台标识（归一化口径见 {@link SocialRequestRegistry#normalizeSource}）
     * @param state  发起授权时生成的 state
     */
    default void save(String source, String state) {
        save(scopedKey(source, state));
    }

    /**
     * 校验并消费指定平台签发的 state：平台一致、存在且未过期返回 {@code true}，同时删除（一次性）。
     *
     * @param source 回调所属平台标识
     * @param state  回调携带的 state（可空或空白：一律视为无效）
     * @return 是否有效
     */
    default boolean consume(String source, @Nullable String state) {
        return state != null && !state.isBlank() && consume(scopedKey(source, state));
    }

    /**
     * 生成作用域键（格式见类注释；长度前缀保证不同 {@code (source, state)} 组合不会拼出相同键）。
     *
     * @param source 平台标识
     * @param state  state
     * @return 作用域键
     */
    private static String scopedKey(String source, String state) {
        String normalizedSource = SocialRequestRegistry.normalizeSource(source);
        return Integer.toString(normalizedSource.length()) + SCOPE_SEPARATOR + normalizedSource + SCOPE_SEPARATOR + state;
    }
}
