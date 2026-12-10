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
package cn.ypbin.starter.tools.lock;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import org.springframework.aop.support.AopUtils;
import org.springframework.aop.support.DefaultPointcutAdvisor;

/**
 * 「注解挂在接口方法 × 调用方持有 JDK 动态代理」的织入用例（issue #198）。
 *
 * <p>注解只出现在接口方法上、实现类方法上没有注解。AspectJ 的 {@code @annotation} 按<b>实现方法</b>
 * 匹配，因此旧实现下切面完全不织入：不加锁、不释放，且没有任何报错。断言必须落在可观测的副作用
 * （加锁/释放调用次数、业务方法执行次数），不能只断言「没抛异常」。</p>
 *
 * @author wenbin
 * @since 2026-12-10
 */
class DistributedLockJdkProxyWeavingTest {

    /** 注解只挂在接口方法上。 */
    interface OrderApi {

        @DistributedLock(key = "weave-lock", waitTime = 0)
        String submit();
    }

    static class OrderApiImpl implements OrderApi {

        private int executed;

        @Override
        public String submit() {
            executed++;
            return "done";
        }
    }

    /** 记录 tryLock/unlock 调用的假锁。 */
    static class RecordingLockService implements LockService {

        private final AtomicInteger tryCount = new AtomicInteger();

        private final AtomicInteger unlockCount = new AtomicInteger();

        private final boolean grant;

        RecordingLockService(boolean grant) {
            this.grant = grant;
        }

        @Override
        public boolean tryLock(String key, String owner, Duration ttl) {
            tryCount.incrementAndGet();
            return grant;
        }

        @Override
        public boolean renew(String key, String owner, Duration ttl) {
            return true;
        }

        @Override
        public boolean unlock(String key, String owner) {
            unlockCount.incrementAndGet();
            return true;
        }
    }

    @Test
    void interfaceMethodAnnotationShouldBeWovenUnderJdkProxy() {
        RecordingLockService lock = new RecordingLockService(true);
        OrderApiImpl target = new OrderApiImpl();
        AspectJProxyFactory factory = new AspectJProxyFactory(target);
        factory.setInterfaces(OrderApi.class);
        factory.setProxyTargetClass(false);
        factory.addAdvisor(new DefaultPointcutAdvisor(new DistributedLockPointcut(),
            new DistributedLockAspect(lock, new ManualLockRenewalScheduler())));
        OrderApi proxy = factory.getProxy();

        assertThat(AopUtils.isJdkDynamicProxy(proxy)).as("前置条件：必须是 JDK 动态代理").isTrue();
        assertThat(proxy.submit()).isEqualTo("done");

        assertThat(lock.tryCount.get()).as("接口方法上的 @DistributedLock 必须真实加锁一次").isEqualTo(1);
        assertThat(lock.unlockCount.get()).as("加锁后必须释放一次（否则锁会泄漏到 TTL 到期）").isEqualTo(1);
        assertThat(target.executed).as("业务方法必须执行一次").isEqualTo(1);
    }
}
