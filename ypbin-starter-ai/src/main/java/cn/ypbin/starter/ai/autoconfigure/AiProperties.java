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
package cn.ypbin.starter.ai.autoconfigure;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * AI 模块的**伞开关**配置（{@code ypbin.ai.enabled}）。
 *
 * <p>语义：关闭后 chat / rag / vector-store / memory / tool **全部**不装配——
 * 它不是一个只影响某子模块的开关，也不与子模块开关叠加替代：
 * {@code ypbin.ai.chat.enabled} / {@code ypbin.ai.rag.enabled} 只能在此基础上再收窄，
 * 不能反过来打开伞开关已关闭的模块（每个自动装配都同时带两处条件）。</p>
 *
 * <p>用途：宿主想整体下线 AI 能力（例如未接入模型时的轻量部署）只配这一个键即可，
 * 不必逐个记住子模块开关。</p>
 *
 * @author wenbin
 * @since 2026-08-15
 */
@ConfigurationProperties(prefix = AiProperties.PREFIX)
public class AiProperties {

    public static final String PREFIX = "ypbin.ai";

    /** 是否启用 AI 模块（伞开关，默认开启；关闭后 chat/rag/vector-store/memory/tool 全部不装配） */
    private boolean enabled = true;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }
}
