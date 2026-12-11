package com.tihai.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.tihai.common.R;
import com.tihai.domain.chaoxing.SuperStarLog;
import com.tihai.domain.chaoxing.SuperStarTask;
import com.tihai.service.superstar.QuestionAnswerService;
import com.tihai.service.superstar.SuperStarLogService;
import com.tihai.service.superstar.impl.SuperStarTaskServiceImpl;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * @Copyright : DuanInnovator
 * @Description : 控制台数据接口（任务队列、学习日志、健康检查、任务重启），供桌面端页面调用
 **/
@RestController
@RequestMapping("/chaoxing/dashboard")
public class SuperStarDashboardController {

    @Autowired
    private SuperStarTaskServiceImpl taskService;

    @Autowired
    private SuperStarLogService logService;

    @Autowired
    private QuestionAnswerService questionAnswerService;

    @Autowired
    private com.tihai.manager.RunningTaskRegistry runningTaskRegistry;

    /**
     * 单门课程一键作答
     */
    @PostMapping("/answer/course")
    public R answerCourse(@RequestParam String account, @RequestParam String course) {
        String err = questionAnswerService.startCourse(account, course);
        return err == null ? R.ok("已启动作答任务") : R.error(400, err);
    }

    /**
     * 账号下全部课程一键作答
     */
    @PostMapping("/answer/account")
    public R answerAccount(@RequestParam String account) {
        String err = questionAnswerService.startAccount(account);
        return err == null ? R.ok("已启动全部作答") : R.error(400, err);
    }

    /**
     * 作答进度（按账号查所有课程）
     */
    @GetMapping("/answer/progress")
    public R answerProgress(@RequestParam String account) {
        return R.ok().put(questionAnswerService.progress(account));
    }

    /**
     * 任务队列列表（密码脱敏）
     */
    @GetMapping("/tasks")
    public R tasks() {
        LambdaQueryWrapper<SuperStarTask> wrapper = new LambdaQueryWrapper<>();
        wrapper.orderByDesc(SuperStarTask::getCreatTime).last("limit 100");
        List<SuperStarTask> tasks = taskService.list(wrapper);
        tasks.forEach(task -> task.setPassword(null));
        return R.ok().put(tasks);
    }

    /**
     * 学习日志列表（最近100条）
     */
    @GetMapping("/logs")
    public R logs() {
        LambdaQueryWrapper<SuperStarLog> wrapper = new LambdaQueryWrapper<>();
        wrapper.orderByDesc(SuperStarLog::getId).last("limit 100");
        return R.ok().put(logService.list(wrapper));
    }

    /**
     * 健康检查 + 各状态任务数量统计
     */
    @GetMapping("/health")
    public R health() {
        Map<String, Object> data = new HashMap<>();
        data.put("app", true);
        data.put("time", LocalDateTime.now().toString());
        Map<Integer, Long> counts = new HashMap<>();
        for (int status = 0; status <= 6; status++) {
            LambdaQueryWrapper<SuperStarTask> wrapper = new LambdaQueryWrapper<>();
            wrapper.eq(SuperStarTask::getStatus, status);
            counts.put(status, (long) taskService.count(wrapper));
        }
        data.put("statusCounts", counts);
        return R.ok().put(data);
    }

    /**
     * 重启单个任务：重置为待处理、重试次数清零并重新进入线程池
     */
    @PostMapping("/tasks/{id}/restart")
    public R restart(@PathVariable String id) {
        SuperStarTask task = taskService.getById(id);
        if (task == null) {
            return R.error(404, "任务不存在");
        }
        task.setStatus(0);
        task.setRetryCount(0);
        taskService.updateById(task);
        taskService.startChaoxingTask();
        return R.ok();
    }

    /**
     * 暂停指定课程：当前任务点在下一个任务点前退出，让出线程池给其他待办课程
     */
    @PostMapping("/pause")
    public R pause(@RequestParam String account, @RequestParam String course) {
        if (!runningTaskRegistry.isCourseRunning(account, course)) {
            return R.error(400, "该课程当前没有在运行");
        }
        runningTaskRegistry.pause(account, course);
        return R.ok("已暂停，正在停止该课程");
    }

    /**
     * 关闭前自检：统计未完成任务数量，供前端“一键关闭”弹窗确认
     */
    @GetMapping("/selfcheck")
    public R selfcheck() {
        Map<String, Object> data = new HashMap<>();
        Map<Integer, Long> counts = new HashMap<>();
        for (int status = 0; status <= 6; status++) {
            LambdaQueryWrapper<SuperStarTask> wrapper = new LambdaQueryWrapper<>();
            wrapper.eq(SuperStarTask::getStatus, status);
            counts.put(status, (long) taskService.count(wrapper));
        }
        long unfinished = counts.getOrDefault(0, 0L) + counts.getOrDefault(1, 0L)
                + counts.getOrDefault(2, 0L) + counts.getOrDefault(3, 0L)
                + counts.getOrDefault(6, 0L);
        data.put("statusCounts", counts);
        data.put("unfinished", unfinished);
        data.put("finished", counts.getOrDefault(4, 0L));
        return R.ok().put(data);
    }

    /**
     * 一键关闭：停止刷课线程池后退出程序（守护进程检测到主动退出后不会再拉起）
     */
    @PostMapping("/shutdown")
    public R shutdown() {
        exitLater(true);
        return R.ok("正在退出程序");
    }

    /**
     * 单独重启后端：进程退出后由守护进程（watchdog）自动拉起；没有守护进程时需手动 start.bat
     */
    @PostMapping("/backend/restart")
    public R restartBackend() {
        exitLater(false);
        return R.ok("后端正在重启，请稍候刷新页面");
    }

    private void exitLater(boolean fullShutdown) {
        Thread t = new Thread(() -> {
            try {
                if (fullShutdown) {
                    new Thread(() -> {
                        try {
                            taskService.shutdownThreadPoolGracefully();
                        } catch (Exception ignore) {
                        }
                    }).start();
                }
                Thread.sleep(fullShutdown ? 3000 : 800);
            } catch (InterruptedException ignore) {
                Thread.currentThread().interrupt();
            }
            System.exit(0);
        }, fullShutdown ? "shutdown-hook" : "restart-hook");
        t.setDaemon(false);
        t.start();
    }
}
