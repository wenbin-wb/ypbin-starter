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
package cn.ypbin.starter.messaging.autoconfigure;

import cn.ypbin.starter.messaging.template.MessageTemplateRenderer;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

/**
 * 消息模块通用能力自动配置。
 *
 * <p>目前只装配「与具体通道无关」的消息模板渲染器 {@link MessageTemplateRenderer}：邮件正文、
 * 短信文案、站内通知共用同一套 {@code {key}} 占位符替换与 HTML 转义，避免各业务方各写一份、转义规则
 * 悄悄不一致（HTML 邮件漏转义即 XSS 注入面）。</p>
 *
 * <p>本配置<strong>不做前置条件</strong>：渲染器是纯内存工具、零外部依赖，邮件/短信/MQTT/SSE 任一通道
 * 是否启用都不影响它；也不需要任何配置项，故不引入 {@code @ConditionalOnProperty} 开关——多一个开关
 * 只会多一种「忘了开就静默不生效」的形态。</p>
 *
 * @author wenbin
 * @since 2026-12-22
 */
@AutoConfiguration
public class MessagingAutoConfiguration {

    /**
     * 轻量消息模板渲染器（{@code {key}} 占位符替换 + HTML 转义）。
     *
     * <p>{@code @ConditionalOnMissingBean}：宿主自定义实现（如接 i18n 词条、或换成 Freemarker）
     * 时整体让位，不与其争抢同名 Bean。</p>
     *
     * @return 模板渲染器
     */
    @Bean
    @ConditionalOnMissingBean
    public MessageTemplateRenderer messageTemplateRenderer() {
        return new MessageTemplateRenderer();
    }
}
