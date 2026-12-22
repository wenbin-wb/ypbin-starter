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
package cn.ypbin.starter.gateway.filter;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.core.Ordered;

/**
 * 网关访问日志配置项（{@code ypbin.gateway.access-log.*}）。
 *
 * <p>默认开启：网关是南北向流量的唯一入口，没有入口访问日志时「请求到底有没有到网关、被哪个过滤器
 * 拒的、耗时多少」只能靠猜；日志量可控（每次请求一行），代价远小于可观测性缺口。</p>
 *
 * @author wenbin
 * @since 2026-12-22
 */
@ConfigurationProperties(prefix = AccessLogProperties.PREFIX)
public class AccessLogProperties {

    /** 配置前缀。 */
    public static final String PREFIX = "ypbin.gateway.access-log";

    /**
     * 过滤器默认顺序。
     *
     * <p>{@code LOWEST_PRECEDENCE - 100}：<strong>尽量靠后</strong>但仍在网关自身的内置过滤器之前落地。
     * 访问日志要记录「最终响应状态」，必须排在鉴权/限流/黑名单等可能直接改写响应的过滤器之后；
     * 而它读的只是响应状态码与耗时，无需更靠前。</p>
     */
    public static final int DEFAULT_ORDER = Ordered.LOWEST_PRECEDENCE - 100;

    /** 是否启用访问日志，默认开启 */
    private boolean enabled = true;

    /** 过滤器顺序（数值越小越先执行） */
    private int order = DEFAULT_ORDER;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public int getOrder() {
        return order;
    }

    public void setOrder(int order) {
        this.order = order;
    }
}
