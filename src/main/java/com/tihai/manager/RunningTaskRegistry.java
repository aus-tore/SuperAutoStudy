package com.tihai.manager;

import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * @Description : 正在执行的刷课任务登记表，用于作答时判断账号是否仍在刷课
 **/
@Component
public class RunningTaskRegistry {

    private final Map<String, Integer> accountRunning = new ConcurrentHashMap<>();
    private final Set<String> courseRunning = ConcurrentHashMap.newKeySet();
    /** 用户手动暂停的课程（account|course），刷课线程检测到后退出，让出线程池 */
    private final Set<String> pausedCourse = ConcurrentHashMap.newKeySet();

    public void start(String account, String courseName) {
        if (account == null || account.isEmpty()) {
            return;
        }
        accountRunning.merge(account, 1, Integer::sum);
        if (courseName != null && !courseName.isEmpty()) {
            courseRunning.add(account + "|" + courseName);
        }
    }

    public void end(String account, String courseName) {
        if (account == null || account.isEmpty()) {
            return;
        }
        accountRunning.computeIfPresent(account, (k, v) -> v <= 1 ? null : v - 1);
        if (courseName != null && !courseName.isEmpty()) {
            courseRunning.remove(account + "|" + courseName);
        }
    }

    public boolean isAccountRunning(String account) {
        return account != null && accountRunning.containsKey(account);
    }

    public boolean isCourseRunning(String account, String courseName) {
        return account != null && courseName != null && courseRunning.contains(account + "|" + courseName);
    }

    /** 暂停指定课程：刷课线程会在下一个任务点前退出 */
    public void pause(String account, String courseName) {
        if (account == null || courseName == null) {
            return;
        }
        pausedCourse.add(account + "|" + courseName);
    }

    /** 清除暂停标记（任务结束后调用，避免下次重启立刻又被暂停） */
    public void clearPause(String account, String courseName) {
        if (account == null || courseName == null) {
            return;
        }
        pausedCourse.remove(account + "|" + courseName);
    }

    public boolean isPaused(String account, String courseName) {
        return account != null && courseName != null && pausedCourse.contains(account + "|" + courseName);
    }
}
