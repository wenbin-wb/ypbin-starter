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
package cn.ypbin.starter.data.core;

import org.jspecify.annotations.NullMarked;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 事务提交后执行工具。
 *
 * <p>提供 {@link #execute(Runnable)} 方法：</p>
 * <ul>
 *   <li>当前有活跃事务时，在事务成功提交后执行任务（通过 {@link TransactionSynchronization#afterCommit()}）；
 *       若事务回滚，任务不会执行。</li>
 *   <li>无活跃事务时，立即同步执行任务。</li>
 * </ul>
 *
 * <p>典型使用场景：发送消息、清除缓存、触发异步任务——这些副作用需要保证数据库数据已持久化后再执行，
 * 避免 "消息先发出、事务随后回滚" 造成数据不一致。</p>
 *
 * <pre>{@code
 * @Autowired
 * private TransactionAfterCommit transactionAfterCommit;
 *
 * public void createUser(UserDO user) {
 *     userMapper.insert(user);
 *     transactionAfterCommit.execute(() -> eventBus.publish(new UserCreatedEvent(user.getId())));
 * }
 * }</pre>
 *
 * @author wenbin
 * @since 2026-12-22
 */
@NullMarked
public class TransactionAfterCommit {

    private static final Logger log = LoggerFactory.getLogger(TransactionAfterCommit.class);

    /**
     * 在事务提交后执行任务；若当前无活跃事务则立即执行。
     *
     * @param task 待执行的任务，不可为 {@code null}
     */
    public void execute(Runnable task) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    runTask(task);
                }
            });
        } else {
            runTask(task);
        }
    }

    /**
     * 执行任务并捕获异常（避免单个任务异常中断整体流程）。
     *
     * @param task 待执行的任务
     */
    private static void runTask(Runnable task) {
        try {
            task.run();
        } catch (Exception ex) {
            log.error("[ypbin-starter] TransactionAfterCommit 任务执行失败", ex);
            throw ex;
        }
    }
}
