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
package cn.ypbin.starter.tenant.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;

import cn.ypbin.starter.tenant.annotation.TenantIgnore;
import cn.ypbin.starter.tenant.aspect.TenantIgnoreAspect;
import cn.ypbin.starter.tenant.aspect.TenantIgnorePointcut;
import cn.ypbin.starter.tenant.core.TenantContext;
import org.junit.jupiter.api.Test;
import org.springframework.aop.Advisor;
import org.springframework.aop.support.AopUtils;
import org.springframework.aop.support.DefaultPointcutAdvisor;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.EnableAspectJAutoProxy;

/**
 * 忽略租户切面：真实自动配置 + JDK 动态代理的织入验证（issue #198 回归）。
 *
 * <p>断言覆盖两件事：{@link TenantIgnoreAspect} / 顾问 Bean 真的被自动配置装配；注解只挂在
 * 接口方法或接口类上、调用方持有 JDK 代理时，忽略租户作用域真实生效（执行期间
 * {@link TenantContext#isIgnored()} 为 true，退出后恢复 false）。</p>
 *
 * @author wenbin
 * @since 2026-12-10
 */
class TenantIgnoreWeavingAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(TenantAutoConfiguration.class))
        .withPropertyValues("ypbin.tenant.enabled=true");

    /** 注解只挂在接口方法上。 */
    interface ReportApi {

        @TenantIgnore
        boolean crossTenantQuery();
    }

    static class ReportApiImpl implements ReportApi {

        @Override
        public boolean crossTenantQuery() {
            return TenantContext.isIgnored();
        }
    }

    /** 注解挂在接口类上。 */
    @TenantIgnore
    interface AdminApi {

        boolean fullTableScan();
    }

    static class AdminApiImpl implements AdminApi {

        @Override
        public boolean fullTableScan() {
            return TenantContext.isIgnored();
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAspectJAutoProxy(proxyTargetClass = false)
    static class JdkProxyConfig {

        @Bean
        ReportApi reportApi() {
            return new ReportApiImpl();
        }

        @Bean
        AdminApi adminApi() {
            return new AdminApiImpl();
        }
    }

    @Test
    void registersAdvisorForTenantIgnoreAspect() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(TenantIgnoreAspect.class);
            assertThat(context.getBean("tenantIgnoreAdvisor", Advisor.class))
                .isInstanceOfSatisfying(DefaultPointcutAdvisor.class, advisor ->
                    assertThat(advisor.getPointcut()).isInstanceOf(TenantIgnorePointcut.class));
        });
    }

    @Test
    void jdkProxyWeavingWorksThroughRealAutoConfiguration() {
        runner.withUserConfiguration(JdkProxyConfig.class)
            .run(context -> {
                assertThat(context).hasNotFailed();

                ReportApi report = context.getBean(ReportApi.class);
                assertThat(AopUtils.isJdkDynamicProxy(report)).as("前置条件：报表接口必须是 JDK 代理").isTrue();
                assertThat(report.crossTenantQuery())
                    .as("接口方法上的 @TenantIgnore 必须在执行期间激活忽略租户")
                    .isTrue();
                assertThat(TenantContext.isIgnored()).as("方法退出后必须恢复").isFalse();

                AdminApi admin = context.getBean(AdminApi.class);
                assertThat(AopUtils.isJdkDynamicProxy(admin)).as("前置条件：后台接口必须是 JDK 代理").isTrue();
                assertThat(admin.fullTableScan())
                    .as("接口类上的 @TenantIgnore 必须对该接口所有方法生效")
                    .isTrue();
                assertThat(TenantContext.isIgnored()).as("方法退出后必须恢复").isFalse();
            });
    }
}
