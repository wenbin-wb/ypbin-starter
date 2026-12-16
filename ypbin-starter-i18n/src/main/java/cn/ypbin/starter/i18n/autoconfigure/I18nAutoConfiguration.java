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

import cn.ypbin.starter.i18n.core.I18nUtilInitializer;
import cn.ypbin.starter.i18n.core.ParamHeaderLocaleResolver;
import java.util.Locale;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.MessageSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.util.StringUtils;
import org.springframework.web.servlet.LocaleResolver;

/**
 * 国际化自动配置。
 *
 * <p>把容器中的 {@link MessageSource} 注入 {@code I18nUtil} 供静态调用；在 Web 环境注册
 * 基于参数/请求头的 {@link ParamHeaderLocaleResolver}。{@code MessageSource} 本身由 Spring Boot
 * 的 MessageSourceAutoConfiguration 依 {@code spring.messages.basename} 装配，此处不重复定义。</p>
 *
 * <p><b>排序（本次修复起）：</b>本配置声明在 {@code WebMvcAutoConfiguration} <b>之前</b>求值。
 * 两边的 {@code localeResolver} 都用「缺失才装配」让位，谁先注册谁生效；此前没有排序声明，
 * Boot 的 {@code AcceptHeaderLocaleResolver} 先落地，starter 的解析器整类退让，
 * {@code ?lang=} 参数被静默忽略（参数名配置也随之失效）。用 {@code beforeName} 而不是
 * {@code before} 是为了不引入 {@code WebMvcAutoConfiguration} 的编译期类引用——spring-webmvc
 * 在本模块是可选依赖，纯 WebFlux 宿主不该因此加载失败。</p>
 *
 * @author wenbin
 * @since 2026-07-30
 */
@AutoConfiguration(beforeName = "org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration")
@ConditionalOnProperty(prefix = I18nProperties.PREFIX, name = "enabled", havingValue = "true", matchIfMissing = true)
@EnableConfigurationProperties(I18nProperties.class)
@Import(I18nAutoConfiguration.LocaleResolverConfiguration.class)
public class I18nAutoConfiguration {

    /**
     * 将 MessageSource 注入 I18nUtil 静态持有（用 initializer bean 承载，保证在容器就绪时执行）。
     */
    @Bean
    public I18nUtilInitializer i18nUtilInitializer(MessageSource messageSource) {
        return new I18nUtilInitializer(messageSource);
    }

    /**
     * 公开 API 兼容入口（<b>不再注册为 Bean</b>）。
     *
     * <p>issue #195 修复后 Locale 解析器由 {@link LocaleResolverConfiguration} 提供。本方法保留原签名
     * 仅为公开 API 向后兼容：没有 {@code @Bean}，Spring 不会调用它。</p>
     *
     * @param properties 国际化配置
     * @return Locale 解析器
     * @deprecated 4.4.2 起由 {@link LocaleResolverConfiguration} 提供
     */
    @Deprecated(since = "4.4.2", forRemoval = false)
    public LocaleResolver localeResolver(I18nProperties properties) {
        Locale defaultLocale = StringUtils.hasText(properties.getDefaultLocale())
            ? Locale.forLanguageTag(properties.getDefaultLocale().replace('_', '-'))
            : Locale.getDefault();
        return new ParamHeaderLocaleResolver(properties.getParamName(), properties.getHeaderName(), defaultLocale);
    }

    /**
     * 仅 Servlet Web 应用且 classpath 存在 {@link LocaleResolver} 时装配 Locale 解析器。
     *
     * <p>用<b>类级</b>条件而不是把 {@code @ConditionalOnWebApplication} 放在 {@code @Bean} 方法上
     * （issue #195）：外层自动配置类只要被加载，方法返回类型 {@link LocaleResolver} 与
     * {@link ParamHeaderLocaleResolver} 就会在条件求值/方法内省阶段被链接；纯 WebFlux 场景
     * （无 spring-webmvc）会因此抛 {@code NoClassDefFoundError}。类级条件先求值、整类跳过，
     * 方法签名根本不会被内省。</p>
     *
     * <p><b>让位条件按 Bean 名而不是类型</b>：{@code DispatcherServlet} 是按<b>名字</b>
     * {@code localeResolver} 从容器取解析器的，宿主（或 Boot 自身）只要占了这个名字，本 Bean 就
     * 不会被使用——按类型让位会让「类型上没冲突、名字上被占用」的形态静默退让（正是 `?lang=`
     * 失效的成因）。改成按名字后，语义与 {@code DispatcherServlet} 的实际使用方式一致。</p>
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(LocaleResolver.class)
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    static class LocaleResolverConfiguration {

        @Bean
        @ConditionalOnMissingBean(name = "localeResolver")
        LocaleResolver localeResolver(I18nProperties properties) {
            Locale defaultLocale = StringUtils.hasText(properties.getDefaultLocale())
                ? Locale.forLanguageTag(properties.getDefaultLocale().replace('_', '-'))
                : Locale.getDefault();
            return new ParamHeaderLocaleResolver(properties.getParamName(), properties.getHeaderName(), defaultLocale);
        }
    }
}
