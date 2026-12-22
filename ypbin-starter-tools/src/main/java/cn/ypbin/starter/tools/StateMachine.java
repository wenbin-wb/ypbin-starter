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

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.BiPredicate;
import org.jspecify.annotations.Nullable;

/**
 * 轻量有限状态机原语（建造者 API、纯 Java、无 Spring 依赖）。
 *
 * <p>面向「订单状态流转」「工单生命周期」这类<strong>转换规则固定、实例数多</strong>的场景：
 * 一个 {@code StateMachine} 实例对应<strong>一个业务实体的运行期状态</strong>，转换规则（表）由建造者
 * 一次性定义、构建后不可变，可在多个实例间安全共享同一张表（各实例通过 {@link #copy()} 复用）。</p>
 *
 * <p><strong>典型用法</strong>：</p>
 * <pre>{@code
 * StateMachine<OrderState, OrderEvent> machine = StateMachine
 *     .<OrderState, OrderEvent>builder(OrderState.DRAFT)
 *     .from(OrderState.DRAFT).on(OrderEvent.SUBMIT).to(OrderState.PENDING)
 *     .from(OrderState.PENDING).on(OrderEvent.APPROVE).to(OrderState.APPROVED)
 *         .action((from, event) -> auditLog.record(from, event))
 *     .from(OrderState.PENDING).on(OrderEvent.REJECT)
 *         .guardedBy((from, event) -> !stock.isEmpty())
 *         .to(OrderState.REJECTED)
 *     .build();
 *
 * OrderState next = machine.fire(OrderEvent.SUBMIT);
 * }</pre>
 *
 * <p><strong>语义约定</strong>：</p>
 * <ul>
 *   <li><b>非法转换一律抛异常</b>：{@code 当前状态}上不存在该事件、或该事件的全部守卫都返回
 *       {@code false}，都抛 {@link IllegalStateException} 并带上当前状态与事件名——这类错误几乎总是
 *       调用方漏判当前状态，静默返回原状态会让问题延后到数据层才暴露。</li>
 *   <li><b>同一 {@code from + event} 可注册多条转换</b>，按注册顺序取第一条守卫通过的；
 *       全都不通过才算非法。这正是「守卫」的用途：同一事件在不同条件下走向不同目标。</li>
 *   <li><b>状态先推进、动作后执行</b>：{@link #fire(Object)} 在持有锁的临界区内先写入新状态再执行
 *       {@code action}，因此动作里读 {@link #currentState()} 看到的是<strong>已迁移</strong>的状态。
 *       动作抛出的异常原样向上传播，此时状态已迁移、不回滚——动作应设计为「通知/审计」这类
 *       可重放的副作用，而非必须与状态严格同生的写操作（后者请放在调用方的事务里）。</li>
 *   <li><b>线程安全</b>：转换表构建后不可变；状态推进与动作执行在同一把实例锁内完成，因此
 *       {@code fire} 是串行化的原子操作。多线程各自持有一份 {@code StateMachine} 实例（每个实体一份）
 *       是推荐用法。</li>
 * </ul>
 *
 * <p>不依赖 Spring，也不需要自动装配：直接 {@code new} 或经建造者创建即可。</p>
 *
 * @param <S> 状态类型（枚举或值对象）
 * @param <E> 事件类型（枚举或值对象）
 * @author wenbin
 * @since 2026-12-22
 */
public final class StateMachine<S, E> {

    /** 转换表：状态 → 事件 → 候选转换（同一事件可有多条，按注册顺序做守卫判定） */
    private final Map<S, Map<E, List<Transition<S, E>>>> transitions;

    /** 初始状态：供 {@link #copy()} 复位使用 */
    private final S initialState;

    /** 当前状态：读写均在实例锁内，volatile 保证无锁读 {@link #currentState()} 的可见性 */
    private volatile S currentState;

    private StateMachine(S initialState, Map<S, Map<E, List<Transition<S, E>>>> transitions) {
        this.initialState = initialState;
        this.transitions = transitions;
        this.currentState = initialState;
    }

    /**
     * 创建建造者（初始状态由 {@link Builder#initial(Object)} 指定；未指定时取第一条转换的
     * {@code from} 状态）。
     *
     * @param <S> 状态类型
     * @param <E> 事件类型
     * @return 建造者
     */
    public static <S, E> Builder<S, E> builder() {
        return new Builder<>();
    }

    /**
     * 创建建造者并直接指定初始状态（最常用入口）。
     *
     * @param initialState 初始状态
     * @param <S>          状态类型
     * @param <E>          事件类型
     * @return 建造者
     */
    public static <S, E> Builder<S, E> builder(S initialState) {
        return new Builder<S, E>().initial(initialState);
    }

    /**
     * 读取当前状态。
     *
     * @return 当前状态，恒非 {@code null}
     */
    public S currentState() {
        return currentState;
    }

    /**
     * 触发事件并推进状态。
     *
     * <p>按「当前状态的候选转换 → 逐条守卫判定 → 取第一条通过者」的顺序处理：先写入新状态，
     * 再执行该转换的动作（动作里读 {@link #currentState()} 即为新状态）。</p>
     *
     * @param event 事件
     * @return 迁移后的新状态
     * @throws IllegalStateException 当前状态上不存在该事件的转换，或该事件的全部守卫都拒绝
     */
    public S fire(E event) {
        Objects.requireNonNull(event, "event 不能为空");
        synchronized (this) {
            S from = currentState;
            Transition<S, E> transition = resolve(from, event);
            currentState = transition.to;
            if (transition.action != null) {
                transition.action.accept(from, event);
            }
            return currentState;
        }
    }

    /**
     * 以同一张（不可变）转换表复制出一个新实例，状态复位到初始状态。
     *
     * <p>典型用途：一个订单状态机的规则在多个订单实例间复用——表只构建一次，每个订单一台机器。</p>
     *
     * @return 状态为初始状态的新实例
     */
    public StateMachine<S, E> copy() {
        return new StateMachine<>(initialState, transitions);
    }

    /**
     * 解析当前状态下该事件对应的转换。
     *
     * @param from  当前状态
     * @param event 事件
     * @return 第一条守卫通过的转换（无守卫视为通过）
     * @throws IllegalStateException 无候选转换，或全部候选转换的守卫均拒绝
     */
    private Transition<S, E> resolve(S from, E event) {
        Map<E, List<Transition<S, E>>> byEvent = transitions.get(from);
        if (byEvent == null) {
            throw new IllegalStateException("状态 " + from + " 上不存在事件 " + event + " 的转换");
        }
        List<Transition<S, E>> candidates = byEvent.get(event);
        if (candidates == null || candidates.isEmpty()) {
            throw new IllegalStateException("状态 " + from + " 上不存在事件 " + event + " 的转换");
        }
        for (Transition<S, E> candidate : candidates) {
            if (candidate.guard == null || candidate.guard.test(from, event)) {
                return candidate;
            }
        }
        throw new IllegalStateException("状态 " + from + " 上事件 " + event + " 的守卫全部拒绝，转换未发生");
    }

    @Override
    public String toString() {
        return "StateMachine{currentState=" + currentState + "}";
    }

    /**
     * 已冻结的转换（构建产物，全字段 final）。
     *
     * @param <S> 状态类型
     * @param <E> 事件类型
     */
    private static final class Transition<S, E> {

        private final S from;
        private final E event;
        private final S to;
        @Nullable
        private final BiPredicate<S, E> guard;
        @Nullable
        private final BiConsumer<S, E> action;

        private Transition(S from, E event, S to, @Nullable BiPredicate<S, E> guard,
                           @Nullable BiConsumer<S, E> action) {
            this.from = from;
            this.event = event;
            this.to = to;
            this.guard = guard;
            this.action = action;
        }
    }

    /**
     * 建造期可变的转换草稿。
     *
     * <p>之所以与 {@link Transition} 分成两个类型：{@code action} 是 {@code to(...)} <em>之后</em>才补上的
     * （链式 API 的顺序如此），故建造期必须可变；而构建产物必须完全不可变，否则构建后继续调用建造者
     * 会悄悄改掉已投产的状态机。</p>
     *
     * @param <S> 状态类型
     * @param <E> 事件类型
     */
    private static final class TransitionDraft<S, E> {

        private final S from;
        private final E event;
        private final S to;
        @Nullable
        private final BiPredicate<S, E> guard;
        @Nullable
        private BiConsumer<S, E> action;

        private TransitionDraft(S from, E event, S to, @Nullable BiPredicate<S, E> guard) {
            this.from = from;
            this.event = event;
            this.to = to;
            this.guard = guard;
        }
    }

    /**
     * 状态机建造者。
     *
     * <p>链式结构：{@code from(状态) → on(事件)} 返回 {@link OnStage}，其 {@code to(目标)} 落定一条转换
     * 并回到本建造者，因此可以继续追加下一条。{@code action(...)} 修饰<strong>最后一条</strong>已落定的
     * 转换（即紧随 {@code to(...)} 调用）。</p>
     *
     * @param <S> 状态类型
     * @param <E> 事件类型
     */
    public static final class Builder<S, E> {

        /** 状态 → 该状态下已注册的转换草稿（LinkedHashMap 保持注册顺序，决定守卫判定顺序） */
        private final Map<S, List<TransitionDraft<S, E>>> drafts = new LinkedHashMap<>();

        @Nullable
        private S initialState;

        /** 最后一条通过 {@code to(...)} 落定的转换，供 {@code action(...)} 补充动作 */
        @Nullable
        private TransitionDraft<S, E> lastRegistered;

        private Builder() {
        }

        /**
         * 指定初始状态。
         *
         * @param state 初始状态
         * @return 本建造者
         */
        public Builder<S, E> initial(S state) {
            this.initialState = Objects.requireNonNull(state, "initialState 不能为空");
            return this;
        }

        /**
         * 声明一条转换的起点状态。
         *
         * @param state 起点状态
         * @return 事件声明阶段
         */
        public FromStage<S, E> from(S state) {
            return new FromStage<>(this, Objects.requireNonNull(state, "from 状态不能为空"));
        }

        /**
         * 为最后一条已落定的转换补充动作。
         *
         * @param action 转换成功后执行的动作（入参为起点状态与触发事件）
         * @return 本建造者
         * @throws IllegalStateException 未先调用 {@code to(...)} 落定转换
         */
        public Builder<S, E> action(BiConsumer<S, E> action) {
            TransitionDraft<S, E> last = lastRegistered;
            if (last == null) {
                throw new IllegalStateException("action(...) 必须紧跟在 to(...) 之后调用");
            }
            last.action = Objects.requireNonNull(action, "action 不能为空");
            return this;
        }

        /**
         * 构建状态机：转换表在此刻冻结，之后继续使用本建造者不会影响已构建实例。
         *
         * @return 状态机实例
         * @throws IllegalStateException 未定义任何转换
         */
        public StateMachine<S, E> build() {
            if (drafts.isEmpty()) {
                throw new IllegalStateException("未定义任何转换：状态机至少要有一条 from/on/to");
            }
            Map<S, Map<E, List<Transition<S, E>>>> table = new LinkedHashMap<>();
            for (Map.Entry<S, List<TransitionDraft<S, E>>> entry : drafts.entrySet()) {
                Map<E, List<Transition<S, E>>> byEvent = new LinkedHashMap<>();
                for (TransitionDraft<S, E> draft : entry.getValue()) {
                    byEvent.computeIfAbsent(draft.event, key -> new ArrayList<>())
                        .add(new Transition<>(draft.from, draft.event, draft.to, draft.guard, draft.action));
                }
                Map<E, List<Transition<S, E>>> frozen = new LinkedHashMap<>();
                byEvent.forEach((event, list) -> frozen.put(event, List.copyOf(list)));
                table.put(entry.getKey(), Collections.unmodifiableMap(frozen));
            }
            S start = initialState;
            if (start == null) {
                // 未显式指定时取第一条转换的 from：避免为了必填项强制所有调用方多写一行
                start = drafts.keySet().iterator().next();
            }
            return new StateMachine<>(start, Collections.unmodifiableMap(table));
        }

        /**
         * 登记一条转换草稿，并记住它供 {@code action(...)} 修饰。
         *
         * @param draft 转换草稿
         */
        private void register(TransitionDraft<S, E> draft) {
            drafts.computeIfAbsent(draft.from, key -> new ArrayList<>()).add(draft);
            lastRegistered = draft;
        }
    }

    /**
     * 事件声明阶段：{@code from(状态).on(事件)}。
     *
     * @param <S> 状态类型
     * @param <E> 事件类型
     */
    public static final class FromStage<S, E> {

        private final Builder<S, E> owner;
        private final S from;

        private FromStage(Builder<S, E> owner, S from) {
            this.owner = owner;
            this.from = from;
        }

        /**
         * 指定触发转换的事件。
         *
         * @param event 事件
         * @return 目标/守卫声明阶段
         */
        public OnStage<S, E> on(E event) {
            return new OnStage<>(owner, from, Objects.requireNonNull(event, "event 不能为空"), null);
        }
    }

    /**
     * 守卫与目标声明阶段：{@code on(事件)[.guardedBy(守卫)].to(目标)}。
     *
     * @param <S> 状态类型
     * @param <E> 事件类型
     */
    public static final class OnStage<S, E> {

        private final Builder<S, E> owner;
        private final S from;
        private final E event;
        @Nullable
        private final BiPredicate<S, E> guard;

        private OnStage(Builder<S, E> owner, S from, E event, @Nullable BiPredicate<S, E> guard) {
            this.owner = owner;
            this.from = from;
            this.event = event;
            this.guard = guard;
        }

        /**
         * 为该转换附加守卫：返回 {@code false} 时本次转换不成立。
         *
         * <p>同一 {@code from + event} 注册多条带守卫的转换即可表达「同一事件在不同条件下走向不同目标」，
         * 判定按注册顺序进行、取第一条守卫通过者。</p>
         *
         * @param guard 守卫谓词（入参为起点状态与触发事件）
         * @return 新的守卫/目标声明阶段
         */
        public OnStage<S, E> guardedBy(BiPredicate<S, E> guard) {
            return new OnStage<>(owner, from, event, Objects.requireNonNull(guard, "guard 不能为空"));
        }

        /**
         * 落定目标状态，并回到建造者以继续追加转换。
         *
         * @param nextState 目标状态
         * @return 建造者
         */
        public Builder<S, E> to(S nextState) {
            owner.register(new TransitionDraft<>(from, event,
                Objects.requireNonNull(nextState, "to 状态不能为空"), guard));
            return owner;
        }
    }
}
