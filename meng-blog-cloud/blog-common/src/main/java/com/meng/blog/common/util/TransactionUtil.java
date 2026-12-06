package com.meng.blog.common.util;

import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 本地事务同步工具
 * <p>
 * 专门解决「数据库事务提交时机」与「外部副作用（删 Redis 缓存、发 MQ 消息）」之间的顺序陷阱：
 * <ul>
 *     <li>陷阱 1：在 {@code @Transactional} 方法内部删完缓存，事务还没 commit，
 *         此时并发读请求回源查到未提交前的旧数据并写回缓存，造成脏缓存。</li>
 *     <li>陷阱 2：在 {@code @Transactional} 方法内部发完 MQ 消息，随后本地事务因后续异常回滚，
 *         下游服务却已经收到并消费了这条“幽灵消息”。</li>
 * </ul>
 * 使用 {@link #afterCommit(Runnable)} 可确保动作严格在本地事务真正 commit 成功之后才触发。
 */
public class TransactionUtil {

    private TransactionUtil() {
    }

    public static void afterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }
}
