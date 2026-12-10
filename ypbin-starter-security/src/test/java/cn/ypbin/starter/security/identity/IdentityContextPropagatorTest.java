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

import static org.assertj.core.api.Assertions.assertThat;

import cn.ypbin.starter.security.core.LoginUser;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@link IdentityContextPropagator} 的跨线程传播断言（issue #188）。
 *
 * @author wenbin
 * @since 2026-12-10
 */
class IdentityContextPropagatorTest {

    private final IdentityContextPropagator propagator = new IdentityContextPropagator();

    @AfterEach
    void clear() {
        IdentityContext.clear();
    }

    @Test
    @DisplayName("已登录身份可传播到子线程")
    void loggedInIdentityShouldPropagate() throws Exception {
        LoginUser user = new LoginUser();
        user.setUserId(1001L);
        IdentityContext.setLoginUser(user);

        IdentityContextPropagator.LoginUserSnapshot snapshot = propagator.capture();
        AtomicReference<LoginUser> seenInChild = new AtomicReference<>();
        Thread child = new Thread(() -> {
            propagator.restore(snapshot);
            seenInChild.set(IdentityContext.getLoginUser().orElse(null));
        });
        child.start();
        child.join();

        assertThat(seenInChild.get()).as("子线程必须拿到主线程的登录用户").isNotNull();
        assertThat(seenInChild.get().getUserId()).isEqualTo(1001L);
    }

    @Test
    @DisplayName("未登录时传播后在子线程仍是未登录（且不清空无关上下文）")
    void anonymousShouldStayAnonymous() throws Exception {
        IdentityContextPropagator.LoginUserSnapshot snapshot = propagator.capture();
        AtomicReference<Boolean> childLogin = new AtomicReference<>();
        Thread child = new Thread(() -> {
            propagator.restore(snapshot);
            childLogin.set(IdentityContext.isLogin());
        });
        child.start();
        child.join();

        assertThat(childLogin.get()).isFalse();
    }
}
