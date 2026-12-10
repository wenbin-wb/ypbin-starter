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

import cn.ypbin.starter.tools.support.AopAnnotationResolver;
import cn.ypbin.starter.tools.support.RequestUtils;
import java.lang.reflect.Method;
import java.time.Duration;
import org.aopalliance.intercept.MethodInterceptor;
import org.aopalliance.intercept.MethodInvocation;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.reflect.MethodSignature;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.aop.support.AopUtils;
import org.springframework.core.DefaultParameterNameDiscoverer;
import org.springframework.core.ParameterNameDiscoverer;
import org.springframework.expression.Expression;
import org.springframework.expression.ExpressionParser;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.expression.spel.support.StandardEvaluationContext;

/**
 * 限流切面。
 *
 * <p>拦截 {@link RateLimit} 方法，按配置的窗口与阈值通过 {@link RateLimiterStore} 计数，
 * 超限抛出 {@link RateLimitException}。限流键支持 SpEL 表达式，可按方法入参（如用户 ID）
 * 动态生成。</p>
 *
 * <p><b>为什么不用 {@code @Around("@annotation(..)")}</b>：AspectJ 的注解切入点按<b>被调用的实现方法</b>
 * 匹配。注解只挂在接口方法上、调用方持有 JDK 动态代理时，实现方法上没有注解，切面<b>完全不织入</b>
 * ——不计数、不拒绝，限流静默失效且无报错。改为自定义切点（{@link RateLimitPointcut}）
 * + {@link MethodInterceptor}，按「实现方法 → 目标类 → 接口方法 → 接口类」逐层解析注解
 * （{@link AopAnnotationResolver}），两种代理模式行为一致。</p>
 *
 * <p><strong>{@code byIp} 限流的 IP 取值：</strong>默认只取真实对端地址
 * （{@code request.getRemoteAddr()}），不信任可伪造的 X-Forwarded-For 等转发头；确经可信
 * 反向代理清洗过转发头时，通过 {@code ypbin.tools.rate-limit.trust-forwarded=true} 开启。</p>
 *
 * <p><strong>配置校验</strong>：{@link RateLimit#window()} 必须 &gt;= 1 秒——window&lt;=0 会让计数键立即
 * 过期（Redis 的 {@code EXPIRE key 0} 等价于删除、内存实现的窗口也立即失效），每次请求都被当作新窗口，
 * 限流形同虚设。该配置错误在首次调用时抛 {@link IllegalArgumentException}，不做静默降级。</p>
 *
 * @author wenbin
 * @since 2026-07-30
 */
public class RateLimitAspect implements MethodInterceptor {

    private static final Logger log = LoggerFactory.getLogger(RateLimitAspect.class);

    /** 窗口下限（秒）：window &lt; 1 会让 EXPIRE 立即删键、窗口立即过期，限流形同虚设 */
    private static final int MIN_WINDOW_SECONDS = 1;

    private final RateLimiterStore store;
    private final boolean trustForwarded;
    private final ExpressionParser expressionParser = new SpelExpressionParser();
    private final ParameterNameDiscoverer parameterNameDiscoverer = new DefaultParameterNameDiscoverer();

    public RateLimitAspect(RateLimiterStore store) {
        this(store, false);
    }

    /**
     * @param store          限流计数存储
     * @param trustForwarded {@code byIp} 限流是否信任转发头（false 时只取真实对端地址，防伪造绕过）
     */
    public RateLimitAspect(RateLimiterStore store, boolean trustForwarded) {
        this.store = store;
        this.trustForwarded = trustForwarded;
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
     * @param rateLimit 注解实例
     * @return 方法返回值
     * @throws Throwable 目标方法抛出的异常
     * @deprecated 4.4.2 起改用 {@link #invoke(MethodInvocation)}（Advisor 织入），本方法仅保留签名
     */
    @Deprecated(since = "4.4.2", forRemoval = false)
    @Nullable
    public Object around(ProceedingJoinPoint point, RateLimit rateLimit) throws Throwable {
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
        RateLimit rateLimit = AopAnnotationResolver.resolveAnnotation(method, targetClass, RateLimit.class);
        if (rateLimit == null) {
            log.warn("[ypbin-starter] 切点命中但无法解析 @RateLimit，已按放行处理（请检查代理类型与注解放置位置）："
                + "method={}", method.getName());
            return proceeding.proceed();
        }
        // fail-fast：window<=0 时 Duration.ofSeconds(window) 非正，Redis 侧 EXPIRE key 0（或负数）会
        // 立即删除计数键、内存侧窗口立即过期 ⇒ 每次调用都是「新窗口」，计数器永远归零，限流形同虚设。
        // 这种配置错误必须在首次调用时就暴露，而不是静默放行所有请求。
        int windowSeconds = rateLimit.window();
        if (windowSeconds < MIN_WINDOW_SECONDS) {
            throw new IllegalArgumentException("@RateLimit.window 必须 >= " + MIN_WINDOW_SECONDS
                + " 秒（当前 " + windowSeconds + "）：window<=0 会让计数键立即过期，限流失效");
        }
        String key = buildKey(rateLimit, method, targetClass, args);
        long current = store.incrementAndGet(key, Duration.ofSeconds(windowSeconds));
        if (current > rateLimit.count()) {
            throw new RateLimitException(rateLimit.message());
        }
        return proceeding.proceed();
    }

    /**
     * 构造限流键。
     *
     * @param rateLimit   注解
     * @param method      调用方看到的方法
     * @param targetClass 目标类
     * @param args        方法实参
     * @return 限流键
     */
    private String buildKey(RateLimit rateLimit, Method method, @Nullable Class<?> targetClass, Object[] args) {
        String prefix;
        String rawKey = rateLimit.key();
        if (rawKey.isBlank()) {
            // 用目标类（而非代理类）的真实名，避免 CGLIB 代理下拿到 xxx$$SpringCGLIB$$ 名称
            prefix = targetClassName(targetClass, method) + "#" + method.getName();
        } else if (isSpel(rawKey)) {
            prefix = evaluateSpel(rawKey, method, args);
        } else {
            prefix = rawKey;
        }
        StringBuilder sb = new StringBuilder("ypbin:rate:").append(prefix);
        if (rateLimit.byIp()) {
            sb.append(':').append(RequestUtils.getClientIp(trustForwarded));
        }
        return sb.toString();
    }

    private boolean isSpel(String key) {
        // 只按**前缀**判定 SpEL：静态键里带 # 是合法写法（如 "order#create"），
        // 按 contains("#") 判定会把它送进解析器并抛 SpelParseException，且报错完全看不出原因
        return key.startsWith("#") || key.startsWith("T(");
    }

    private String evaluateSpel(String expression, Method method, Object[] args) {
        StandardEvaluationContext context = new StandardEvaluationContext();
        String[] paramNames = parameterNameDiscoverer.getParameterNames(method);
        if (paramNames != null) {
            for (int i = 0; i < paramNames.length; i++) {
                context.setVariable(paramNames[i], args[i]);
            }
        }
        Expression exp = expressionParser.parseExpression(expression);
        Object value = exp.getValue(context);
        return String.valueOf(value);
    }

    /**
     * 取用于限流键的类名。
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
