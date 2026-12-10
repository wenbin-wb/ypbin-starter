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

import cn.ypbin.starter.tenant.core.TenantContext;
import org.aopalliance.intercept.MethodInterceptor;
import org.aopalliance.intercept.MethodInvocation;
import org.aspectj.lang.ProceedingJoinPoint;
import org.jspecify.annotations.Nullable;

/**
 * 忽略租户切面。
 *
 * <p>拦截 {@code @TenantIgnore} 标注的方法或类，在其执行期间激活忽略租户作用域，
 * 使租户行处理器临时放行。</p>
 *
 * <p><b>为什么不用 {@code @Around("@annotation(..) || @within(..)")}</b>：AspectJ 的注解切入点按
 * <b>被调用的实现方法</b>匹配，{@code @within} 还只认目标类。注解只挂在接口方法或接口类上、
 * 调用方持有 JDK 动态代理时，切面<b>完全不织入</b>——跨租户查询被拼上租户条件（查不到数据），
 * 且没有任何报错。改为自定义切点（{@link TenantIgnorePointcut}）+ {@link MethodInterceptor}，
 * 按「实现方法 → 目标类 → 接口方法 → 接口类」逐层解析注解，两种代理模式行为一致。</p>
 *
 * <p><b>为什么不复用 tools 模块的注解解析工具</b>：{@code TenantIgnoreAspect} 只需要「是否命中」，
 * 不需要读取注解属性；而 {@code ypbin-starter-tools} 与租户扩展之间没有依赖关系，为一份
 * 十几行的解析逻辑新增模块依赖会把 tools 的整体能力（含限流存储、加解密、CSV）绑进租户模块的
 * 消费面。故本模块自带一份等价的最小实现（{@link TenantIgnorePointcut#resolveAnnotation}），
 * 与 datapermission 模块自持解析逻辑的既有做法一致。</p>
 *
 * @author wenbin
 * @since 2026-07-30
 */
public class TenantIgnoreAspect implements MethodInterceptor {

    /**
     * 兼容 AspectJ 调用方式的入口（历史签名）。
     *
     * @param point 连接点
     * @return 方法返回值
     * @throws Throwable 目标方法抛出的异常
     */
    @Nullable
    public Object around(ProceedingJoinPoint point) throws Throwable {
        return proceed(point::proceed);
    }

    @Override
    @Nullable
    public Object invoke(MethodInvocation invocation) throws Throwable {
        return proceed(invocation::proceed);
    }

    /**
     * 两种入口共用的业务逻辑：执行期间激活忽略租户作用域，退出时恢复。
     *
     * @param proceeding 目标方法执行入口（AspectJ 或 AOP Alliance）
     * @return 方法返回值
     * @throws Throwable 目标方法抛出的异常
     */
    @Nullable
    private Object proceed(ProceedingJoinPointLike proceeding) throws Throwable {
        TenantContext.enterIgnore();
        try {
            return proceeding.proceed();
        } finally {
            TenantContext.exitIgnore();
        }
    }

    /**
     * 可执行的方法体抽象：屏蔽 AspectJ 与 AOP Alliance 两种调用入口的差异。
     */
    @FunctionalInterface
    private interface ProceedingJoinPointLike {

        @Nullable
        Object proceed() throws Throwable;
    }
}
