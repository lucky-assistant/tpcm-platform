package com.acjs.tpcm.framework.orm;

import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 事务生命周期辅助工具类
 * <p>
 * 用于在写事务提交后再执行缓存清理、会话踢出或异步通知等外部副作用，
 * 避免事务回滚后外部状态已被提前破坏。
 * </p>
 */
public final class TransactionUtils {

    private TransactionUtils() {
    }

    /**
     * 在当前 Spring 事务提交后执行回调；若当前无活跃事务则立即执行。
     *
     * @param action 待执行的后置动作（为 {@code null} 时直接忽略）
     */
    public static void afterCommit(Runnable action) {
        if (action == null) {
            return;
        }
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
