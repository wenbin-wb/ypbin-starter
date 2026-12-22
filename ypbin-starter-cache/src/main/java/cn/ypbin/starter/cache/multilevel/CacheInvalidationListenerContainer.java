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

import org.springframework.data.redis.listener.RedisMessageListenerContainer;

/**
 * 多级缓存自建的失效订阅容器（标记类型）。
 *
 * <p>与宿主自带的 {@link RedisMessageListenerContainer} 区分：本类型表示「容器由多级缓存配置创建，
 * 创建时已把 {@link CacheInvalidationListener} 挂到失效通道上」，因此
 * {@link CacheInvalidationListenerRegistrar} 必须跳过它，不能再挂一次（重复挂载会让同一条失效消息
 * 被处理两遍）。仅作类型标记，不追加任何行为。</p>
 *
 * @author wenbin
 * @since 2026-12-10
 */
public class CacheInvalidationListenerContainer extends RedisMessageListenerContainer {
}
