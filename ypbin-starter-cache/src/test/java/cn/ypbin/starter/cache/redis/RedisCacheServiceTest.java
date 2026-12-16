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
package cn.ypbin.starter.cache.redis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;

/**
 * {@link RedisCacheService} 单元测试。
 *
 * @author wenbin
 * @since 2026-08-09
 */
class RedisCacheServiceTest {

    @Test
    void setShouldDelegateToValueOperations() {
        RedisTemplate<String, Object> redisTemplate = redisTemplate();
        ValueOperations<String, Object> valueOperations = valueOperations();
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        RedisCacheService service = new RedisCacheService(redisTemplate);

        service.set("k", "v");

        verify(valueOperations).set("k", "v");
    }

    @Test
    void setWithTimeoutShouldDelegate() {
        RedisTemplate<String, Object> redisTemplate = redisTemplate();
        ValueOperations<String, Object> valueOperations = valueOperations();
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        RedisCacheService service = new RedisCacheService(redisTemplate);

        service.set("k", "v", Duration.ofSeconds(10));

        verify(valueOperations).set("k", "v", Duration.ofSeconds(10));
    }

    @Test
    void getShouldReturnTypedValue() {
        RedisTemplate<String, Object> redisTemplate = redisTemplate();
        ValueOperations<String, Object> valueOperations = valueOperations();
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get("k")).thenReturn("value");
        RedisCacheService service = new RedisCacheService(redisTemplate);

        assertThat(service.get("k", String.class)).isEqualTo("value");
    }

    @Test
    void getShouldReturnNullForNullSentinel() {
        RedisTemplate<String, Object> redisTemplate = redisTemplate();
        ValueOperations<String, Object> valueOperations = valueOperations();
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        // getOrLoad 查无数据时写入的防穿透哨兵：get 必须与 getOrLoad/exists 同口径返回 null，
        // 否则调用方会把字符串当业务对象强转（ClassCastException）
        when(valueOperations.get("k")).thenReturn("__YPBIN_NULL__");
        RedisCacheService service = new RedisCacheService(redisTemplate);

        assertThat(service.get("k", String.class)).isNull();
    }

    @Test
    void deleteShouldReturnBoolean() {
        RedisTemplate<String, Object> redisTemplate = redisTemplate();
        when(redisTemplate.delete("k")).thenReturn(true);
        RedisCacheService service = new RedisCacheService(redisTemplate);

        assertThat(service.delete("k")).isTrue();
    }

    @Test
    void existsShouldDelegate() {
        RedisTemplate<String, Object> redisTemplate = redisTemplate();
        ValueOperations<String, Object> valueOperations = valueOperations();
        when(redisTemplate.hasKey("k")).thenReturn(true);
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get("k")).thenReturn("value");
        RedisCacheService service = new RedisCacheService(redisTemplate);

        assertThat(service.exists("k")).isTrue();
    }

    @Test
    void existsShouldBeFalseForSentinel() {
        RedisTemplate<String, Object> redisTemplate = redisTemplate();
        ValueOperations<String, Object> valueOperations = valueOperations();
        when(redisTemplate.hasKey("k")).thenReturn(true);
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get("k")).thenReturn("__YPBIN_NULL__");
        RedisCacheService service = new RedisCacheService(redisTemplate);

        assertThat(service.exists("k")).isFalse();
    }

    @Test
    void setIfAbsentShouldDelegateAtomicallyWithTimeout() {
        RedisTemplate<String, Object> redisTemplate = redisTemplate();
        ValueOperations<String, Object> valueOperations = valueOperations();
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        Duration timeout = Duration.ofSeconds(60);
        when(valueOperations.setIfAbsent("k", "v", timeout)).thenReturn(true);
        RedisCacheService cache = new RedisCacheService(redisTemplate);

        assertThat(cache.setIfAbsent("k", "v", timeout)).isTrue();
        verify(valueOperations).setIfAbsent("k", "v", timeout);
    }

    @Test
    void compareAndDeleteShouldReturnTrueWhenScriptDeletesValue() {
        RedisTemplate<String, Object> redisTemplate = redisTemplate();
        when(redisTemplate.execute(any(RedisScript.class), eq(List.of("k")), eq("v")))
            .thenReturn(1L);
        RedisCacheService cache = new RedisCacheService(redisTemplate);

        assertThat(cache.compareAndDelete("k", "v")).isTrue();
        verify(redisTemplate).execute(any(RedisScript.class), eq(List.of("k")), eq("v"));
    }

    @Test
    void compareAndDeleteShouldReturnFalseWhenValueDoesNotMatch() {
        RedisTemplate<String, Object> redisTemplate = redisTemplate();
        when(redisTemplate.execute(any(RedisScript.class), eq(List.of("k")), eq("wrong")))
            .thenReturn(0L);
        RedisCacheService cache = new RedisCacheService(redisTemplate);

        assertThat(cache.compareAndDelete("k", "wrong")).isFalse();
    }

    @Test
    void getOrLoadWithNullTtlShouldSetWithoutExpiration() {
        // 永久缓存：ttl=null 时 set(key, loaded) 不带过期时间（主动失效模式）
        RedisTemplate<String, Object> redisTemplate = redisTemplate();
        ValueOperations<String, Object> valueOperations = valueOperations();
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get("k")).thenReturn(null);
        // 抢回源锁成功
        when(valueOperations.setIfAbsent(eq("k:ypbin:load-lock"), any(), any(Duration.class)))
            .thenReturn(true);
        RedisCacheService cache = new RedisCacheService(redisTemplate);

        String loaded = cache.getOrLoad("k", String.class, () -> "loaded", null);

        assertThat(loaded).isEqualTo("loaded");
        // ttl=null：调用 2 参 set（无过期时间），不调 3 参 set
        verify(valueOperations).set("k", "loaded");
        // 释放锁
        verify(redisTemplate).execute(any(RedisScript.class), eq(List.of("k:ypbin:load-lock")), any());
    }

    @Test
    void getOrLoadWithTtlShouldSetWithExpiration() {
        RedisTemplate<String, Object> redisTemplate = redisTemplate();
        ValueOperations<String, Object> valueOperations = valueOperations();
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get("k")).thenReturn(null);
        when(valueOperations.setIfAbsent(eq("k:ypbin:load-lock"), any(), any(Duration.class)))
            .thenReturn(true);
        RedisCacheService cache = new RedisCacheService(redisTemplate);

        Duration ttl = Duration.ofMinutes(5);
        String loaded = cache.getOrLoad("k", String.class, () -> "loaded", ttl);

        assertThat(loaded).isEqualTo("loaded");
        // 非 null ttl：3 参 set（带 jitter 后的过期时间）
        verify(valueOperations).set(eq("k"), eq("loaded"), any(Duration.class));
    }

    @Test
    void getOrLoadShouldShrinkNullSentinelTtlToCallerTtlWhenShorter() {
        // 调用方给了更短的 ttl（如「创建后立即可读」的 2 秒窗口）：哨兵不能固定占满 60 秒，
        // 否则首次查空后接下来 60 秒都读不到新写入的数据
        RedisTemplate<String, Object> redisTemplate = redisTemplate();
        ValueOperations<String, Object> valueOperations = valueOperations();
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get("k")).thenReturn(null);
        when(valueOperations.setIfAbsent(eq("k:ypbin:load-lock"), any(), any(Duration.class)))
            .thenReturn(true);
        RedisCacheService cache = new RedisCacheService(redisTemplate);
        Duration ttl = Duration.ofSeconds(2);

        assertThat(cache.getOrLoad("k", String.class, () -> null, ttl)).isNull();

        verify(valueOperations).set("k", "__YPBIN_NULL__", ttl);
    }

    @Test
    void getOrLoadShouldCapNullSentinelTtlWhenCallerTtlIsLonger() {
        // 调用方 ttl 更长时仍用 60 秒上限，避免长期缓存脏空值
        RedisTemplate<String, Object> redisTemplate = redisTemplate();
        ValueOperations<String, Object> valueOperations = valueOperations();
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get("k")).thenReturn(null);
        when(valueOperations.setIfAbsent(eq("k:ypbin:load-lock"), any(), any(Duration.class)))
            .thenReturn(true);
        RedisCacheService cache = new RedisCacheService(redisTemplate);

        assertThat(cache.getOrLoad("k", String.class, () -> null, Duration.ofMinutes(30))).isNull();

        verify(valueOperations).set("k", "__YPBIN_NULL__", Duration.ofSeconds(60));
    }

    @Test
    void getOrLoadShouldNormalizeNonPositiveTtlForNullSentinel() {
        // ttl=0 原样写进 Redis 表示永不过期，会让空值哨兵永久挡住新数据：归一到 60 秒上限
        RedisTemplate<String, Object> redisTemplate = redisTemplate();
        ValueOperations<String, Object> valueOperations = valueOperations();
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get("k")).thenReturn(null);
        when(valueOperations.setIfAbsent(eq("k:ypbin:load-lock"), any(), any(Duration.class)))
            .thenReturn(true);
        RedisCacheService cache = new RedisCacheService(redisTemplate);

        assertThat(cache.getOrLoad("k", String.class, () -> null, Duration.ZERO)).isNull();

        verify(valueOperations).set("k", "__YPBIN_NULL__", Duration.ofSeconds(60));
    }

    @SuppressWarnings("unchecked")
    private ValueOperations<String, Object> valueOperations() {
        return mock(ValueOperations.class);
    }

    @SuppressWarnings("unchecked")
    private RedisTemplate<String, Object> redisTemplate() {
        return mock(RedisTemplate.class);
    }
}
