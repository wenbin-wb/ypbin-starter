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
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigureBefore;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.loadbalancer.annotation.LoadBalancerClientConfiguration;
import org.springframework.cloud.loadbalancer.annotation.LoadBalancerClientSpecification;
import org.springframework.cloud.loadbalancer.core.ReactorLoadBalancer;
import org.springframework.cloud.loadbalancer.core.ServiceInstanceListSupplier;
import org.springframework.cloud.loadbalancer.support.LoadBalancerClientFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;

/**
 * 版本灰度负载均衡自动配置。
 *
 * @author wenbin
 * @since 2026-07-31
 */
@AutoConfiguration
@AutoConfigureBefore(LoadBalancerClientConfiguration.class)
@ConditionalOnClass(ReactorLoadBalancer.class)
@ConditionalOnProperty(prefix = LoadBalancerProperties.PREFIX, name = "enabled", havingValue = "true", matchIfMissing = true)
@EnableConfigurationProperties(LoadBalancerProperties.class)
public class LoadBalancerAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public VersionRequestContextResolver versionRequestContextResolver(LoadBalancerProperties properties) {
        return new VersionRequestContextResolver(properties);
    }

    @Bean
    @ConditionalOnMissingBean
    public VersionServiceInstanceChooser versionServiceInstanceChooser(LoadBalancerProperties properties) {
        return new VersionServiceInstanceChooser(properties);
    }

    /**
     * 公开 API 兼容入口（<b>不再注册为 Bean</b>）。
     *
     * <p>issue #184 修复后客户端作用域负载均衡器由
     * {@link LoadBalancerClientScopedConfiguration} 提供（只在按客户端名隔离的子 context 生效）。
     * 本方法保留原签名仅为满足公开 API 向后兼容门禁：它<strong>没有</strong> {@code @Bean}，
     * Spring 不会调用它，因此不会把「客户端名为 null」的实例装进根 context。宿主若曾直接调用
     * 本方法构造负载均衡器，行为与 4.4.x 一致（仍可工作，但拿不到子 context 的实例清单）。</p>
     *
     * @param environment 环境（取当前客户端名）
     * @param loadBalancerClientFactory 负载均衡客户端工厂
     * @param requestContextResolver 版本请求上下文解析器
     * @param chooser 实例选择器
     * @return 版本灰度负载均衡器
     * @deprecated 4.4.2 起由 {@link LoadBalancerClientScopedConfiguration} 在客户端子 context 提供；
     *     直接调用本方法构造的实例工作在根 context 语义下，不应再作为装配来源
     */
    @Deprecated(since = "4.4.2", forRemoval = false)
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

    @Bean
    @ConditionalOnMissingBean(name = "ypbinLoadBalancerClientSpecification")
    public LoadBalancerClientSpecification ypbinLoadBalancerClientSpecification() {
        return new LoadBalancerClientSpecification(
            "default.ypbinLoadBalancerConfiguration", new Class[] {LoadBalancerClientScopedConfiguration.class});
    }
}
