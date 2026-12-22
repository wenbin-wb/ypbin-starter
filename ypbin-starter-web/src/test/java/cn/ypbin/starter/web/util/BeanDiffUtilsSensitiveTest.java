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
package cn.ypbin.starter.web.util;

import static org.assertj.core.api.Assertions.assertThat;

import cn.ypbin.starter.core.util.BeanDiffUtils;
import cn.ypbin.starter.core.util.BeanDiffUtils.FieldDiff;
import cn.ypbin.starter.json.sensitive.Sensitive;
import cn.ypbin.starter.json.sensitive.SensitiveType;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * {@link BeanDiffUtils} 的 {@code @Sensitive} 掩码用例（issue #256）。
 *
 * <p>放在 web 模块而不是 core：{@code @Sensitive} 由 {@code ypbin-starter-json} 提供，
 * 而 core 是最底层模块、不能反向依赖 json（否则按需引入即失效）。web 模块同时依赖 core 与 json，
 * 是仓内能真实组合出「core 的 diff + json 的注解」的最轻模块——用真实注解验证，
 * 比在 core 里伪造一个同名注解更接近宿主实际运行时的字节码形态。</p>
 *
 * <p>这里同时验证「敏感值被掩码」与「未标注字段照常输出原值」：只断言掩码会让实现把整份 diff
 * 全掩掉也能通过，那是另一种失效。</p>
 *
 * @author wenbin
 * @since 2026-12-22
 */
class BeanDiffUtilsSensitiveTest {

    @Test
    void shouldMaskSensitiveAnnotatedField() {
        Account oldObj = new Account("alice", "13800001111", 18);
        Account newObj = new Account("alice", "13900002222", 18);

        List<FieldDiff> diffs = BeanDiffUtils.diff(oldObj, newObj);

        assertThat(diffs).containsExactly(new FieldDiff("phone", BeanDiffUtils.MASK, BeanDiffUtils.MASK));
    }

    @Test
    void shouldKeepPlainFieldVisibleWhileMaskingSensitiveOne() {
        Account oldObj = new Account("alice", "13800001111", 18);
        Account newObj = new Account("alice", "13800001111", 20);

        List<FieldDiff> diffs = BeanDiffUtils.diff(oldObj, newObj);

        assertThat(diffs).containsExactly(new FieldDiff("age", 18, 20));
    }

    @Test
    void shouldReportChangeWhenSensitiveValueBecomesNull() {
        Account oldObj = new Account("alice", "13800001111", 18);
        Account newObj = new Account("alice", null, 18);

        List<FieldDiff> diffs = BeanDiffUtils.diff(oldObj, newObj);

        // 「有值被遮住」与「明确清空」是两件事：旧值掩码、新值保留 null
        assertThat(diffs).containsExactly(new FieldDiff("phone", BeanDiffUtils.MASK, null));
    }

    @Test
    void shouldNotReportUnchangedSensitiveField() {
        Account oldObj = new Account("alice", "13800001111", 18);
        Account newObj = new Account("bob", "13800001111", 18);

        List<FieldDiff> diffs = BeanDiffUtils.diff(oldObj, newObj);

        assertThat(diffs).containsExactly(new FieldDiff("username", "alice", "bob"));
    }

    /** 样本：{@code phone} 标注 {@code @Sensitive}，其余字段不敏感。 */
    record Account(String username, @Sensitive(SensitiveType.ALL) String phone, int age) {
    }
}
