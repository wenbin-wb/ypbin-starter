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
package cn.ypbin.starter.cache.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import cn.ypbin.starter.cache.multilevel.CacheInvalidationListener;
import cn.ypbin.starter.cache.multilevel.CacheInvalidationPublisher;
import cn.ypbin.starter.cache.multilevel.MultiLevelCacheProperties;
import cn.ypbin.starter.cache.multilevel.MultiLevelCacheService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.data.redis.listener.Topic;

/**
 * 失效广播「订阅侧」装配测试（issue #202）。
 *
 * <p><b>为什么专门测装配而不只测 {@link CacheInvalidationListener} 本身</b>：失效广播的价值全在
 * 「订阅者真的挂在容器的通道上」这一步。原实现把订阅者内联在自建
 * {@link RedisMessageListenerContainer} 的 {@code @Bean} 里，且该 Bean 带
 * {@code @ConditionalOnMissingBean(RedisMessageListenerContainer.class)}——宿主只要自己提供过一个
 * {@code RedisMessageListenerContainer}（很常见：它们用同一个容器订阅别的业务频道），缓存失效订阅就
 * <b>一个字都不会挂上去，也不报错</b>，于是各实例 L1 只能等 {@code local-expire-seconds} 自然过期，
 * 脏读窗口回到「L1 TTL 长度」。仅断言 {@link MultiLevelCacheService} 的读写语义守不住这条退化。</p>
 *
 * @author wenbin
 * @since 2026-12-10
 */
class MultiLevelCacheInvalidationWiringTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(MultiLevelCacheAutoConfiguration.class));

    @Test
    @DisplayName("★ 宿主自带 RedisMessageListenerContainer：缓存失效订阅必须挂到该容器上，不得静默缺席")
    void hostProvidedContainer_getsCacheInvalidationListenerAttached() {
        RedisMessageListenerContainer hostContainer = mock(RedisMessageListenerContainer.class);

        broadcastEnabled().withBean(RedisMessageListenerContainer.class, () -> hostContainer).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(RedisMessageListenerContainer.class);
            assertThat(context.getBean(RedisMessageListenerContainer.class))
                .as("必须复用宿主容器，不得再起第二个容器（多一条 Redis 连接）")
                .isSameAs(hostContainer);

            ArgumentCaptor<Topic> topic = ArgumentCaptor.forClass(Topic.class);
            ArgumentCaptor<CacheInvalidationListener> listener = ArgumentCaptor.forClass(CacheInvalidationListener.class);
            verify(hostContainer).addMessageListener(listener.capture(), topic.capture());
            assertThat(topic.getValue())
                .as("通道必须取配置值，否则发布端与订阅端对不上，失效消息永远收不到")
                .isInstanceOf(ChannelTopic.class)
                .extracting(t -> ((ChannelTopic) t).getTopic())
                .isEqualTo(new MultiLevelCacheProperties().getInvalidationChannel());
            assertThat(listener.getValue())
                .as("挂上去的必须是缓存失效订阅者（否则收到消息也没人摘 L1）")
                .isNotNull();
        });
    }

    @Test
    @DisplayName("显式关闭广播：不装配发布器，也不往宿主容器挂任何订阅")
    void broadcastDisabled_doesNotAttachToHostContainer() {
        RedisMessageListenerContainer hostContainer = mock(RedisMessageListenerContainer.class);

        runner.withPropertyValues(
                "ypbin.cache.multi-level.enabled=true",
                "ypbin.cache.multi-level.invalidation-broadcast=false")
            .withBean("redisTemplate", RedisTemplate.class, () -> Mockito.mock(RedisTemplate.class))
            .withBean(StringRedisTemplate.class, () -> Mockito.mock(StringRedisTemplate.class))
            .withBean(RedisMessageListenerContainer.class, () -> hostContainer)
            .run(context -> {
                assertThat(context).hasNotFailed();
                assertThat(context).doesNotHaveBean(CacheInvalidationPublisher.class);
                verify(hostContainer, never()).addMessageListener(any(MessageListener.class), any(Topic.class));
            });
    }

    @Test
    @DisplayName("未配置通道名：宿主容器收到的仍是默认通道，避免自定义配置被忽略")
    void customChannel_isUsedForSubscription() {
        RedisMessageListenerContainer hostContainer = mock(RedisMessageListenerContainer.class);

        broadcastEnabled().withPropertyValues("ypbin.cache.multi-level.invalidation-channel=biz:cache:evict")
            .withBean(RedisMessageListenerContainer.class, () -> hostContainer).run(context -> {
                assertThat(context).hasNotFailed();
                ArgumentCaptor<Topic> topic = ArgumentCaptor.forClass(Topic.class);
                verify(hostContainer).addMessageListener(any(CacheInvalidationListener.class), topic.capture());
                assertThat(((ChannelTopic) topic.getValue()).getTopic()).isEqualTo("biz:cache:evict");
            });
    }

    /** 广播开启（默认值）、提供 L2 模板与 Redis 字符串模板的装配环境。 */
    @SuppressWarnings("unchecked")
    private ApplicationContextRunner broadcastEnabled() {
        RedisTemplate<String, Object> redisTemplate = Mockito.mock(RedisTemplate.class);
        return runner.withPropertyValues("ypbin.cache.multi-level.enabled=true")
            .withBean("redisTemplate", RedisTemplate.class, () -> redisTemplate)
            .withBean(StringRedisTemplate.class, () -> Mockito.mock(StringRedisTemplate.class));
    }
}
