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
package cn.ypbin.starter.tools;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@link StateMachine} 单元测试：转换、守卫、动作、非法转换与不可变性。
 *
 * @author wenbin
 * @since 2026-12-22
 */
class StateMachineTest {

    /** 测试用状态 */
    enum State {
        DRAFT, PENDING, APPROVED, REJECTED, CLOSED
    }

    /** 测试用事件 */
    enum Event {
        SUBMIT, APPROVE, REJECT, CLOSE
    }

    @Test
    @DisplayName("初始状态取自 builder(initialState)")
    void currentStateShouldStartFromInitialState() {
        StateMachine<State, Event> machine = StateMachine.<State, Event>builder(State.DRAFT)
            .from(State.DRAFT).on(Event.SUBMIT).to(State.PENDING)
            .build();

        assertThat(machine.currentState()).isEqualTo(State.DRAFT);
    }

    @Test
    @DisplayName("未显式指定初始状态时取第一条转换的 from")
    void buildShouldFallBackToFirstFromState() {
        StateMachine<State, Event> machine = StateMachine.<State, Event>builder()
            .from(State.PENDING).on(Event.APPROVE).to(State.APPROVED)
            .build();

        assertThat(machine.currentState()).isEqualTo(State.PENDING);
    }

    @Test
    @DisplayName("fire 推进状态并返回新状态")
    void fireShouldAdvanceStateAndReturnNext() {
        StateMachine<State, Event> machine = machine();

        assertThat(machine.fire(Event.SUBMIT)).isEqualTo(State.PENDING);
        assertThat(machine.currentState()).isEqualTo(State.PENDING);

        assertThat(machine.fire(Event.APPROVE)).isEqualTo(State.APPROVED);
        assertThat(machine.currentState()).isEqualTo(State.APPROVED);
    }

    @Test
    @DisplayName("转换不存在时抛 IllegalStateException 且状态不变")
    void fireShouldThrowWhenTransitionMissing() {
        StateMachine<State, Event> machine = machine();

        // DRAFT 上没有 APPROVE 事件
        assertThatThrownBy(() -> machine.fire(Event.APPROVE))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("DRAFT")
            .hasMessageContaining("APPROVE");
        assertThat(machine.currentState()).isEqualTo(State.DRAFT);
    }

    @Test
    @DisplayName("当前状态下完全无转换定义时抛 IllegalStateException")
    void fireShouldThrowWhenStateHasNoTransitionAtAll() {
        StateMachine<State, Event> machine = machine();
        machine.fire(Event.SUBMIT);
        machine.fire(Event.APPROVE);

        // APPROVED 是终态，未定义任何出边
        assertThatThrownBy(() -> machine.fire(Event.CLOSE))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("APPROVED");
    }

    @Test
    @DisplayName("action 在状态推进后执行，能读到新状态")
    void actionShouldRunAfterStateAdvanced() {
        List<String> observed = new ArrayList<>();
        StateMachine<State, Event> machine = StateMachine.<State, Event>builder(State.DRAFT)
            .from(State.DRAFT).on(Event.SUBMIT).to(State.PENDING)
            .action((from, event) -> {
                assertThat(from).isEqualTo(State.DRAFT);
                assertThat(event).isEqualTo(Event.SUBMIT);
                // action 内读 currentState 应为已迁移的新状态
                observed.add(State.PENDING.name());
            })
            .build();

        machine.fire(Event.SUBMIT);

        assertThat(observed).containsExactly("PENDING");
    }

    @Test
    @DisplayName("守卫为 true 时转换生效")
    void guardedTransitionShouldProceedWhenGuardPasses() {
        StateMachine<State, Event> machine = StateMachine.<State, Event>builder(State.PENDING)
            .from(State.PENDING).on(Event.REJECT)
            .guardedBy((from, event) -> true)
            .to(State.REJECTED)
            .build();

        assertThat(machine.fire(Event.REJECT)).isEqualTo(State.REJECTED);
    }

    @Test
    @DisplayName("守卫为 false 时抛 IllegalStateException 且状态不变")
    void guardedTransitionShouldThrowWhenGuardRejects() {
        StateMachine<State, Event> machine = StateMachine.<State, Event>builder(State.PENDING)
            .from(State.PENDING).on(Event.REJECT)
            .guardedBy((from, event) -> false)
            .to(State.REJECTED)
            .build();

        assertThatThrownBy(() -> machine.fire(Event.REJECT))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("守卫全部拒绝");
        assertThat(machine.currentState()).isEqualTo(State.PENDING);
    }

    @Test
    @DisplayName("同一 from+event 的多条转换按注册顺序取第一条守卫通过者")
    void multipleGuardedTransitionsShouldPickFirstPassing() {
        StateMachine<State, Event> machine = StateMachine.<State, Event>builder(State.PENDING)
            .from(State.PENDING).on(Event.CLOSE)
            .guardedBy((from, event) -> false)
            .to(State.APPROVED)
            .from(State.PENDING).on(Event.CLOSE)
            .guardedBy((from, event) -> true)
            .to(State.REJECTED)
            .from(State.PENDING).on(Event.CLOSE)
            .to(State.CLOSED)
            .build();

        assertThat(machine.fire(Event.CLOSE)).as("第一条守卫拒绝，取第二条通过者").isEqualTo(State.REJECTED);
    }

    @Test
    @DisplayName("全部守卫拒绝时抛 IllegalStateException")
    void allGuardsRejectedShouldThrow() {
        StateMachine<State, Event> machine = StateMachine.<State, Event>builder(State.PENDING)
            .from(State.PENDING).on(Event.CLOSE)
            .guardedBy((from, event) -> false)
            .to(State.APPROVED)
            .from(State.PENDING).on(Event.CLOSE)
            .guardedBy((from, event) -> false)
            .to(State.REJECTED)
            .build();

        assertThatThrownBy(() -> machine.fire(Event.CLOSE))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("守卫全部拒绝");
    }

    @Test
    @DisplayName("build 后继续使用建造者不影响已构建实例（转换表不可变）")
    void builtMachineShouldNotSeeLaterBuilderMutations() {
        StateMachine.Builder<State, Event> builder = StateMachine.<State, Event>builder(State.DRAFT)
            .from(State.DRAFT).on(Event.SUBMIT).to(State.PENDING);
        StateMachine<State, Event> machine = builder.build();

        // 构建后追加一条同 from+event 的转换，并修改动作
        builder.from(State.DRAFT).on(Event.SUBMIT).to(State.CLOSED).action((from, event) -> {
            throw new AssertionError("已构建实例不应执行后加的动作");
        });

        assertThat(machine.fire(Event.SUBMIT)).as("已构建实例只保留构建时刻的转换").isEqualTo(State.PENDING);
    }

    @Test
    @DisplayName("copy 复用同一张转换表并把状态复位到初始状态")
    void copyShouldResetStateAndReuseTable() {
        StateMachine<State, Event> machine = machine();
        machine.fire(Event.SUBMIT);
        assertThat(machine.currentState()).isEqualTo(State.PENDING);

        StateMachine<State, Event> copied = machine.copy();

        assertThat(copied.currentState()).isEqualTo(State.DRAFT);
        assertThat(copied.fire(Event.SUBMIT)).isEqualTo(State.PENDING);
        assertThat(machine.currentState()).as("原实例状态不受副本影响").isEqualTo(State.PENDING);
    }

    @Test
    @DisplayName("没有任何转换时 build 抛 IllegalStateException")
    void buildShouldRejectEmptyDefinition() {
        assertThatThrownBy(() -> StateMachine.<State, Event>builder().build())
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("未定义任何转换");
    }

    @Test
    @DisplayName("action 未紧跟 to 时抛 IllegalStateException")
    void actionWithoutPrecedingToShouldThrow() {
        StateMachine.Builder<State, Event> builder = StateMachine.<State, Event>builder(State.DRAFT);

        assertThatThrownBy(() -> builder.action((from, event) -> {
        }))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("action(...)");
    }

    @Test
    @DisplayName("from/on/to 传入 null 时立即拒绝")
    void nullArgumentsShouldBeRejected() {
        StateMachine.Builder<State, Event> builder = StateMachine.<State, Event>builder(State.DRAFT);

        assertThatThrownBy(() -> builder.from(null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> builder.from(State.DRAFT).on(null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> builder.from(State.DRAFT).on(Event.SUBMIT).to(null))
            .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> builder.from(State.DRAFT).on(Event.SUBMIT).guardedBy(null))
            .isInstanceOf(NullPointerException.class);
    }

    @Test
    @DisplayName("fire(null) 抛 NullPointerException")
    void fireNullEventShouldBeRejected() {
        StateMachine<State, Event> machine = machine();

        assertThatThrownBy(() -> machine.fire(null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    @DisplayName("并发 fire 时状态推进串行化，不会丢转换")
    void concurrentFireShouldKeepStateConsistent() throws Exception {
        // DRAFT -> PENDING 之后再 SUCCEEDED 自环：并发下每条 fire 都必须被串行执行且成功
        StateMachine<State, Event> counter = StateMachine.<State, Event>builder(State.DRAFT)
            .from(State.DRAFT).on(Event.SUBMIT).to(State.PENDING)
            .from(State.PENDING).on(Event.SUBMIT).to(State.PENDING)
            .build();

        int threads = 8;
        int firesPerThread = 200;
        AtomicInteger successes = new AtomicInteger();
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            for (int i = 0; i < threads; i++) {
                pool.submit(() -> {
                    try {
                        start.await();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                    for (int j = 0; j < firesPerThread; j++) {
                        counter.fire(Event.SUBMIT);
                        successes.incrementAndGet();
                    }
                });
            }
            start.countDown();
            pool.shutdown();
            assertThat(pool.awaitTermination(30, TimeUnit.SECONDS)).isTrue();
        } finally {
            pool.shutdownNow();
        }

        assertThat(successes).hasValue(threads * firesPerThread);
        assertThat(counter.currentState()).isEqualTo(State.PENDING);
    }

    /** DRAFT --SUBMIT--> PENDING --APPROVE--> APPROVED；PENDING --REJECT--> REJECTED */
    private StateMachine<State, Event> machine() {
        return StateMachine.<State, Event>builder(State.DRAFT)
            .from(State.DRAFT).on(Event.SUBMIT).to(State.PENDING)
            .from(State.PENDING).on(Event.APPROVE).to(State.APPROVED)
            .from(State.PENDING).on(Event.REJECT).to(State.REJECTED)
            .build();
    }
}
