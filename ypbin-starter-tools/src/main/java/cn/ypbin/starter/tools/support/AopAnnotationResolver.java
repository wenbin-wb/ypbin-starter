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
package cn.ypbin.starter.tools.support;

import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import org.jspecify.annotations.Nullable;
import org.springframework.aop.support.AopUtils;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.util.ClassUtils;

/**
 * 注解解析工具：按「最具体方法 → 目标类 → 接口方法 → 接口类」逐层解析生效注解。
 *
 * <p><strong>为什么需要它</strong>：AspectJ 的 {@code @annotation}/{@code @within} 切入点按
 * <b>被调用的实现方法</b>匹配。注解只挂在接口方法或接口类上、调用方持有 JDK 动态代理时，
 * 实现方法上没有注解，切面<b>完全不织入</b>——限流/幂等/分布式锁静默失效且无任何报错。
 * 用本工具解析后交给自定义切点（如 {@code RateLimitPointcut}），两种代理模式行为一致。</p>
 *
 * <p>逐层顺序保证「最具体的方法声明优先」：实现类方法上的注解压过目标类上的注解，
 * 目标类注解压过接口方法，接口方法压过接口类。</p>
 *
 * @author wenbin
 * @since 2026-12-10
 */
public final class AopAnnotationResolver {

    private AopAnnotationResolver() {
    }

    /**
     * 解析生效的注解。
     *
     * @param method         调用方看到的方法（JDK 代理下通常是接口方法）
     * @param targetClass    目标类（可能为代理类，也可能为 {@code null}）
     * @param annotationType 注解类型
     * @param <A>            注解类型泛型
     * @return 生效注解；未找到时为 {@code null}
     */
    @Nullable
    public static <A extends Annotation> A resolveAnnotation(Method method, @Nullable Class<?> targetClass,
                                                             Class<A> annotationType) {
        if (targetClass == null) {
            return AnnotatedElementUtils.findMergedAnnotation(method, annotationType);
        }
        Class<?> userClass = ClassUtils.getUserClass(targetClass);
        Method specific = AopUtils.getMostSpecificMethod(method, userClass);
        A onSpecific = AnnotatedElementUtils.findMergedAnnotation(specific, annotationType);
        if (onSpecific != null) {
            return onSpecific;
        }
        A onClass = AnnotatedElementUtils.findMergedAnnotation(userClass, annotationType);
        if (onClass != null) {
            return onClass;
        }
        for (Class<?> iface : ClassUtils.getAllInterfacesForClassAsSet(userClass)) {
            A onInterfaceClass = AnnotatedElementUtils.findMergedAnnotation(iface, annotationType);
            if (onInterfaceClass != null) {
                return onInterfaceClass;
            }
            try {
                Method interfaceMethod = iface.getMethod(method.getName(), method.getParameterTypes());
                A onInterfaceMethod = AnnotatedElementUtils.findMergedAnnotation(interfaceMethod, annotationType);
                if (onInterfaceMethod != null) {
                    return onInterfaceMethod;
                }
            } catch (NoSuchMethodException ignored) {
                // 控制流而非异常：该接口没有同名同参方法（如方法来自其它父接口），继续查找下一个接口
            }
        }
        return null;
    }
}
