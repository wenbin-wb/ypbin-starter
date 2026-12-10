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

import cn.ypbin.starter.tenant.annotation.TenantIgnore;
import java.lang.reflect.Method;
import org.jspecify.annotations.Nullable;
import org.springframework.aop.support.AopUtils;
import org.springframework.aop.support.StaticMethodMatcherPointcut;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.util.ClassUtils;

/**
 * {@link TenantIgnore} 切点。
 *
 * <p>用「解析注解」而非 AspectJ 注解表达式匹配：注解挂在接口方法或接口类上、调用方持有 JDK 代理时
 * 也能命中，避免「注解在接口上 → 切面不织入 → 忽略租户静默失效」。</p>
 *
 * <p><b>为什么解析逻辑在本模块内自带一份</b>：租户扩展不依赖 {@code ypbin-starter-tools}（两者是平行的
 * 可选能力，租户模块只需「注解是否命中」这一最小信息）；为复用而新增跨模块依赖会把 tools 的整体
 * 依赖面（限流存储、加解密、CSV、可选 Redis）带进租户消费方。故本类内置与 tools
 * {@code AopAnnotationResolver} 等价的最小实现，逐层顺序保持「实现方法 → 目标类 → 接口方法 → 接口类」。
 * 同理，不为复用去改动 datapermission 模块（它不在本次修复范围）。</p>
 *
 * @author wenbin
 * @since 2026-12-10
 */
public class TenantIgnorePointcut extends StaticMethodMatcherPointcut {

    @Override
    public boolean matches(Method method, Class<?> targetClass) {
        return resolveAnnotation(method, targetClass) != null;
    }

    /**
     * 解析生效的 {@link TenantIgnore} 注解：最具体方法 → 目标类 → 接口方法 → 接口类。
     *
     * @param method      调用方看到的方法（JDK 代理下通常是接口方法）
     * @param targetClass 目标类（可能为代理类，也可能为 {@code null}）
     * @return 生效注解；未找到时为 {@code null}
     */
    @Nullable
    public static TenantIgnore resolveAnnotation(Method method, @Nullable Class<?> targetClass) {
        if (targetClass == null) {
            return AnnotatedElementUtils.findMergedAnnotation(method, TenantIgnore.class);
        }
        Class<?> userClass = ClassUtils.getUserClass(targetClass);
        Method specific = AopUtils.getMostSpecificMethod(method, userClass);
        TenantIgnore onSpecific = AnnotatedElementUtils.findMergedAnnotation(specific, TenantIgnore.class);
        if (onSpecific != null) {
            return onSpecific;
        }
        TenantIgnore onClass = AnnotatedElementUtils.findMergedAnnotation(userClass, TenantIgnore.class);
        if (onClass != null) {
            return onClass;
        }
        for (Class<?> iface : ClassUtils.getAllInterfacesForClassAsSet(userClass)) {
            TenantIgnore onInterfaceClass = AnnotatedElementUtils.findMergedAnnotation(iface, TenantIgnore.class);
            if (onInterfaceClass != null) {
                return onInterfaceClass;
            }
            try {
                Method interfaceMethod = iface.getMethod(method.getName(), method.getParameterTypes());
                TenantIgnore onInterfaceMethod =
                    AnnotatedElementUtils.findMergedAnnotation(interfaceMethod, TenantIgnore.class);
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
