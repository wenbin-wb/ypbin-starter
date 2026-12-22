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
package cn.ypbin.starter.core.util;

import java.lang.annotation.Annotation;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * Bean 字段级差异工具（issue #256）。
 *
 * <p>对比同一类型的两个对象实例，返回「值发生了变化」的顶层字段清单。典型用途：更新接口的
 * 操作日志/审计留痕（记录改前改后）、变更对比展示、乐观更新前的前置校验。</p>
 *
 * <p><b>范围与取舍</b>：</p>
 * <ul>
 *   <li><strong>只比较顶层字段，不递归下钻</strong>：嵌套对象按 {@link Object#equals} 判定是否变化，
 *       命中时记录的是嵌套对象的引用/整体值，而不是逐层展开。递归 diff 需要处理循环引用、
 *       集合顺序、代理对象等一堆语义问题，收益远小于复杂度——需要逐层细节时由业务在自己的
 *       DTO 上再调一次本工具。</li>
 *   <li><strong>包含父类字段</strong>：沿类层级向上收集（不含 {@code Object}），跳过 {@code static}、
 *       合成字段（{@code this$0}、{@code synthetic}），兼容 Spring CGLIB/Hibernate 代理子类。</li>
 *   <li><strong>数组按内容比较</strong>：{@link Objects#deepEquals} 对数组做逐元素比较，
 *       避免「新数组实例」被误判为变更；其余类型等价于 {@link Objects#equals}。</li>
 *   <li><strong>结果不可变</strong>：返回 {@link List#copyOf} 的只读列表，元素为不可变 record。</li>
 * </ul>
 *
 * <p><b>敏感字段掩码</b>：字段标注了 {@code @Sensitive}（{@code ypbin-starter-json}）或字段名命中
 * {@code SensitiveFieldNames}（{@code ypbin-starter-log}）时，值替换为 {@link #MASK}，保证把差异
 * 写进日志/审计表时不会落地明文口令或 token。两个判据都可选：本模块不依赖 json/log，二者缺席
 * （宿主未引入对应 starter）时按其缺席处理，不做硬性依赖。判定逻辑本身复用各模块的既有实现
 * （反射调用 {@code SensitiveFieldNames.matches(String)}），不在此处复制一份关键字表——
 * 复制必然与源实现漂移，出现「日志掩了、diff 没掩」的漏点。</p>
 *
 * <p>本类为纯函数、无状态，可安全用于任意线程。</p>
 *
 * @author wenbin
 * @since 2026-12-22
 */
public final class BeanDiffUtils {

    /**
     * 敏感字段值的统一掩码。
     *
     * <p>与 {@code LogValueMasker.MASK}、{@code @Sensitive} 的序列化输出刻意区分：
     * 这里用三字符掩码是为了在审计字段里短小可读，敏感语义不变（值本身一律不可见）。</p>
     */
    public static final String MASK = "***";

    /** {@code @Sensitive} 注解的完全限定名（json 模块可选依赖）。 */
    private static final String SENSITIVE_ANNOTATION_CLASS = "cn.ypbin.starter.json.sensitive.Sensitive";

    /** 敏感字段名判定入口的完全限定名（log 模块可选依赖）。 */
    private static final String SENSITIVE_FIELD_NAMES_CLASS = "cn.ypbin.starter.log.support.SensitiveFieldNames";

    private BeanDiffUtils() {
    }

    /**
     * 比较两个对象，返回值发生变化的顶层字段。
     *
     * @param oldObj 变更前对象，非空
     * @param newObj 变更后对象，非空且与 {@code oldObj} 同类型（或其子类实例）
     * @param <T>    对象类型
     * @return 变化字段清单，无变化时为空列表；不包含 {@code null}
     */
    public static <T> List<FieldDiff> diff(T oldObj, T newObj) {
        return diff(oldObj, newObj, Set.of());
    }

    /**
     * 比较两个对象，返回值发生变化的顶层字段，忽略指定字段名。
     *
     * @param oldObj       变更前对象，非空
     * @param newObj       变更后对象，非空且与 {@code oldObj} 同类型（或其子类实例）
     * @param ignoreFields 不参与比较的字段名集合，可为空集合
     * @param <T>          对象类型
     * @return 变化字段清单，无变化时为空列表；不包含 {@code null}
     * @throws IllegalArgumentException {@code oldObj}/{@code newObj} 为 {@code null}，
     *                                  或 {@code newObj} 不是 {@code oldObj} 类型的实例
     */
    public static <T> List<FieldDiff> diff(T oldObj, T newObj, Set<String> ignoreFields) {
        if (oldObj == null) {
            throw new IllegalArgumentException("oldObj 不能为 null");
        }
        if (newObj == null) {
            throw new IllegalArgumentException("newObj 不能为 null");
        }
        Class<?> type = oldObj.getClass();
        if (!type.isInstance(newObj)) {
            throw new IllegalArgumentException("newObj 必须是 " + type.getName() + " 的实例，实际为 "
                + newObj.getClass().getName());
        }
        Set<String> ignored = ignoreFields == null ? Set.of() : ignoreFields;
        List<FieldDiff> diffs = new ArrayList<>();        for (Field field : collectFields(type)) {
            String fieldName = field.getName();
            if (ignored.contains(fieldName)) {
                continue;
            }
            Object oldValue = read(field, oldObj);
            Object newValue = read(field, newObj);
            if (Objects.deepEquals(oldValue, newValue)) {
                continue;
            }
            if (SensitiveSupport.isSensitive(field)) {
                diffs.add(new FieldDiff(fieldName, mask(oldValue), mask(newValue)));
            } else {
                diffs.add(new FieldDiff(fieldName, oldValue, newValue));
            }
        }
        return List.copyOf(diffs);
    }

    /**
     * 收集参与比较的字段：沿类层级向上，子类字段优先，跳过 {@code static} 与合成字段。
     *
     * <p>用 {@link LinkedHashSet} 去重：代理子类可能通过 {@code getDeclaredFields()} 与父类
     * 暴露同名字段（同名隐藏），重复记录会让差异清单出现两条同名项。</p>
     *
     * @param type 目标类型
     * @return 有序字段清单
     */
    private static List<Field> collectFields(Class<?> type) {
        Set<Field> fields = new LinkedHashSet<>();
        for (Class<?> current = type; current != null && current != Object.class; current = current.getSuperclass()) {
            for (Field field : current.getDeclaredFields()) {
                int modifiers = field.getModifiers();
                if (field.isSynthetic() || Modifier.isStatic(modifiers)) {
                    continue;
                }
                fields.add(field);
            }
        }
        return List.copyOf(fields);
    }

    /**
     * 读取字段值。
     *
     * @param field 字段
     * @param target 目标对象
     * @return 字段值，可能为 {@code null}
     */
    private static @Nullable Object read(Field field, Object target) {
        try {
            if (!field.canAccess(target)) {
                field.setAccessible(true);
            }
            return field.get(target);
        } catch (IllegalAccessException e) {
            // 读取失败必须暴露：静默跳过会让「字段没变」这种错误结论进入审计记录
            throw new IllegalStateException("读取字段失败: " + field.getDeclaringClass().getName() + "#"
                + field.getName(), e);
        }
    }

    /**
     * 掩码敏感值。
     *
     * @param value 原始值
     * @return {@code null} 原样返回（「没有值」与「有值被遮住」必须可区分），否则返回 {@link #MASK}
     */
    private static @Nullable Object mask(@Nullable Object value) {
        return value == null ? null : MASK;
    }

    /**
     * 单个字段的差异。
     *
     * @param fieldName 字段名
     * @param oldValue  变更前的值（敏感字段为 {@link #MASK}）
     * @param newValue  变更后的值（敏感字段为 {@link #MASK}）
     */
    public record FieldDiff(String fieldName, @Nullable Object oldValue, @Nullable Object newValue) {
    }

    /**
     * 敏感字段判定的可选依赖桥。
     *
     * <p>用嵌套类承载静态状态：类初始化延迟到第一次判定时，未使用 diff 的应用不付反射代价；
     * 且 {@code @Sensitive} / {@code SensitiveFieldNames} 缺席（宿主未引入 json / log 模块）时
     * 只把对应判据置空，不抛错、不影响其余字段的比较。</p>
     */
    private static final class SensitiveSupport {

        /** {@code @Sensitive} 注解类型，模块缺席时为 {@code null}。 */
        private static final @Nullable Class<? extends Annotation> SENSITIVE_ANNOTATION =
            loadSensitiveAnnotation();

        /** {@code SensitiveFieldNames.matches(String)}，模块缺席时为 {@code null}。 */
        private static final @Nullable Method SENSITIVE_NAME_MATCHER = loadNameMatcher();

        private SensitiveSupport() {
        }

        /**
         * 判断字段是否敏感：注解命中或字段名命中敏感关键字。
         *
         * @param field 字段
         * @return 敏感返回 {@code true}
         */
        static boolean isSensitive(Field field) {
            if (SENSITIVE_ANNOTATION != null && field.isAnnotationPresent(SENSITIVE_ANNOTATION)) {
                return true;
            }
            Method matcher = SENSITIVE_NAME_MATCHER;
            if (matcher == null) {
                return false;
            }
            try {
                return Boolean.TRUE.equals(matcher.invoke(null, field.getName()));
            } catch (ReflectiveOperationException e) {
                // 类存在但调用失败属于真实缺陷（签名变更/可见性问题），必须暴露
                throw new IllegalStateException("调用 SensitiveFieldNames.matches 失败", e);
            }
        }

        /**
         * 解析 {@code @Sensitive} 注解类型。
         *
         * @return 注解类型，模块缺席时 {@code null}
         */
        @SuppressWarnings("unchecked")
        private static @Nullable Class<? extends Annotation> loadSensitiveAnnotation() {
            try {
                Class<?> type = Class.forName(SENSITIVE_ANNOTATION_CLASS, false,
                    BeanDiffUtils.class.getClassLoader());
                return type.asSubclass(Annotation.class);
            } catch (ClassNotFoundException | LinkageError e) {
                // 可选依赖缺席：宿主没有 json 模块，属预期分支而非异常
                return null;
            }
        }

        /**
         * 解析 {@code SensitiveFieldNames.matches(String)}。
         *
         * @return 判定方法，模块缺席时 {@code null}
         */
        private static @Nullable Method loadNameMatcher() {
            try {
                Class<?> type = Class.forName(SENSITIVE_FIELD_NAMES_CLASS, true,
                    BeanDiffUtils.class.getClassLoader());
                return type.getMethod("matches", String.class);
            } catch (ClassNotFoundException | NoSuchMethodException | LinkageError e) {
                // 可选依赖缺席或入口签名变化：仅关闭「按名字兜底」这一条判据
                return null;
            }
        }
    }
}
