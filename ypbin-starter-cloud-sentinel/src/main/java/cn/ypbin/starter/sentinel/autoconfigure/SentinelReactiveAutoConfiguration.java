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
package cn.ypbin.starter.sentinel.autoconfigure;

import cn.ypbin.starter.sentinel.handler.RBlockRequestHandler;
import com.alibaba.csp.sentinel.adapter.gateway.sc.callback.BlockRequestHandler;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.web.reactive.function.server.ServerResponse;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Sentinel 增强自动配置（Reactive / Spring Cloud Gateway）。
 *
 * <p>与 Servlet 侧 {@link SentinelAutoConfiguration} 对称：在 WebFlux（网关）环境注册
 * {@link RBlockRequestHandler}，把 Sentinel 默认的 {@code 429 text/plain} 拒绝响应替换为项目统一的
 * {@code R} JSON（HTTP 200，错误类型由 {@code R.code} 区分），否则经 Feign/WebClient 调用时对端解析
 * 失败并级联抛 {@code FeignException}（issue #225）。</p>
 *
 * <p><b>条件放在类上</b>：{@link BlockRequestHandler} 与 {@link ServerResponse} 都来自可选依赖
 * （gateway 适配器 / spring-webflux）。若写成 {@code @ConditionalOnClass} 标在 {@code @Bean} 方法上，
 * 缺依赖的宿主在方法签名内省阶段就会抛 {@code NoClassDefFoundError}（PITFALL-4）。</p>
 *
 * @author wenbin
 * @since 2026-12-11
 */
@AutoConfiguration
@ConditionalOnClass({BlockRequestHandler.class, ServerResponse.class})
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.REACTIVE)
@ConditionalOnProperty(prefix = SentinelProperties.PREFIX, name = "enabled", havingValue = "true", matchIfMissing = true)
@EnableConfigurationProperties(SentinelProperties.class)
public class SentinelReactiveAutoConfiguration {

    /**
     * 注册 Reactive 侧的熔断/限流响应处理器。
     *
     * @param objectMapperProvider 容器序列化器（未装配时用等价默认实例，避免宿主缺 JSON 模块时启动失败）
     * @param properties           Sentinel 配置（复用 block-message）
     * @return 统一 R 信封的响应处理器
     */
    @Bean
    @ConditionalOnMissingBean
    public BlockRequestHandler blockRequestHandler(ObjectProvider<ObjectMapper> objectMapperProvider,
            SentinelProperties properties) {
        ObjectMapper objectMapper = objectMapperProvider.getIfAvailable(() -> JsonMapper.builder().build());
        return new RBlockRequestHandler(objectMapper, properties.getBlockMessage());
    }
}
