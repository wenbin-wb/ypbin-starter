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
package cn.ypbin.starter.cache.multilevel;

import java.util.HashSet;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

/**
 * 把缓存失效订阅者挂到「宿主已有的」{@link RedisMessageListenerContainer} 上。
 *
 * <p><b>解决什么问题</b>：多级缓存的跨实例一致完全依赖「写方广播 + 各实例订阅方摘 L1」。自建容器的那条
 * 路径带 {@code @ConditionalOnMissingBean(RedisMessageListenerContainer.class)}——宿主只要自己提供过一个
 * 容器（很常见：同一个容器顺带订阅别的业务频道），自建容器就不装配，而订阅者原先内联在自建容器的
 * {@code @Bean} 里，于是一起消失且<strong>不报任何错</strong>：各实例 L1 只能等
 * {@code local-expire-seconds} 自然过期，脏读窗口回到「L1 TTL 长度」（issue #202）。</p>
 *
 * <p><b>为什么放在 {@link SmartInitializingSingleton}</b>：挂载动作要求宿主的容器 Bean 已经可解析，而
 * 该容器由宿主自己的配置类提供，求值顺序不确定；{@code afterSingletonsInstantiated} 在所有单例创建完
 * 之后执行，此时容器一定可见（它由容器 Bean 工厂管理，可能是懒创建，取用到即实例化）。</p>
 *
 * <p><b>不重复挂载</b>：多级缓存自建的 {@link CacheInvalidationListenerContainer} 在建 Bean 时就挂好了
 * 订阅者，这里按类型跳过；同时对已挂载的容器 Bean 名做幂等保护，避免同一订阅者被挂两次（同一条失效消息
 * 会被处理两遍，白耗 CPU）。</p>
 *
 * @author wenbin
 * @since 2026-12-10
 */
public class CacheInvalidationListenerRegistrar implements SmartInitializingSingleton {

    private static final Logger log = LoggerFactory.getLogger(CacheInvalidationListenerRegistrar.class);

    private final ListableBeanFactory beanFactory;
    private final CacheInvalidationListener listener;
    private final String channel;
    /** 已挂载的容器 Bean 名（幂等保护） */
    private final Set<String> attachedContainers = new HashSet<>();

    /**
     * @param beanFactory 容器 Bean 工厂（用于发现宿主容器）
     * @param listener    缓存失效订阅者
     * @param channel     失效广播频道名
     */
    public CacheInvalidationListenerRegistrar(ListableBeanFactory beanFactory, CacheInvalidationListener listener,
            String channel) {
        this.beanFactory = beanFactory;
        this.listener = listener;
        this.channel = channel;
    }

    @Override
    public void afterSingletonsInstantiated() {
        attachToHostContainers();
    }

    /**
     * 遍历宿主的 {@link RedisMessageListenerContainer}，把订阅者挂到失效频道上。
     *
     * <p>公开方法便于测试直接驱动（不依赖 Spring 生命周期回调的时机）。</p>
     *
     * @return 本次新挂载的容器 Bean 名（空集合表示宿主没有可挂载的容器）
     */
    public Set<String> attachToHostContainers() {
        Set<String> attached = new HashSet<>();
        for (String beanName : beanFactory.getBeanNamesForType(RedisMessageListenerContainer.class)) {
            if (attachedContainers.contains(beanName)) {
                continue;
            }
            RedisMessageListenerContainer container = beanFactory.getBean(beanName, RedisMessageListenerContainer.class);
            if (container instanceof CacheInvalidationListenerContainer) {
                // 自建容器：建 Bean 时已挂载，跳过
                attachedContainers.add(beanName);
                continue;
            }
            container.addMessageListener(listener, new ChannelTopic(channel));
            attachedContainers.add(beanName);
            attached.add(beanName);
            log.info("[ypbin-starter] 多级缓存失效订阅已挂载到宿主 RedisMessageListenerContainer: container={}, "
                + "channel={}", beanName, channel);
        }
        if (attached.isEmpty()) {
            log.debug("[ypbin-starter] 多级缓存未发现需要挂载的宿主 RedisMessageListenerContainer"
                + "（未启用广播或使用自建容器）: channel={}", channel);
        }
        return attached;
    }
}
