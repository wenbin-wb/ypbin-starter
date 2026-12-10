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
package cn.ypbin.starter.tracking.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import cn.ypbin.starter.tracking.core.TrackRecorder;
import cn.ypbin.starter.tracking.core.TrackingEventCatalog;
import cn.ypbin.starter.tracking.support.TrackCounters;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * IPv4-mapped IPv6 的掩码口径（issue #200）。
 *
 * <p>同一客户端经双栈接入会同时出现 {@code 1.2.3.4} 与 {@code ::ffff:1.2.3.4}；两者必须归入同一网段，
 * 否则 PV/UV 会把同一个来源计成两个。</p>
 *
 * @author wenbin
 * @since 2026-12-10
 */
class TrackIpMaskMappedTest {

    private final TrackIngestService service = new TrackIngestService(
        mock(TrackRecorder.class), mock(TrackCounters.class), mock(TrackingEventCatalog.class), 10, 1024, null, true);

    @Test
    @DisplayName("::ffff:1.2.3.4 与 1.2.3.4 掩码后同组")
    void mappedIpv4ShouldMaskLikePlainIpv4() {
        assertThat(service.maskIp("1.2.3.4")).isEqualTo("1.2.3.0");
        assertThat(service.maskIp("::ffff:1.2.3.4")).isEqualTo("1.2.3.0");
        assertThat(service.maskIp("::FFFF:1.2.3.4")).isEqualTo("1.2.3.0");
        assertThat(service.maskIp("0:0:0:0:0:ffff:1.2.3.4")).isEqualTo("1.2.3.0");
    }

    @Test
    @DisplayName("带 zone id 的 mapped 地址同样归一")
    void mappedIpv4WithZoneShouldMask() {
        assertThat(service.maskIp("::ffff:1.2.3.4%eth0")).isEqualTo("1.2.3.0");
    }

    @Test
    @DisplayName("纯 IPv6 仍按 /64 掩码（回归）")
    void plainIpv6ShouldKeepExistingBehavior() {
        assertThat(service.maskIp("2001:db8::1")).isEqualTo("2001:db8:0:0:0:0:0:0");
    }
}
