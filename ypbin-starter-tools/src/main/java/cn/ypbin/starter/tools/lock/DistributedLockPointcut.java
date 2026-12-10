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

import cn.ypbin.starter.tools.support.AopAnnotationResolver;
import java.lang.reflect.Method;
import org.springframework.aop.support.StaticMethodMatcherPointcut;

/**
 * {@link DistributedLock} 切点。
 *
 * <p>用「解析注解」而非 AspectJ {@code @annotation} 表达式匹配：注解挂在接口方法上、
 * 调用方持有 JDK 动态代理时也能命中，避免「注解在接口上 → 切面不织入 → 分布式锁静默失效」。</p>
 *
 * @author wenbin
 * @since 2026-12-10
 */
public class DistributedLockPointcut extends StaticMethodMatcherPointcut {

    @Override
    public boolean matches(Method method, Class<?> targetClass) {
        return AopAnnotationResolver.resolveAnnotation(method, targetClass, DistributedLock.class) != null;
    }
}
