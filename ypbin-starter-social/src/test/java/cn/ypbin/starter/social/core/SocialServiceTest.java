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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import me.zhyd.oauth.model.AuthCallback;
import me.zhyd.oauth.model.AuthResponse;
import me.zhyd.oauth.model.AuthUser;
import me.zhyd.oauth.request.AuthRequest;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

/**
 * {@link SocialService} 测试。
 *
 * @author wenbin
 * @since 2026-08-08
 */
class SocialServiceTest {

    @Test
    void shouldResolveRequestDynamicallyFromRegistry() {
        SocialRequestRegistry registry = Mockito.mock(SocialRequestRegistry.class);
        AuthRequest first = Mockito.mock(AuthRequest.class);
        AuthRequest second = Mockito.mock(AuthRequest.class);
        when(registry.require("github")).thenReturn(first, second);
        when(first.authorize(anyString())).thenReturn("first");
        when(second.authorize(anyString())).thenReturn("second");
        SocialService service = new SocialService(registry);

        assertThat(service.authorizeUrl("github")).isEqualTo("first");
        assertThat(service.authorizeUrl("github")).isEqualTo("second");
        verify(registry, Mockito.times(2)).require("github");
    }

    @Test
    void shouldKeepProviderListConstructorCompatible() {
        AuthRequest request = Mockito.mock(AuthRequest.class);
        when(request.authorize(anyString())).thenReturn("url");
        SocialService service = new SocialService(List.of(provider("GitHub", request)));

        assertThat(service.authorizeUrl("github")).isEqualTo("url");
        assertThat(service.sources()).containsExactly("github");
    }

    @Test
    void shouldReturnUserAndExposeLoginFailure() {
        SocialRequestRegistry registry = new DefaultSocialRequestRegistry();
        AuthRequest request = Mockito.mock(AuthRequest.class);
        AuthCallback callback = new AuthCallback();
        AuthUser user = new AuthUser();
        AuthResponse<AuthUser> success = AuthResponse.<AuthUser>builder().code(2000).data(user).build();
        AuthResponse<AuthUser> failure = AuthResponse.<AuthUser>builder().code(5000).msg("拒绝授权").build();
        registry.register("github", request);
        InMemorySocialStateStore stateStore = new InMemorySocialStateStore();
        SocialService service = new SocialService(registry, stateStore);
        when(request.login(callback)).thenReturn(success, failure);

        stateStore.save("github", "state-1");
        callback.setState("state-1");
        assertThat(service.login("github", callback)).isSameAs(user);

        stateStore.save("github", "state-2");
        callback.setState("state-2");
        assertThatExceptionOfType(SocialException.class)
            .isThrownBy(() -> service.login("github", callback))
            .withMessage("第三方登录失败：拒绝授权");
    }

    @Test
    void shouldRejectCallbackWithoutValidState() {
        SocialRequestRegistry registry = new DefaultSocialRequestRegistry();
        AuthRequest request = Mockito.mock(AuthRequest.class);
        registry.register("github", request);
        SocialService service = new SocialService(registry);

        AuthCallback callback = new AuthCallback();
        callback.setCode("code-1");

        // 未发起授权（state 未登记）不得换取用户信息，否则允许 login CSRF 重放
        assertThatExceptionOfType(SocialException.class)
            .isThrownBy(() -> service.login("github", callback))
            .withMessageContaining("state 无效");
        Mockito.verify(request, Mockito.never()).login(callback);
    }

    @Test
    void shouldConsumeStateOnce() {
        SocialRequestRegistry registry = new DefaultSocialRequestRegistry();
        AuthRequest request = Mockito.mock(AuthRequest.class);
        AuthCallback callback = new AuthCallback();
        AuthUser user = new AuthUser();
        registry.register("github", request);
        InMemorySocialStateStore stateStore = new InMemorySocialStateStore();
        SocialService service = new SocialService(registry, stateStore);
        when(request.login(callback)).thenReturn(AuthResponse.<AuthUser>builder().code(2000).data(user).build());

        stateStore.save("github", "state-1");
        callback.setState("state-1");
        assertThat(service.login("github", callback)).isSameAs(user);

        // 同一个 state 不能重放
        assertThatExceptionOfType(SocialException.class)
            .isThrownBy(() -> service.login("github", callback))
            .withMessageContaining("state 无效");
    }

    @Test
    void shouldRejectStateIssuedForAnotherSource() {
        SocialRequestRegistry registry = new DefaultSocialRequestRegistry();
        AuthRequest github = Mockito.mock(AuthRequest.class);
        AuthRequest gitlab = Mockito.mock(AuthRequest.class);
        registry.register("github", github);
        registry.register("gitlab", gitlab);
        InMemorySocialStateStore stateStore = new InMemorySocialStateStore();
        SocialService service = new SocialService(registry, stateStore);
        ArgumentCaptor<String> issuedState = ArgumentCaptor.forClass(String.class);
        when(github.authorize(issuedState.capture())).thenReturn("https://github.com/login/oauth/authorize");

        service.authorizeUrl("github");
        AuthCallback callback = new AuthCallback();
        callback.setCode("code-1");
        callback.setState(issuedState.getValue());

        // GitHub 流程签发的 state 不得在 GitLab 回调里通过，且失败的重放不消耗原平台的 state
        assertThatExceptionOfType(SocialException.class)
            .isThrownBy(() -> service.login("gitlab", callback))
            .withMessageContaining("state 无效");
        Mockito.verify(gitlab, Mockito.never()).login(callback);

        // 同平台（平台标识大小写不同也归一化）正常通过
        AuthUser user = new AuthUser();
        when(github.login(callback)).thenReturn(AuthResponse.<AuthUser>builder().code(2000).data(user).build());
        assertThat(service.login("GitHub", callback)).isSameAs(user);
    }

    private static AuthRequestProvider provider(String source, AuthRequest request) {
        return new AuthRequestProvider() {
            @Override
            public String getSource() {
                return source;
            }

            @Override
            public AuthRequest getAuthRequest() {
                return request;
            }
        };
    }
}
