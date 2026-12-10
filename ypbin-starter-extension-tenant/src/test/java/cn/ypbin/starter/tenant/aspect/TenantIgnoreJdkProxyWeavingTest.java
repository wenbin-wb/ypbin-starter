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
package cn.ypbin.starter.tenant.aspect;

import static org.assertj.core.api.Assertions.assertThat;

import cn.ypbin.starter.tenant.annotation.TenantIgnore;
import cn.ypbin.starter.tenant.core.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.Advisor;
import org.springframework.aop.support.AopUtils;
import org.springframework.aop.support.DefaultPointcutAdvisor;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.EnableAspectJAutoProxy;

/**
 * 「注解挂在接口（方法/类）× 调用方持有 JDK 动态代理」的织入用例（issue #198）。
 *
 * <p>断言落在租户忽略的可观测效果：方法执行期间 {@link TenantContext#isIgnored()} 必须为 true，
 * 退出后恢复 false。若切面未织入，跨租户查询会被租户行拦截器拼上租户条件（查不到数据）且无报错。</p>
 *
 * @author wenbin
 * @since 2026-12-10
 */
class TenantIgnoreJdkProxyWeavingTest {

    private AnnotationConfigApplicationContext ctx;

    @BeforeEach
    void setUp() {
        ctx = new AnnotationConfigApplicationContext(Config.class);
    }

    @AfterEach
    void tearDown() {
        if (ctx != null) {
            ctx.close();
        }
    }

    /** 注解只挂在接口方法上。 */
    interface ReportApi {

        @TenantIgnore
        boolean crossTenantQuery();

        boolean normalQuery();
    }

    static class ReportApiImpl implements ReportApi {

        @Override
        public boolean crossTenantQuery() {
            return TenantContext.isIgnored();
        }

        @Override
        public boolean normalQuery() {
            return TenantContext.isIgnored();
        }
    }

    /** 注解挂在接口类上：该接口所有方法都应激活忽略。 */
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

    @EnableAspectJAutoProxy(proxyTargetClass = false)
    static class Config {

        @Bean
        TenantIgnoreAspect tenantIgnoreAspect() {
            return new TenantIgnoreAspect();
        }

        @Bean
        Advisor tenantIgnoreAdvisor(TenantIgnoreAspect aspect) {
            return new DefaultPointcutAdvisor(new TenantIgnorePointcut(), aspect);
        }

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
    void interfaceMethodAnnotationShouldBeWovenUnderJdkProxy() {
        ReportApi api = ctx.getBean(ReportApi.class);
        assertThat(AopUtils.isJdkDynamicProxy(api)).as("前置条件：必须是 JDK 动态代理").isTrue();

        assertThat(TenantContext.isIgnored()).isFalse();
        assertThat(api.crossTenantQuery())
            .as("接口方法上的 @TenantIgnore 必须在执行期间激活忽略租户")
            .isTrue();
        assertThat(TenantContext.isIgnored()).as("方法退出后必须恢复").isFalse();
        assertThat(api.normalQuery()).as("未标注的方法不得被误放行").isFalse();
    }

    @Test
    void interfaceClassAnnotationShouldBeWovenUnderJdkProxy() {
        AdminApi api = ctx.getBean(AdminApi.class);
        assertThat(AopUtils.isJdkDynamicProxy(api)).as("前置条件：必须是 JDK 动态代理").isTrue();

        assertThat(api.fullTableScan())
            .as("接口类上的 @TenantIgnore 必须对该接口的所有方法生效")
            .isTrue();
        assertThat(TenantContext.isIgnored()).as("方法退出后必须恢复").isFalse();
    }
}
