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

import cn.ypbin.starter.tools.support.AopAnnotationResolver;
import cn.ypbin.starter.tools.support.SpelKeyResolver;
import java.lang.reflect.Method;
import java.time.Duration;
import java.util.UUID;
import org.aopalliance.intercept.MethodInterceptor;
import org.aopalliance.intercept.MethodInvocation;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.reflect.MethodSignature;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.aop.support.AopUtils;

/**
 * 幂等切面。
 *
 * <p>拦截 {@link Idempotent} 方法，占位成功放行，命中重复抛 {@link IdempotentException}。
 * 幂等键支持 SpEL；未指定时用「目标类名 + 方法名 + 参数<strong>值</strong>指纹」（{@link ArgumentFingerprint}）。</p>
 *
 * <p><b>为什么不用 {@code @Around("@annotation(..)")}</b>：AspectJ 的注解切入点按<b>被调用的实现方法</b>
 * 匹配。注解只挂在接口方法上、调用方持有 JDK 动态代理时，实现方法上没有注解，切面<b>完全不织入</b>
 * ——不占位、不拦截，重复提交静默通过且无报错。改为自定义切点（{@link IdempotentPointcut}）
 * + {@link MethodInterceptor}，按「实现方法 → 目标类 → 接口方法 → 接口类」逐层解析注解
 * （{@link AopAnnotationResolver}），两种代理模式行为一致。</p>
 *
 * <p><strong>为什么不用 {@code Arrays.deepHashCode(args)}</strong>：它只对数组元素调用 {@code hashCode()}，
 * 而按本仓规范 Req/Resp DTO 一律 {@code @Getter @Setter}（不带 {@code equals}/{@code hashCode}），
 * 于是两次内容完全相同的请求会得到不同的键——幂等注解形同虚设。{@link ArgumentFingerprint} 按字段值展开，
 * 使「内容相同」稳定映射到同一个键。</p>
 *
 * <p><strong>用户维度边界</strong>：本模块（tools）不依赖 security，无法在默认键中自动拼入当前
 * 用户维度——同一窗口内不同用户对同参方法的调用会互相拦截。需要在用户间隔离防重的场景，
 * 由宿主在 {@link Idempotent#key()} 的 SpEL 中显式带上用户维度（如 {@code #userId} 或当前用户标识）。</p>
 *
 * @author wenbin
 * @since 2026-07-30
 */
public class IdempotentAspect implements MethodInterceptor {

    private static final Logger log = LoggerFactory.getLogger(IdempotentAspect.class);

    private final IdempotentStore store;

    public IdempotentAspect(IdempotentStore store) {
        this.store = store;
    }

    /**
     * 兼容 AspectJ 调用方式的入口（历史签名）。
     *
     * @param point 连接点
     * @return 方法返回值
     * @throws Throwable 目标方法抛出的异常
     */
    @Nullable
    public Object around(ProceedingJoinPoint point) throws Throwable {
        Method method = ((MethodSignature) point.getSignature()).getMethod();
        Object target = point.getTarget();
        return proceed(point::proceed, method, targetClassOf(target), point.getArgs());
    }

    /**
     * AspectJ 调用入口（历史签名，仅为公开 API 向后兼容保留）。
     *
     * <p>本类已不再标注 {@code @Aspect}，织入由切点（StaticMethodMatcherPointcut）+
     * MethodInterceptor 提供；直接调用本方法仍按传入注解执行同一套逻辑。</p>
     *
     * @param point 连接点
     * @param idempotent 注解实例
     * @return 方法返回值
     * @throws Throwable 目标方法抛出的异常
     * @deprecated 4.4.2 起改用 {@link #invoke(MethodInvocation)}（Advisor 织入），本方法仅保留签名
     */
    @Deprecated(since = "4.4.2", forRemoval = false)
    @Nullable
    public Object around(ProceedingJoinPoint point, Idempotent idempotent) throws Throwable {
        return proceed(point::proceed, ((MethodSignature) point.getSignature()).getMethod(),
            point.getTarget() == null ? null : point.getTarget().getClass(), point.getArgs());
    }

    @Override
    @Nullable
    public Object invoke(MethodInvocation invocation) throws Throwable {
        Object target = invocation.getThis();
        return proceed(invocation::proceed, invocation.getMethod(), targetClassOf(target), invocation.getArguments());
    }

    /**
     * 两种入口共用的业务逻辑。
     *
     * @param proceeding   目标方法执行入口（AspectJ 或 AOP Alliance）
     * @param method       调用方看到的方法（JDK 代理下通常是接口方法）
     * @param targetClass  目标类（可能为 {@code null}）
     * @param args         方法实参
     * @return 方法返回值
     * @throws Throwable 目标方法抛出的异常
     */
    @Nullable
    private Object proceed(ProceedingJoinPointLike proceeding, Method method, @Nullable Class<?> targetClass,
                           Object[] args) throws Throwable {
        Idempotent idempotent = AopAnnotationResolver.resolveAnnotation(method, targetClass, Idempotent.class);
        if (idempotent == null) {
            log.warn("[ypbin-starter] 切点命中但无法解析 @Idempotent，已按放行处理（请检查代理类型与注解放置位置）："
                + "method={}", method.getName());
            return proceeding.proceed();
        }
        if (idempotent.interval() <= 0) {
            // interval<=0 时占位键立即过期，幂等形同虚设（内存实现下每次都放行），必须显式失败
            throw new IllegalArgumentException("@Idempotent.interval 必须 >= 1 秒（当前 "
                + idempotent.interval() + "）：窗口为 0 会让占位立即过期，幂等失效");
        }
        String key = buildKey(idempotent, method, targetClass, args);
        // 属主标识：释放时必须核对，避免业务耗时超过窗口、占位已被下一个请求重新占用时
        // 误删他人的占位（那会让第三个请求与第二个并发执行，正是幂等要防的事）
        String owner = UUID.randomUUID().toString();
        if (!store.tryAcquire(key, Duration.ofSeconds(idempotent.interval()), owner)) {
            throw new IdempotentException(idempotent.message());
        }
        try {
            return proceeding.proceed();
        } catch (Throwable e) {
            // 业务执行失败：释放占位键，允许客户端立即重试（成功路径保留窗口防重复提交）；
            // 释放失败只告警（占位会在窗口到期后自动过期），不掩盖业务异常
            try {
                store.release(key, owner);
            } catch (RuntimeException releaseException) {
                log.warn("[ypbin-starter] 幂等占位释放失败，等待窗口到期自动释放：{}", key, releaseException);
            }
            throw e;
        }
    }

    /**
     * 构造幂等键。
     *
     * @param idempotent  注解
     * @param method      调用方看到的方法
     * @param targetClass 目标类
     * @param args        方法实参
     * @return 幂等键
     */
    private String buildKey(Idempotent idempotent, Method method, @Nullable Class<?> targetClass, Object[] args) {
        String suffix;
        String rawKey = idempotent.key();
        if (rawKey.isBlank()) {
            // 用目标类（非代理类）+ 方法 + 参数值指纹
            suffix = targetClassName(targetClass, method) + "#" + method.getName()
                + ":" + ArgumentFingerprint.of(args);
        } else {
            suffix = SpelKeyResolver.resolve(rawKey, method, args);
        }
        return "ypbin:idem:" + suffix;
    }

    /**
     * 取用于幂等键的类名。
     *
     * @param targetClass 目标类；可能为 {@code null}（仅 AspectJ 兼容入口在无目标对象时出现）
     * @param method      调用方看到的方法
     * @return 类名
     */
    private static String targetClassName(@Nullable Class<?> targetClass, Method method) {
        return targetClass == null ? method.getDeclaringClass().getName() : targetClass.getName();
    }

    /**
     * 取目标类（剥离 CGLIB/JDK 代理包装）。
     *
     * @param target 目标对象；可能为 {@code null}
     * @return 目标类；目标对象为 {@code null} 时返回 {@code null}
     */
    @Nullable
    private static Class<?> targetClassOf(@Nullable Object target) {
        return target == null ? null : AopUtils.getTargetClass(target);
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
