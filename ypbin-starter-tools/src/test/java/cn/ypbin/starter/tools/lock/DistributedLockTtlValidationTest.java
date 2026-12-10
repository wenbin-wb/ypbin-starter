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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@link DistributedLockAspect#resolveTtl} 的边界校验。
 *
 * <p>issue #199：{@code ttl} 为 0 或负数时 {@code Duration.ofSeconds(0)} 会让锁「获取即过期」，
 * 互斥语义完全失效——必须在抢锁前 fail-fast 拒绝，而不是进入临界区后才暴露。</p>
 *
 * @author wenbin
 * @since 2026-12-10
 */
class DistributedLockTtlValidationTest {

    @Test
    @DisplayName("ttl=0 必须被拒绝：锁获取即过期，互斥语义失效")
    void zeroTtlShouldBeRejected() {
        DistributedLock lock = mock(DistributedLock.class);
        when(lock.ttl()).thenReturn(0);

        assertThatThrownBy(() -> DistributedLockAspect.resolveTtl(lock))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("ttl=0");
    }

    @Test
    @DisplayName("ttl 为负数必须被拒绝")
    void negativeTtlShouldBeRejected() {
        DistributedLock lock = mock(DistributedLock.class);
        when(lock.ttl()).thenReturn(-1);

        assertThatThrownBy(() -> DistributedLockAspect.resolveTtl(lock))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("ttl=-1");
    }

    @Test
    @DisplayName("正数 ttl 正常转换")
    void positiveTtlShouldBeAccepted() {
        DistributedLock lock = mock(DistributedLock.class);
        when(lock.ttl()).thenReturn(30);

        assertThat(DistributedLockAspect.resolveTtl(lock)).isEqualTo(Duration.ofSeconds(30));
    }
}
