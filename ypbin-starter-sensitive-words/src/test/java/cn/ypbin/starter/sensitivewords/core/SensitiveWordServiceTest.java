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
package cn.ypbin.starter.sensitivewords.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@link SensitiveWordService} 单元测试：DFA 检测、替换、词库热更新与边界。
 *
 * @author wenbin
 * @since 2026-08-05
 */
class SensitiveWordServiceTest {

    /** 大词库规模：用于确认命中语义与顺序不随词条数量变化。 */
    private static final int LARGE_DICTIONARY_SIZE = 20_000;

    /** 词库第一代（与 {@link #service} 初始词库一致）。 */
    private static final List<String> GENERATION_A = List.of("敏感词", "违禁", "bad");

    /** 词库第二代，与第一代无重叠词条。 */
    private static final List<String> GENERATION_B = List.of("新词", "替换");

    /** 同时包含两代词条中所有词的文本，用于判定读到的是哪一代。 */
    private static final String MIXED_TEXT = "敏感词 违禁 bad 新词 替换";

    /** reload 并发测试的读线程数。 */
    private static final int CONCURRENT_READERS = 4;

    /** reload 并发测试的单线程迭代次数（读、写同量级）。 */
    private static final int CONCURRENT_ITERATIONS = 2_000;

    /** reload 并发测试的等待上限（秒），防用例挂死。 */
    private static final long CONCURRENT_TIMEOUT_SECONDS = 60L;

    private final SensitiveWordService service = new SensitiveWordService(GENERATION_A);

    @Test
    void contains_shouldDetectHit() {
        assertThat(service.contains("这是一段敏感词内容")).isTrue();
        assertThat(service.contains("含有 bad 英文词")).isTrue();
        assertThat(service.contains("完全正常的文本")).isFalse();
    }

    @Test
    void contains_withNullOrEmpty_shouldReturnFalse() {
        assertThat(service.contains(null)).isFalse();
        assertThat(service.contains("")).isFalse();
    }

    @Test
    void findAll_shouldReturnAllHitsInOrder() {
        List<String> hits = service.findAll("先违禁再敏感词后 bad");

        assertThat(hits).containsExactly("违禁", "敏感词", "bad");
    }

    @Test
    void findAll_withNoHit_shouldReturnEmpty() {
        assertThat(service.findAll("干净文本")).isEmpty();
        assertThat(service.findAll(null)).isEmpty();
    }

    @Test
    void filter_shouldReplaceHitsWithSameLengthMask() {
        String result = service.filter("这是敏感词和违禁内容", '*');

        // 每个命中字符替换为一个掩码字符，长度保持
        assertThat(result).isEqualTo("这是***和**内容");
    }

    @Test
    void filter_withNoHit_shouldReturnOriginal() {
        assertThat(service.filter("干净文本", '*')).isEqualTo("干净文本");
    }

    @Test
    void reload_shouldSwapWordLibrary() {
        assertThat(service.contains("敏感词")).isTrue();

        service.reload(List.of("新词"));

        // 旧词不再命中，新词生效
        assertThat(service.contains("敏感词")).isFalse();
        assertThat(service.contains("含新词")).isTrue();
    }

    @Test
    void reload_shouldIgnoreNullAndBlankWords() {
        service.reload(Arrays.asList("有效", null, "  ", ""));

        assertThat(service.contains("有效")).isTrue();
        assertThat(service.findAll("有效")).containsExactly("有效");
    }

    @Test
    @DisplayName("大词库：命中集合与顺序不随词条数量变化")
    void findAll_withLargeDictionary_shouldHitInOrder() {
        List<String> words = new ArrayList<>(LARGE_DICTIONARY_SIZE + GENERATION_A.size());
        for (int i = 0; i < LARGE_DICTIONARY_SIZE; i++) {
            // 定宽编号：保证填充词条之间不存在前缀关系，命中集合才是确定的
            words.add(String.format("填充词%06d", i));
        }
        words.addAll(GENERATION_A);
        SensitiveWordService largeService = new SensitiveWordService(words);

        assertThat(largeService.findAll("先违禁再敏感词后 bad")).containsExactly("违禁", "敏感词", "bad");
        assertThat(largeService.findAll("填充词001234 与 填充词009999")).containsExactly("填充词001234", "填充词009999");
        assertThat(largeService.contains("完全正常的文本")).isFalse();
        assertThat(largeService.filter("这是敏感词", '*')).isEqualTo("这是***");
    }

    @Test
    @DisplayName("reload 期间并发读：只会读到完整的一代词典，不抛异常")
    void findAll_duringReload_shouldSeeWholeGenerationOnly() throws Exception {
        SensitiveWordService reloading = new SensitiveWordService(GENERATION_A);
        CountDownLatch startGate = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(CONCURRENT_READERS + 1);
        try {
            List<Future<Integer>> readers = new ArrayList<>(CONCURRENT_READERS);
            for (int reader = 0; reader < CONCURRENT_READERS; reader++) {
                readers.add(pool.submit(() -> {
                    startGate.await();
                    for (int round = 0; round < CONCURRENT_ITERATIONS; round++) {
                        // 命中的词只可能全部来自旧代或全部来自新代，绝不混代，更不会抛异常
                        assertThat(reloading.findAll(MIXED_TEXT)).isIn(GENERATION_A, GENERATION_B);
                        assertThat(reloading.contains(MIXED_TEXT)).isTrue();
                    }
                    return CONCURRENT_ITERATIONS;
                }));
            }
            Future<?> reloader = pool.submit(() -> {
                startGate.await();
                for (int round = 0; round < CONCURRENT_ITERATIONS; round++) {
                    reloading.reload(round % 2 == 0 ? GENERATION_B : GENERATION_A);
                }
                return null;
            });
            startGate.countDown();
            for (Future<Integer> reader : readers) {
                assertThat(reader.get(CONCURRENT_TIMEOUT_SECONDS, TimeUnit.SECONDS)).isEqualTo(CONCURRENT_ITERATIONS);
            }
            reloader.get(CONCURRENT_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
    }
}
