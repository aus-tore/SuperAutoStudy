package com.tihai.factory;

import com.tihai.queue.PriorityTaskWrapper;

import java.util.concurrent.RejectedExecutionHandler;
import java.util.concurrent.ThreadPoolExecutor; // 关键修正：使用JDK标准线程池类

/**
 * 自定义拒绝策略（优先级降级重试）
 */
public class PriorityRejectPolicy implements RejectedExecutionHandler {

    @Override
    public void rejectedExecution(Runnable r, ThreadPoolExecutor executor) {
        if (executor.isShutdown()) {
            return;
        }

        if (r instanceof PriorityTaskWrapper) {
            PriorityTaskWrapper task = (PriorityTaskWrapper) r;
            if(task.getPriority()>=1){
                task.decreasePriority(1); // 优先级降级
            }
            // 直接放回队列，避免 executor.execute 再次触发本策略导致无限递归/栈溢出
            if (!executor.getQueue().offer(task)) {
                System.err.println("任务被拒绝且队列已满，已丢弃: taskId=" + task.getTaskId());
            }
        }
    }
}