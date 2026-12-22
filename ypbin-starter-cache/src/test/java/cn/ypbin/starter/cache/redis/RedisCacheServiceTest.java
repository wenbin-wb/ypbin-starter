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
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ScanOptions;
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
    void existsShouldDelegateWithSingleGet() {
        RedisTemplate<String, Object> redisTemplate = redisTemplate();
        ValueOperations<String, Object> valueOperations = valueOperations();
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get("k")).thenReturn("value");
        RedisCacheService service = new RedisCacheService(redisTemplate);

        assertThat(service.exists("k")).isTrue();
        verify(valueOperations).get("k");
        verify(redisTemplate, never()).hasKey("k");
    }

    @Test
    void existsShouldBeFalseForSentinel() {
        RedisTemplate<String, Object> redisTemplate = redisTemplate();
        ValueOperations<String, Object> valueOperations = valueOperations();
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get("k")).thenReturn("__YPBIN_NULL__");
        RedisCacheService service = new RedisCacheService(redisTemplate);

        assertThat(service.exists("k")).isFalse();
    }

    @Test
    void existsShouldBeFalseWhenKeyExpiredBetweenCheckAndGet() {
        RedisTemplate<String, Object> redisTemplate = redisTemplate();
        ValueOperations<String, Object> valueOperations = valueOperations();
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get("k")).thenReturn(null);
        RedisCacheService service = new RedisCacheService(redisTemplate);

        assertThat(service.exists("k")).isFalse();
        verify(valueOperations).get("k");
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

    @Test
    void getOrLoadShouldReturnValueFilledByOtherInstanceWhileWaiting() {
        // 没抢到回源锁：等待期间先到者回填，等待方应直接拿到值而不是自己再回源
        RedisTemplate<String, Object> redisTemplate = redisTemplate();
        ValueOperations<String, Object> valueOperations = valueOperations();
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        // 第 1 次（入场读）空、第 2 次（抢锁后的循环读）仍空、第 3 次读到先到者回填的值
        when(valueOperations.get("k")).thenReturn(null, null, "filled-by-other");
        when(valueOperations.setIfAbsent(eq("k:ypbin:load-lock"), any(), any(Duration.class)))
            .thenReturn(false);
        RedisCacheService cache = new RedisCacheService(redisTemplate);

        String value = cache.getOrLoad("k", String.class, () -> {
            throw new AssertionError("不该由等待方回源");
        }, Duration.ofMinutes(5));

        assertThat(value).isEqualTo("filled-by-other");
    }

    @Test
    void getOrLoadShouldFallBackToLoaderAfterConfiguredWaitTimeout() {
        // 回源慢于等待上限：兜底直接回源，避免请求线程被无限占用
        RedisTemplate<String, Object> redisTemplate = redisTemplate();
        ValueOperations<String, Object> valueOperations = valueOperations();
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get("k")).thenReturn(null);
        when(valueOperations.setIfAbsent(eq("k:ypbin:load-lock"), any(), any(Duration.class)))
            .thenReturn(false);
        Duration wait = Duration.ofMillis(120);
        RedisCacheService cache = new RedisCacheService(redisTemplate, wait);

        long start = System.nanoTime();
        String value = cache.getOrLoad("k", String.class, () -> "loaded-from-source", Duration.ofMinutes(5));
        long elapsedMillis = (System.nanoTime() - start) / 1_000_000L;

        assertThat(value).isEqualTo("loaded-from-source");
        // 至少等满配置时长，且没有退化成「立即回源」
        assertThat(elapsedMillis).isBetween(100L, 3_000L);
    }

    @Test
    void constructorShouldNormalizeNonPositiveWaitTimeout() throws Exception {
        // 非正等待时长没有意义：归一到默认值，避免变成「不等待直接回源」或死循环。
        // 这里直接校验构造结果（走 getOrLoad 会真的等满默认 5 秒，拖慢测试套件）。
        RedisTemplate<String, Object> redisTemplate = redisTemplate();
        var field = RedisCacheService.class.getDeclaredField("loadWaitTimeout");
        field.setAccessible(true);

        assertThat(field.get(new RedisCacheService(redisTemplate, Duration.ZERO)))
            .isEqualTo(RedisCacheService.DEFAULT_LOAD_WAIT_TIMEOUT);
        assertThat(field.get(new RedisCacheService(redisTemplate, Duration.ofSeconds(-1))))
            .isEqualTo(RedisCacheService.DEFAULT_LOAD_WAIT_TIMEOUT);
        assertThat(field.get(new RedisCacheService(redisTemplate, null)))
            .isEqualTo(RedisCacheService.DEFAULT_LOAD_WAIT_TIMEOUT);
        assertThat(field.get(new RedisCacheService(redisTemplate, Duration.ofSeconds(2))))
            .isEqualTo(Duration.ofSeconds(2));
    }

    @Test
    void deleteByPrefixShouldUseScanAndDeleteInBatches() {
        // 必须走 SCAN 游标（而非阻塞的 KEYS），并按步长分批 DEL
        RedisTemplate<String, Object> redisTemplate = redisTemplate();
        Cursor<String> cursor = cursor("user:1", "user:2", "user:3");
        doReturn(cursor).when(redisTemplate).scan(any(ScanOptions.class));
        doReturn(3L).when(redisTemplate).delete(any(java.util.Collection.class));
        RedisCacheService cache = new RedisCacheService(redisTemplate, null, 100);

        assertThat(cache.deleteByPrefix("user:")).isEqualTo(3L);

        ArgumentCaptor<ScanOptions> captor = ArgumentCaptor.forClass(ScanOptions.class);
        verify(redisTemplate).scan(captor.capture());
        assertThat(captor.getValue().getPattern()).as("前缀必须转义后拼 *").isEqualTo("user:*");
        assertThat(captor.getValue().getCount()).as("COUNT 取构造时的步长").isEqualTo(100L);
        verify(redisTemplate, never()).keys(anyString());
    }

    @Test
    void deleteByPrefixShouldSplitIntoMultipleBatchesWhenExceedingScanCount() {
        // 105 个 key + 步长 100：必须分两批 DEL，且累加返回（104 个真实命中）
        RedisTemplate<String, Object> redisTemplate = redisTemplate();
        List<String> keys = new ArrayList<>();
        for (int i = 0; i < 105; i++) {
            keys.add("prefix:" + i);
        }
        doReturn(cursor(keys.toArray(new String[0]))).when(redisTemplate).scan(any(ScanOptions.class));
        // doReturn(...).doReturn(...) 对同方法多次调用返回不同值；anyList() 确保匹配 List 参数
        doReturn(100L).doReturn(4L).when(redisTemplate).delete(anyList());
        RedisCacheService cache = new RedisCacheService(redisTemplate, null, 100);

        assertThat(cache.deleteByPrefix("prefix:")).isEqualTo(104L);

        ArgumentCaptor<java.util.Collection<String>> captor = ArgumentCaptor.forClass(java.util.Collection.class);
        verify(redisTemplate, times(2)).delete(captor.capture());
        assertThat(captor.getAllValues().get(0)).as("第一批取满步长").hasSize(100);
        assertThat(captor.getAllValues().get(1)).as("最后一批收尾").hasSize(5);
    }

    @Test
    void deleteByPrefixShouldEscapeGlobMetacharacters() {
        // 前缀里的 * 若不转义会变成通配符，误删同名不同前缀的 key
        RedisTemplate<String, Object> redisTemplate = redisTemplate();
        doReturn(cursor()).when(redisTemplate).scan(any(ScanOptions.class));
        RedisCacheService cache = new RedisCacheService(redisTemplate);

        cache.deleteByPrefix("a*b[");

        ArgumentCaptor<ScanOptions> captor = ArgumentCaptor.forClass(ScanOptions.class);
        verify(redisTemplate).scan(captor.capture());
        assertThat(captor.getValue().getPattern()).isEqualTo("a\\*b\\[*");
    }

    @Test
    void deleteByPrefixShouldRejectEmptyPrefix() {
        RedisCacheService cache = new RedisCacheService(redisTemplate());

        assertThatThrownBy(() -> cache.deleteByPrefix(""))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void batchGetShouldPipelineAllGetsAndSkipMisses() {
        RedisTemplate<String, Object> redisTemplate = redisTemplate();
        // pipeline 结果顺序与入参一致；null 表示未命中，哨兵也按未命中处理
        doReturn(Arrays.asList("v1", null, "__YPBIN_NULL__")).when(redisTemplate).executePipelined((org.springframework.data.redis.core.SessionCallback<?>) org.mockito.ArgumentMatchers.any());
        RedisCacheService cache = new RedisCacheService(redisTemplate);

        Map<String, String> result = cache.batchGet(List.of("k1", "k2", "k3"), String.class);

        assertThat(result).as("只含命中键，未命中与哨兵不放进结果").containsExactly(Map.entry("k1", "v1"));
        verify(redisTemplate).executePipelined((org.springframework.data.redis.core.SessionCallback<?>) org.mockito.ArgumentMatchers.any());
    }

    @Test
    void batchGetShouldReturnEmptyMapForEmptyInput() {
        RedisTemplate<String, Object> redisTemplate = redisTemplate();
        RedisCacheService cache = new RedisCacheService(redisTemplate);

        assertThat(cache.batchGet(List.of(), String.class)).isEmpty();
        verify(redisTemplate, never()).executePipelined((org.springframework.data.redis.core.SessionCallback<?>) org.mockito.ArgumentMatchers.any());
    }

    @Test
    void batchGetShouldRejectNullElementsBeforeSendingPipeline() {
        RedisCacheService cache = new RedisCacheService(redisTemplate());

        assertThatThrownBy(() -> cache.batchGet(Arrays.asList("k1", null), String.class))
            .isInstanceOf(NullPointerException.class);
    }

    @Test
    void batchSetShouldPipelineAllSetsWithTtl() {
        RedisTemplate<String, Object> redisTemplate = redisTemplate();
        doReturn(List.of()).when(redisTemplate).executePipelined((org.springframework.data.redis.core.SessionCallback<?>) org.mockito.ArgumentMatchers.any());
        RedisCacheService cache = new RedisCacheService(redisTemplate);

        Map<String, String> entries = new LinkedHashMap<>();
        entries.put("k1", "v1");
        entries.put("k2", "v2");
        cache.batchSet(entries, Duration.ofMinutes(5));

        verify(redisTemplate).executePipelined((org.springframework.data.redis.core.SessionCallback<?>) org.mockito.ArgumentMatchers.any());
    }

    @Test
    void batchSetShouldSkipRedisOnEmptyInput() {
        RedisTemplate<String, Object> redisTemplate = redisTemplate();
        RedisCacheService cache = new RedisCacheService(redisTemplate);

        cache.batchSet(Map.of(), Duration.ofMinutes(5));

        verify(redisTemplate, never()).executePipelined((org.springframework.data.redis.core.SessionCallback<?>) org.mockito.ArgumentMatchers.any());
    }

    @Test
    void constructorShouldClampScanCount() throws Exception {
        // 越界步长必须夹取到 [100, 500]，否则极端配置会把 Redis 拖入长阻塞或把迭代次数放大
        var field = RedisCacheService.class.getDeclaredField("scanCount");
        field.setAccessible(true);

        RedisTemplate<String, Object> redisTemplate = redisTemplate();
        assertThat(field.get(new RedisCacheService(redisTemplate, null, 1))).isEqualTo(100);
        assertThat(field.get(new RedisCacheService(redisTemplate, null, 10_000))).isEqualTo(500);
        assertThat(field.get(new RedisCacheService(redisTemplate, null, 200))).isEqualTo(200);
        assertThat(field.get(new RedisCacheService(redisTemplate, null, 300))).isEqualTo(300);
    }

    @SuppressWarnings("unchecked")
    private Cursor<String> cursor(String... keys) {
        Cursor<String> cursor = mock(Cursor.class);
        AtomicInteger index = new AtomicInteger();
        when(cursor.hasNext()).thenAnswer(invocation -> index.get() < keys.length);
        when(cursor.next()).thenAnswer(invocation -> keys[index.getAndIncrement()]);
        return cursor;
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
