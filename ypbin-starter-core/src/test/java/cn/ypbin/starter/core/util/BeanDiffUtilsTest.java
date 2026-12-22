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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cn.ypbin.starter.core.util.BeanDiffUtils.FieldDiff;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * {@link BeanDiffUtils} 单元测试：变化字段识别、忽略名单、数组按内容比较、不可变结果与参数校验。
 *
 * <p>敏感字段掩码依赖可选的 {@code ypbin-starter-json}（{@code @Sensitive}）与
 * {@code ypbin-starter-log}（{@code SensitiveFieldNames}），本模块不依赖它们，故相关用例放在
 * 引入对应模块的测试里（web 模块验注解、log 模块验字段名），避免在 core 里伪造同名类。</p>
 *
 * @author wenbin
 * @since 2026-12-22
 */
class BeanDiffUtilsTest {

    @Test
    void shouldReturnOnlyChangedFields() {
        Sample oldObj = new Sample("a", 1, true);
        Sample newObj = new Sample("b", 1, true);

        List<FieldDiff> diffs = BeanDiffUtils.diff(oldObj, newObj);

        assertThat(diffs).hasSize(1);
        assertThat(diffs.get(0)).isEqualTo(new FieldDiff("name", "a", "b"));
    }

    @Test
    void shouldReturnEmptyListWhenNothingChanged() {
        Sample oldObj = new Sample("a", 1, true);
        Sample newObj = new Sample("a", 1, true);

        assertThat(BeanDiffUtils.diff(oldObj, newObj)).isEmpty();
    }

    @Test
    void shouldDetectNullToValueTransition() {
        Sample oldObj = new Sample(null, 1, true);
        Sample newObj = new Sample("a", 1, true);

        List<FieldDiff> diffs = BeanDiffUtils.diff(oldObj, newObj);

        assertThat(diffs).containsExactly(new FieldDiff("name", null, "a"));
    }

    @Test
    void shouldIgnoreFieldsInIgnoreSet() {
        Sample oldObj = new Sample("a", 1, true);
        Sample newObj = new Sample("b", 2, false);

        List<FieldDiff> diffs = BeanDiffUtils.diff(oldObj, newObj, Set.of("name", "enabled"));

        assertThat(diffs).containsExactly(new FieldDiff("count", 1, 2));
    }

    @Test
    void shouldCompareArraysByContent() {
        // 同一内容的新数组实例不算变化；内容不同才算——否则每次拷贝都会被记成一次变更
        ArrayHolder oldObj = new ArrayHolder(new int[] {1, 2});
        ArrayHolder sameContent = new ArrayHolder(new int[] {1, 2});
        ArrayHolder changed = new ArrayHolder(new int[] {1, 3});

        assertThat(BeanDiffUtils.diff(oldObj, sameContent)).isEmpty();
        assertThat(BeanDiffUtils.diff(oldObj, changed)).hasSize(1);
        assertThat(BeanDiffUtils.diff(oldObj, changed).get(0).fieldName()).isEqualTo("numbers");
    }

    @Test
    void shouldSkipStaticFields() {
        StaticHolder oldObj = new StaticHolder("a");
        StaticHolder newObj = new StaticHolder("a");
        StaticHolder.COUNTER = 2;

        assertThat(BeanDiffUtils.diff(oldObj, newObj)).as("static 字段属于类级状态，不是实例差异").isEmpty();
    }

    @Test
    void shouldIncludeInheritedFields() {
        Child oldObj = new Child("base-a", "child-a");
        Child newObj = new Child("base-b", "child-a");

        List<FieldDiff> diffs = BeanDiffUtils.diff(oldObj, newObj);

        assertThat(diffs).containsExactly(new FieldDiff("base", "base-a", "base-b"));
    }

    @Test
    void shouldReturnUnmodifiableList() {
        List<FieldDiff> diffs = BeanDiffUtils.diff(new Sample("a", 1, true), new Sample("b", 1, true));

        assertThatThrownBy(() -> diffs.add(new FieldDiff("x", null, null)))
            .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void shouldRejectNullArguments() {
        Sample sample = new Sample("a", 1, true);

        assertThatThrownBy(() -> BeanDiffUtils.diff(null, sample))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("oldObj");
        assertThatThrownBy(() -> BeanDiffUtils.diff(sample, null))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("newObj");
    }

    @Test
    void shouldRejectIncompatibleTypes() {
        Object unrelated = "not-a-sample";

        assertThatThrownBy(() -> BeanDiffUtils.diff(new Sample("a", 1, true), unrelated))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("Sample");
    }

    /** 三字段样本：字符串、基本类型与布尔，覆盖「值相同不记、值不同才记」。 */
    record Sample(String name, int count, boolean enabled) {
    }

    /** 数组字段样本：验证按内容而非引用比较。 */
    record ArrayHolder(int[] numbers) {
    }

    /** 静态字段样本：静态字段不参与实例差异。 */
    static class StaticHolder {

        static int COUNTER;

        private final String name;

        StaticHolder(String name) {
            this.name = name;
        }
    }

    /** 父类字段样本：验证沿类层级收集字段。 */
    static class Parent {

        private final String base;

        Parent(String base) {
            this.base = base;
        }
    }

    static class Child extends Parent {

        private final String child;

        Child(String base, String child) {
            super(base);
            this.child = child;
        }
    }
}
