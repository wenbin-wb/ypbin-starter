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

import static org.assertj.core.api.Assertions.assertThat;

import cn.ypbin.starter.core.util.BeanDiffUtils;
import cn.ypbin.starter.core.util.BeanDiffUtils.FieldDiff;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * {@link BeanDiffUtils} 按字段名兜底掩码的用例（issue #256）。
 *
 * <p>放在 log 模块：本模块持有 {@link SensitiveFieldNames}，而 core 不能反向依赖它。
 * 这条链路是「业务 DTO 忘了标注 {@code @Sensitive}／{@code @LogMask} 也不漏明文」的兜底，
 * 必须用真实的 {@link SensitiveFieldNames} 验证——伪造一份关键字表通过不了「与源实现同步」这个要求。</p>
 *
 * @author wenbin
 * @since 2026-12-22
 */
class BeanDiffUtilsSensitiveFieldNamesTest {

    @Test
    void shouldMaskPasswordFieldByFieldName() {
        Credential oldObj = new Credential("alice", "old-secret", 1);
        Credential newObj = new Credential("alice", "new-secret", 1);

        List<FieldDiff> diffs = BeanDiffUtils.diff(oldObj, newObj);

        assertThat(diffs).containsExactly(new FieldDiff("password", BeanDiffUtils.MASK, BeanDiffUtils.MASK));
    }

    @Test
    void shouldMaskTokenAndSecretFieldsInOneDiff() {
        Secrets oldObj = new Secrets("token-a", "secret-a");
        Secrets newObj = new Secrets("token-b", "secret-b");

        List<FieldDiff> diffs = BeanDiffUtils.diff(oldObj, newObj);

        assertThat(diffs).containsExactly(
            new FieldDiff("apiToken", BeanDiffUtils.MASK, BeanDiffUtils.MASK),
            new FieldDiff("clientSecret", BeanDiffUtils.MASK, BeanDiffUtils.MASK));
    }

    @Test
    void shouldLeaveNonSensitiveFieldsInPlainText() {
        Credential oldObj = new Credential("alice", "old-secret", 1);
        Credential newObj = new Credential("bob", "old-secret", 2);

        List<FieldDiff> diffs = BeanDiffUtils.diff(oldObj, newObj);

        assertThat(diffs).containsExactly(
            new FieldDiff("username", "alice", "bob"),
            new FieldDiff("attempts", 1, 2));
    }

    @Test
    void shouldKeepIgnoreFieldsPriorityOverMasking() {
        // 忽略名单先于掩码判定：被忽略的字段根本不该出现在结果里
        Credential oldObj = new Credential("alice", "old-secret", 1);
        Credential newObj = new Credential("alice", "new-secret", 1);

        assertThat(BeanDiffUtils.diff(oldObj, newObj, java.util.Set.of("password"))).isEmpty();
    }

    /** 凭据样本：{@code password} 命中敏感关键字，其余字段不命中。 */
    record Credential(String username, String password, int attempts) {
    }

    /** 多个敏感关键字样本：验证 {@code token} / {@code secret} 都被兜底覆盖。 */
    record Secrets(String apiToken, String clientSecret) {
    }
}
