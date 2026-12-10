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
package cn.ypbin.starter.tools.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cn.ypbin.starter.tools.idempotent.Idempotent;
import cn.ypbin.starter.tools.idempotent.IdempotentException;
import cn.ypbin.starter.tools.idempotent.IdempotentPointcut;
import cn.ypbin.starter.tools.limiter.InMemoryRateLimiterStore;
import cn.ypbin.starter.tools.limiter.RateLimit;
import cn.ypbin.starter.tools.limiter.RateLimitAspect;
import cn.ypbin.starter.tools.limiter.RateLimitException;
import cn.ypbin.starter.tools.limiter.RateLimitPointcut;
import cn.ypbin.starter.tools.lock.DistributedLock;
import cn.ypbin.starter.tools.lock.DistributedLockPointcut;
import cn.ypbin.starter.tools.lock.LockService;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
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
 * 限流 / 幂等 / 分布式锁：真实自动配置 + JDK 动态代理的织入验证（issue #198 回归）。
 *
 * <p><b>为什么必须走真实自动配置</b>：本仓踩过的坑是「条件注解求值顺序 + 退让 + 编程式替换」共同决定
 * 切面是否真的被装配，只读源码会得出相反结论。这里用 {@link ApplicationContextRunner} 装配
 * {@link ToolsAutoConfiguration}，再断言三件事：</p>
 * <ul>
 *   <li>顾问 Bean 与切点类型真的注册（否则注解永远不被匹配）；</li>
 *   <li>注解只挂在接口方法上、调用方持有 JDK 代理时，三个切面的业务效果真实发生
 *       （加锁/释放、超限拒绝、重复提交拒绝）；</li>
 *   <li>宿主自定义切面 Bean 仍然覆盖自动配置的切面（{@code @ConditionalOnMissingBean} 未失效）。</li>
 * </ul>
 *
 * @author wenbin
 * @since 2026-12-10
 */
class ToolsAspectWeavingAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(ToolsAutoConfiguration.class));

    /** 注解只挂在接口方法上的下单接口。 */
    interface OrderApi {

        @DistributedLock(key = "auto-weave-lock", waitTime = 0)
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

    /** 注解只挂在接口方法上的短信接口，count=1 使第二次调用必然超限。 */
    interface SmsApi {

        @RateLimit(key = "auto-weave-rate", window = 60, count = 1, byIp = false)
        String send();
    }

    static class SmsApiImpl implements SmsApi {

        @Override
        public String send() {
            return "ok";
        }
    }

    /** 注解只挂在接口方法上的支付接口。 */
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

    /** 记录 tryLock/unlock 调用的假锁（通过宿主 Bean 覆盖内存兜底）。 */
    static class RecordingLockService implements LockService {

        private final AtomicInteger tryCount = new AtomicInteger();

        private final AtomicInteger unlockCount = new AtomicInteger();

        @Override
        public boolean tryLock(String key, String owner, Duration ttl) {
            tryCount.incrementAndGet();
            return true;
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

    @Configuration(proxyBeanMethods = false)
    @EnableAspectJAutoProxy(proxyTargetClass = false)
    static class JdkProxyConfig {

        @Bean
        RecordingLockService recordingLockService() {
            return new RecordingLockService();
        }

        @Bean
        OrderApi orderApi() {
            return new OrderApiImpl();
        }

        @Bean
        SmsApi smsApi() {
            return new SmsApiImpl();
        }

        @Bean
        PaymentApi paymentApi() {
            return new PaymentApiImpl();
        }
    }

    @Test
    void registersAdvisorPerAspect() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(assertPointcut(context.getBean("rateLimitAdvisor", Advisor.class)))
                .isInstanceOf(RateLimitPointcut.class);
            assertThat(assertPointcut(context.getBean("idempotentAdvisor", Advisor.class)))
                .isInstanceOf(IdempotentPointcut.class);
            assertThat(assertPointcut(context.getBean("distributedLockAdvisor", Advisor.class)))
                .isInstanceOf(DistributedLockPointcut.class);
        });
    }

    @Test
    void jdkProxyWeavingWorksThroughRealAutoConfiguration() {
        runner.withUserConfiguration(JdkProxyConfig.class)
            .run(context -> {
                assertThat(context).hasNotFailed();

                OrderApi order = context.getBean(OrderApi.class);
                assertThat(AopUtils.isJdkDynamicProxy(order)).as("前置条件：订单接口必须是 JDK 代理").isTrue();
                assertThat(order.submit()).isEqualTo("done");
                RecordingLockService lock = context.getBean(RecordingLockService.class);
                assertThat(lock.tryCount).as("接口方法上的 @DistributedLock 必须真实加锁一次").hasValue(1);
                assertThat(lock.unlockCount).as("加锁后必须释放一次").hasValue(1);

                SmsApi sms = context.getBean(SmsApi.class);
                assertThat(AopUtils.isJdkDynamicProxy(sms)).as("前置条件：短信接口必须是 JDK 代理").isTrue();
                assertThat(sms.send()).as("窗口内第一次调用必须放行").isEqualTo("ok");
                assertThatThrownBy(sms::send)
                    .as("接口方法上的 @RateLimit 必须真实计数：第二次调用应被拒绝")
                    .isInstanceOf(RateLimitException.class);

                PaymentApi payment = context.getBean(PaymentApi.class);
                assertThat(AopUtils.isJdkDynamicProxy(payment)).as("前置条件：支付接口必须是 JDK 代理").isTrue();
                assertThat(payment.pay("order-1")).isEqualTo("paid:order-1");
                assertThatThrownBy(() -> payment.pay("order-1"))
                    .as("接口方法上的 @Idempotent 必须真实占位：同键第二次调用应被拒绝")
                    .isInstanceOf(IdempotentException.class);
            });
    }

    @Test
    void hostProvidedAspectBeanWinsOverAutoConfiguration() {
        RateLimitAspect custom = new RateLimitAspect(new InMemoryRateLimiterStore());
        runner.withBean("customRateLimitAspect", RateLimitAspect.class, () -> custom)
            .run(context -> {
                assertThat(context).hasNotFailed();
                assertThat(context.getBean(RateLimitAspect.class))
                    .as("宿主自定义切面必须覆盖自动配置的切面 Bean")
                    .isSameAs(custom);
                assertThat(context.getBean("rateLimitAdvisor", Advisor.class))
                    .as("顾问必须复用宿主提供的切面，而不是另建一个")
                    .isInstanceOfSatisfying(DefaultPointcutAdvisor.class,
                        advisor -> assertThat(advisor.getAdvice()).isSameAs(custom));
            });
    }

    private static Object assertPointcut(Advisor advisor) {
        assertThat(advisor).isInstanceOf(DefaultPointcutAdvisor.class);
        return ((DefaultPointcutAdvisor) advisor).getPointcut();
    }
}
