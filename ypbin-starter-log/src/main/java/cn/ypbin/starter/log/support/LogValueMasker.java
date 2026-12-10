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
package cn.ypbin.starter.log.support;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * 日志取值脱敏：按<strong>键名</strong>命中敏感语义（见 {@link SensitiveFieldNames}）时把值整体替换为
 * {@link #MASK}，并递归下钻嵌套 {@link Map}、{@link Collection}、对象数组。
 *
 * <p><strong>为什么不能只靠 {@link LogMaskModule}</strong>：该模块是 Jackson 序列化扩展，只能改写
 * 「Bean 属性」的值。控制器入参常常是 {@code Map<String, Object>}（或 {@code Map} 里再嵌 {@code Map}/
 * {@code List}），这些键在 Jackson 眼里只是字典条目、不是 Bean 属性，扩展拦不到——结果就是
 * {@code password}/{@code token} 以明文出现在访问日志的 {@code ===Parameters===} 与操作日志的请求体里。
 * 本类在<strong>序列化之前</strong>按 key 改写取值，因此与序列化器实现无关，JSON 与非 JSON 输出都覆盖。</p>
 *
 * <p><strong>脱敏是「整值替换」而不是「部分遮挡」</strong>：敏感键的值一律变成 {@link #MASK}，
 * 不论它是字符串、{@code char[]}、集合还是嵌套对象——{@code char[]} 尤其不能原样序列化（Jackson 会把它
 * 输出成明文字符串），也不能只遮前几位（长度与前缀同样是泄露）。</p>
 *
 * <p><strong>不改动入参对象</strong>：所有容器都重新构造（{@code LinkedHashMap}/{@code ArrayList}），
 * 原对象与其元素保持不变——切面只是「读」业务参数，不能因为打了日志就让业务拿到被改写的参数。</p>
 *
 * <p>本类为纯函数、无状态，可安全用于任意线程。</p>
 *
 * @author wenbin
 * @since 2026-12-10
 */
public final class LogValueMasker {

    /** 统一掩码文本（与 {@link LogMaskModule} 的掩码一致，便于日志检索与断言）。 */
    public static final String MASK = "******";

    private LogValueMasker() {
    }

    /**
     * 按键名脱敏取值：键名命中 {@link SensitiveFieldNames} 时整体返回 {@link #MASK}，否则递归脱敏其内部。
     *
     * <p>{@code null} 值原样返回 {@code null}：值本身不存在与「有值但被遮住」是两回事，
     * 把 {@code null} 也写成掩码会让排障时误判字段确实传了值。</p>
     *
     * @param name  字段名/参数名/字典键（可为 {@code null}，为空视为不敏感）
     * @param value 原始值（可为 {@code null}）
     * @return 脱敏后的值
     */
    public static @Nullable Object mask(@Nullable String name, @Nullable Object value) {
        if (value == null) {
            return null;
        }
        return SensitiveFieldNames.matches(name) ? MASK : maskValue(value);
    }

    /**
     * 无键上下文的递归脱敏（顶层参数、集合元素、数组元素）。
     *
     * @param value 原始值（可为 {@code null}）
     * @return 脱敏后的值；标量与非容器对象原样返回
     */
    public static @Nullable Object maskValue(@Nullable Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Map<?, ?> map) {
            return maskMap(map);
        }
        if (value instanceof Collection<?> collection) {
            return maskCollection(collection);
        }
        if (value instanceof Object[] array) {
            return maskArray(array);
        }
        return value;
    }

    private static Map<String, @Nullable Object> maskMap(Map<?, ?> map) {
        Map<String, @Nullable Object> masked = new LinkedHashMap<>(map.size());
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            // 字典键可能是非字符串类型：一律按其文本形式判定敏感语义，避免 Integer 键导致 ClassCastException
            String name = String.valueOf(entry.getKey());
            masked.put(name, mask(name, entry.getValue()));
        }
        return masked;
    }

    private static List<@Nullable Object> maskCollection(Collection<?> collection) {
        List<@Nullable Object> masked = new ArrayList<>(collection.size());
        for (Object element : collection) {
            masked.add(maskValue(element));
        }
        return masked;
    }

    private static List<@Nullable Object> maskArray(Object[] array) {
        List<@Nullable Object> masked = new ArrayList<>(array.length);
        for (Object element : array) {
            masked.add(maskValue(element));
        }
        return masked;
    }
}
