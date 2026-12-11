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
package cn.ypbin.starter.i18n.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;

import cn.ypbin.starter.i18n.core.I18nUtilInitializer;
import cn.ypbin.starter.i18n.core.ParamHeaderLocaleResolver;
import java.util.Locale;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.support.StaticMessageSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.servlet.LocaleResolver;
import org.springframework.web.servlet.i18n.AcceptHeaderLocaleResolver;

/**
 * {@link I18nAutoConfiguration} 装配测试。
 *
 * <p>含 issue #195 的验收：{@link LocaleResolver}（spring-webmvc）不在 classpath 时，
 * 自动配置必须<b>整类跳过</b>而不是抛 {@code NoClassDefFoundError}。</p>
 *
 * @author wenbin
 * @since 2026-12-10
 */
class I18nAutoConfigurationTest {

    private final WebApplicationContextRunner runner = new WebApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(I18nAutoConfiguration.class));

    @Test
    void shouldBuildInitializer() {
        I18nAutoConfiguration config = new I18nAutoConfiguration();
        I18nUtilInitializer initializer = config.i18nUtilInitializer(new StaticMessageSource());
        assertThat(initializer).isNotNull();
    }

    @Test
    void shouldBuildLocaleResolver() {
        I18nAutoConfiguration.LocaleResolverConfiguration config =
            new I18nAutoConfiguration.LocaleResolverConfiguration();
        I18nProperties props = new I18nProperties();
        assertThat(config.localeResolver(props)).isNotNull();
    }

    @Test
    @DisplayName("公开 API 兼容方法仍可用（含默认 Locale 与显式 Locale 两条分支）")
    void compatMethodShouldStillWork() {
        I18nAutoConfiguration config = new I18nAutoConfiguration();
        I18nProperties defaults = new I18nProperties();
        assertThat(config.localeResolver(defaults)).isNotNull();
        I18nProperties explicit = new I18nProperties();
        explicit.setDefaultLocale("zh_CN");
        assertThat(config.localeResolver(explicit)).isNotNull();
    }

    @Test
    @DisplayName("LocaleResolver 缺席（纯 WebFlux）时自动配置不崩溃，且 Locale 解析器不装配（#195）")
    void shouldSkipLocaleResolverWhenWebMvcMissing() {
        runner.withClassLoader(new FilteredClassLoader(LocaleResolver.class))
            .run(context -> {
                assertThat(context).as("缺 spring-webmvc 不得让自动配置失败").hasNotFailed();
                assertThat(context).doesNotHaveBean(LocaleResolver.class);
            });
    }

    @Test
    @DisplayName("LocaleResolver 存在时正常装配（回归）")
    void shouldRegisterLocaleResolverWhenWebMvcPresent() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(LocaleResolver.class);
        });
    }

    @Test
    @DisplayName("宿主注册了同名 localeResolver 时让位（DispatcherServlet 按名字取用）")
    void shouldBackOffWhenHostProvidesSameNamedResolver() {
        LocaleResolver hostResolver = new AcceptHeaderLocaleResolver();
        runner.withBean("localeResolver", LocaleResolver.class, () -> hostResolver)
            .run(context -> {
                assertThat(context).hasNotFailed();
                assertThat(context.getBean("localeResolver")).isNotInstanceOf(ParamHeaderLocaleResolver.class);
            });
    }

    @Test
    @DisplayName("宿主只注册了其它名字的 LocaleResolver 时仍装配自己的解析器（不再按类型误让位）")
    void shouldStillRegisterWhenHostUsesDifferentBeanName() {
        // 这是 ?lang= 失效的成因：Boot 的 AcceptHeaderLocaleResolver 同样名为 localeResolver，
        // 旧实现按类型让位后 starter 整类退让；新实现按名字让位，名字不冲突就必须装配
        LocaleResolver hostResolver = new AcceptHeaderLocaleResolver();
        runner.withBean("hostResolver", LocaleResolver.class, () -> hostResolver)
            .run(context -> {
                assertThat(context).hasNotFailed();
                assertThat(context).hasBean("localeResolver");
                assertThat(context.getBean("localeResolver")).isInstanceOf(ParamHeaderLocaleResolver.class);
            });
    }

    @Test
    @DisplayName("解析器读取 ?lang= 参数（端到端语义：参数名可配）")
    void shouldResolveLocaleFromConfiguredParam() {
        runner.withPropertyValues("ypbin.i18n.param-name=lang", "ypbin.i18n.header-name=Accept-Language")
            .run(context -> {
                LocaleResolver resolver = context.getBean("localeResolver", LocaleResolver.class);
                MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api");
                request.setParameter("lang", "en_US");
                assertThat(resolver.resolveLocale(request)).isEqualTo(Locale.US);
            });
    }
}
