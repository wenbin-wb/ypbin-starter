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
package cn.ypbin.starter.web.autoconfigure;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 请求 ID 与 MDC 关联配置项。
 *
 * @author wenbin
 * @since 2026-12-22
 */
@ConfigurationProperties(prefix = RequestIdMdcProperties.PREFIX)
public class RequestIdMdcProperties {

    public static final String PREFIX = "ypbin.web.request-id";

    /** 是否启用请求 ID 与 MDC 关联，默认开启 */
    private boolean enabled = true;

    /** 请求头名称，默认 X-Request-Id */
    private String headerName = "X-Request-Id";

    /** 写入 MDC 的键名，默认 requestId */
    private String mdcKey = "requestId";

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getHeaderName() {
        return headerName;
    }

    public void setHeaderName(String headerName) {
        this.headerName = headerName;
    }

    public String getMdcKey() {
        return mdcKey;
    }

    public void setMdcKey(String mdcKey) {
        this.mdcKey = mdcKey;
    }
}
