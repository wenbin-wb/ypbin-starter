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
package cn.ypbin.starter.tools.idempotent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import org.springframework.aop.support.AopUtils;
import org.springframework.aop.support.DefaultPointcutAdvisor;

/**
 * 「注解挂在接口方法 × 调用方持有 JDK 动态代理」的织入用例（issue #198）。
 *
 * <p>断言落在幂等的可观测效果：同键第二次调用必须被拒绝。若切面未织入，重复提交会静默通过
 * ——幂等形同虚设。</p>
 *
 * @author wenbin
 * @since 2026-12-10
 */
class IdempotentJdkProxyWeavingTest {

    /** 注解只挂在接口方法上。 */
    interface PaymentApi {

        @Idempotent(key = "#orderNo", interval = 60)
        String pay(String orderNo);
    }

    static class PaymentApiImpl implements PaymentApi {

        @Override
        public String pay(String orderNo) {
            return "paid:" + orderNo;
        }
    }

    @Test
    void interfaceMethodAnnotationShouldBeWovenUnderJdkProxy() {
        IdempotentStore store = new InMemoryIdempotentStore();
        AspectJProxyFactory factory = new AspectJProxyFactory(new PaymentApiImpl());
        factory.setInterfaces(PaymentApi.class);
        factory.setProxyTargetClass(false);
        factory.addAdvisor(new DefaultPointcutAdvisor(new IdempotentPointcut(), new IdempotentAspect(store)));
        PaymentApi proxy = factory.getProxy();

        assertThat(AopUtils.isJdkDynamicProxy(proxy)).as("前置条件：必须是 JDK 动态代理").isTrue();

        assertThat(proxy.pay("order-1")).isEqualTo("paid:order-1");
        assertThatThrownBy(() -> proxy.pay("order-1"))
            .as("接口方法上的 @Idempotent 必须真实占位：同键第二次调用应被拒绝")
            .isInstanceOf(IdempotentException.class)
            .hasMessageContaining("重复");
    }
}
