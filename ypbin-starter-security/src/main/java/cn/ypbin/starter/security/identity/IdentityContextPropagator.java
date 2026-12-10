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
package cn.ypbin.starter.security.identity;

import cn.ypbin.starter.core.context.ContextPropagator;
import cn.ypbin.starter.security.core.LoginUser;
import org.jspecify.annotations.Nullable;

/**
 * 身份上下文的跨线程传播器（issue #188）。
 *
 * <p>{@link IdentityContext} 基于 {@link ThreadLocal} 持有当前请求的登录用户，<strong>不会自动透传</strong>
 * 到 {@code @Async} / 线程池 / 虚拟线程。缺本传播器时，异步任务里
 * {@link IdentityContext#getLoginUser()} 恒为空，所有依赖当前用户的异步逻辑会静默以「未登录」身份运行。
 * 本类把它接入 core 的上下文透传体系（由 {@code ContextAwareTaskDecorator} 收集）。</p>
 *
 * <p><b>为什么用快照对象而不是直接传播 {@link LoginUser}</b>：{@code ThreadLocal} 允许「未登录」，
 * 若 {@code capture()} 直接返回可空的 {@code LoginUser}，与 {@code ContextPropagator}
 * 「快照即为上下文」的语义冲突，且无法区分「未登录」与「未抓取」。快照包装一层后，
 * 无论是否登录都有明确对象，子线程按快照还原（未登录则清空）。</p>
 *
 * @author wenbin
 * @since 2026-12-10
 */
public class IdentityContextPropagator implements ContextPropagator<IdentityContextPropagator.LoginUserSnapshot> {

    @Override
    public LoginUserSnapshot capture() {
        return new LoginUserSnapshot(IdentityContext.snapshot());
    }

    @Override
    public void restore(LoginUserSnapshot snapshot) {
        IdentityContext.restore(snapshot.loginUser());
    }

    /**
     * 身份快照：{@code loginUser} 为 {@code null} 表示主线程当时未登录。
     *
     * @param loginUser 登录用户
     */
    public record LoginUserSnapshot(@Nullable LoginUser loginUser) {
    }
}
