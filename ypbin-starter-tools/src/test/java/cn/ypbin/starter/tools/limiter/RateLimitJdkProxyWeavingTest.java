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
package cn.ypbin.starter.tools.limiter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import org.springframework.aop.support.AopUtils;
import org.springframework.aop.support.DefaultPointcutAdvisor;

/**
 * 「注解挂在接口方法 × 调用方持有 JDK 动态代理」的织入用例（issue #198）。
 *
 * <p>断言落在限流的可观测效果：窗口内第二次调用必须被拒绝。若切面未织入，第二次调用会静默放行
 * ——限流形同虚设。</p>
 *
 * @author wenbin
 * @since 2026-12-10
 */
class RateLimitJdkProxyWeavingTest {

    /** 注解只挂在接口方法上，且 count=1 使第二次调用必然超限。 */
    interface SmsApi {

        @RateLimit(key = "weave-rate", window = 60, count = 1, byIp = false)
        String send();
    }

    static class SmsApiImpl implements SmsApi {

        @Override
        public String send() {
            return "ok";
        }
    }

    @Test
    void interfaceMethodAnnotationShouldBeWovenUnderJdkProxy() {
        RateLimiterStore store = new InMemoryRateLimiterStore();
        AspectJProxyFactory factory = new AspectJProxyFactory(new SmsApiImpl());
        factory.setInterfaces(SmsApi.class);
        factory.setProxyTargetClass(false);
        factory.addAdvisor(new DefaultPointcutAdvisor(new RateLimitPointcut(), new RateLimitAspect(store)));
        SmsApi proxy = factory.getProxy();

        assertThat(AopUtils.isJdkDynamicProxy(proxy)).as("前置条件：必须是 JDK 动态代理").isTrue();

        assertThat(proxy.send()).as("窗口内第一次调用必须放行").isEqualTo("ok");
        assertThatThrownBy(proxy::send)
            .as("接口方法上的 @RateLimit 必须真实计数：第二次调用应被拒绝")
            .isInstanceOf(RateLimitException.class)
            .hasMessageContaining("频繁");
    }
}
