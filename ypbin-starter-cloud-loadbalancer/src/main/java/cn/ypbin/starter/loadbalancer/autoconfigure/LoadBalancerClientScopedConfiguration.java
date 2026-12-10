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
package cn.ypbin.starter.loadbalancer.autoconfigure;

import cn.ypbin.starter.loadbalancer.core.VersionRequestContextResolver;
import cn.ypbin.starter.loadbalancer.core.VersionServiceInstanceChooser;
import cn.ypbin.starter.loadbalancer.core.VersionServiceInstanceLoadBalancer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.loadbalancer.core.ReactorLoadBalancer;
import org.springframework.cloud.loadbalancer.core.ServiceInstanceListSupplier;
import org.springframework.cloud.loadbalancer.support.LoadBalancerClientFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/**
 * 只在 {@link LoadBalancerClientFactory} 的<strong>客户端子 context</strong> 中生效的负载均衡配置。
 *
 * <p><strong>为什么独立成类（issue #184）：</strong>{@code reactorServiceInstanceLoadBalancer}
 * 依赖 {@link LoadBalancerClientFactory#PROPERTY_NAME}（当前客户端名），该属性只存在于子 context 的
 * environment 中。若把该 {@code @Bean} 留在 {@link LoadBalancerAutoConfiguration}（根 context 的
 * 自动配置）上，根 context 也会创建它，此时属性为 {@code null}，
 * {@code getLazyProvider(null, ...)} 会按 {@code null} 客户端名取子 context —— 所有经负载均衡的
 * Feign/WebClient 调用在取实例时崩溃。</p>
 *
 * <p><strong>为什么不能写成嵌套内部类：</strong>外层 {@code @AutoConfiguration} 上的嵌套
 * {@code @Configuration} 会被 Spring Boot 当作成员配置一并注册到根 context，问题照旧。故独立成顶层类，
 * 只由 {@link LoadBalancerAutoConfiguration#ypbinLoadBalancerClientSpecification()} 的
 * {@code LoadBalancerClientSpecification} 引用。</p>
 *
 * @author wenbin
 * @since 2026-12-10
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnClass(ReactorLoadBalancer.class)
public class LoadBalancerClientScopedConfiguration {

    /**
     * 按客户端名创建灰度负载均衡器（仅子 context 可见）。
     *
     * @param environment               子 context 环境（含当前客户端名）
     * @param loadBalancerClientFactory 负载均衡客户端工厂
     * @param requestContextResolver    版本请求上下文解析器
     * @param chooser                   实例选择器
     * @return 版本灰度负载均衡器
     */
    @Bean
    @ConditionalOnMissingBean
    public ReactorLoadBalancer<ServiceInstance> reactorServiceInstanceLoadBalancer(
        Environment environment,
        LoadBalancerClientFactory loadBalancerClientFactory,
        VersionRequestContextResolver requestContextResolver,
        VersionServiceInstanceChooser chooser) {
        String name = environment.getProperty(LoadBalancerClientFactory.PROPERTY_NAME);
        ObjectProvider<ServiceInstanceListSupplier> supplierProvider =
            loadBalancerClientFactory.getLazyProvider(name, ServiceInstanceListSupplier.class);
        return new VersionServiceInstanceLoadBalancer(supplierProvider, requestContextResolver, chooser);
    }
}
