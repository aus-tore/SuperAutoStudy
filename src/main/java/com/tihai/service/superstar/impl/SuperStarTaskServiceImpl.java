package com.tihai.service.superstar.impl;

import com.alibaba.nacos.api.exception.NacosException;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.tihai.common.*;
import com.tihai.constant.GlobalConstant;
import com.tihai.constant.JobTypeConstant;
import com.tihai.constant.RetryConstant;
import com.tihai.domain.chaoxing.SuperStarLog;
import com.tihai.domain.chaoxing.SuperStarTask;
import com.tihai.domain.chaoxing.WkUser;
import com.tihai.dubbo.dto.CourseSubmitTaskDTO;
import com.tihai.dubbo.pojo.course.Course;
import com.tihai.enums.BizCodeEnum;
import com.tihai.enums.WkTaskStatusEnum;
import com.tihai.exception.BusinessException;
import com.tihai.exception.TaskPausedException;
import com.tihai.factory.CustomThreadFactory;
import com.tihai.factory.PriorityRejectPolicy;
import com.tihai.manager.RollBackManager;
import com.tihai.manager.RunningTaskRegistry;
import com.tihai.mapper.SuperStarMapper;
import com.tihai.properties.StudyProperties;
import com.tihai.properties.ThreadPoolProperties;
import com.tihai.queue.PriorityTaskWrapper;
import com.tihai.service.superstar.SuperStarLogService;
import com.tihai.service.superstar.QuestionAnswerService;
import com.tihai.service.superstar.SuperStarLoginService;
import com.tihai.service.superstar.SuperStarTaskService;
import com.tihai.service.superstar.SuperStarUserService;
import com.tihai.utils.CourseUtil;
import com.tihai.utils.Decode;
import com.tihai.utils.ServerInfoUtil;
import lombok.extern.slf4j.Slf4j;
import ma.glasnost.orika.MapperFacade;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import javax.annotation.PostConstruct;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.*;


/**
 * @Copyright : DuanInnovator
 * @Description : 超星学习通-任务启动和实现
 * @Author : DuanInnovator
 * @CreateTime : 2025/4/26
 * @Link : <a href="https://github.com/DuanInnovator/TiHaiWuYou-Admin/tree/mine-admin">...</a>
 **/
@Service
@Slf4j
public class SuperStarTaskServiceImpl extends ServiceImpl<SuperStarMapper, SuperStarTask> implements SuperStarTaskService {

    @Autowired
    private MapperFacade mapperFacade;

    @Autowired
    private ThreadPoolExecutor taskExecutor;

    @Autowired
    private SuperStarUserService userService;

    @Autowired
    private CourseUtil courseUtil;

    @Autowired
    private SuperStarLogService superStarLogService;

    @Autowired
    private SuperStarLoginService loginService;

    @Autowired
    private RollBackManager rb;

    @Autowired
    private RunningTaskRegistry runningTaskRegistry;

    @Autowired
    private ServerInfoUtil serverInfoUtil;

    @Autowired
    private ThreadPoolProperties config;

    @Autowired
    private StudyProperties studyProperties;

    @Autowired
    private QuestionAnswerService questionAnswerService;


    private volatile boolean isShuttingDown = false;
    private final Object shutdownLock = new Object();


    // 日志批量保存的缓冲队列
    private final BlockingQueue<SuperStarLog> logQueue = new LinkedBlockingQueue<>();
    private final ConcurrentHashMap<Long, SuperStarLog> logMap = new ConcurrentHashMap<>();

    public SuperStarTaskServiceImpl() throws NacosException {
    }

    public void shutdownThreadPoolGracefully() throws NacosException {
        // 提前检查减少同步块竞争
        if (isShuttingDown || taskExecutor.isShutdown()) {
            return;
        }

        synchronized (shutdownLock) {
            // 再次检查（双重检查锁模式）
            if (isShuttingDown || taskExecutor.isShutdown()) {
                return;
            }
            isShuttingDown = true;

            try {
                // 1. 停止接受新任务
                taskExecutor.shutdown();
                log.info("线程池开始关闭，等待现有任务完成...");

                // 2. 分阶段等待
                // 第一阶段：等待正常完成
                if (!taskExecutor.awaitTermination(1, TimeUnit.MINUTES)) {
                    log.warn("等待超时，尝试强制停止剩余任务...");

                    // 第二阶段：强制停止
                    List<Runnable> unfinishedTasks = taskExecutor.shutdownNow();

                    // 3. 处理未完成任务
                    if (!unfinishedTasks.isEmpty()) {
                        log.warn("有{}个任务被强制停止，开始回滚状态...", unfinishedTasks.size());
                        processUnfinishedTasks(unfinishedTasks);
                    }

                    // 最后检查
                    if (!taskExecutor.awaitTermination(1, TimeUnit.MINUTES)) {
                        log.error("线程池最终未能完全关闭");
                    }
                }
            } catch (InterruptedException e) {
                // 处理中断
                List<Runnable> unfinishedTasks = taskExecutor.shutdownNow();
                if (!unfinishedTasks.isEmpty()) {
                    processUnfinishedTasks(unfinishedTasks);
                }
                Thread.currentThread().interrupt();
                throw new NacosException(NacosException.SERVER_ERROR, "线程池关闭被中断");
            } finally {
                log.info("线程池关闭完成，当前状态: isShutdown={}, isTerminated={}",
                        taskExecutor.isShutdown(), taskExecutor.isTerminated());

            }
        }
    }

    private void processUnfinishedTasks(List<Runnable> unfinishedTasks) {
        unfinishedTasks.forEach(task -> {
            if (task instanceof PriorityTaskWrapper) {
                String taskId = ((PriorityTaskWrapper) task).getTaskId();
                try {
                    SuperStarTask dbTask = this.getById(taskId);
                    if (dbTask != null &&
                            (WkTaskStatusEnum.PROCESSING.getCode().equals(dbTask.getStatus()) ||
                                    WkTaskStatusEnum.EXAM.getCode().equals(dbTask.getStatus()))) {
                        dbTask.setStatus(WkTaskStatusEnum.PAUSED.getCode());
                        this.updateById(dbTask);
                    }
                } catch (Exception e) {
                    log.error("回滚任务状态失败, taskId={}", taskId, e);
                }
            }
        });
    }

    public void restartThreadPoolAndTasks() {
        synchronized (shutdownLock) {
            if (!taskExecutor.isShutdown()) {
                return;
            }

            BlockingQueue<Runnable> queue = new PriorityBlockingQueue<>(config.getQueueCapacity());

            // 重新构建线程池
            taskExecutor = new ThreadPoolExecutor(
                    config.getCoreSize(),
                    config.getMaxSize(),
                    config.getKeepAlive(),
                    TimeUnit.SECONDS,
                    queue,
                    new CustomThreadFactory(config.getThreadNamePrefix()),
                    new PriorityRejectPolicy()
            );
            taskExecutor.allowCoreThreadTimeOut(config.isAllowCoreThreadTimeout());
            this.startChaoxingTask();
        }
    }

    @PostConstruct
    public void init() {
        // 启动一个单独的线程来处理日志的批量保存
        new Thread(this::batchSaveLogs).start();
        // 重启后线程池里的队列任务与执行中的线程都已丢失，把残留的“队列中/进行中”重置为待处理，避免任务永远卡住
        try {
            this.update(new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<SuperStarTask>()
                    .in(SuperStarTask::getStatus, WkTaskStatusEnum.QUEUE.getCode(), WkTaskStatusEnum.PROCESSING.getCode())
                    .set(SuperStarTask::getStatus, WkTaskStatusEnum.PENDING.getCode()));
        } catch (Exception e) {
            log.error("重置排队任务状态失败", e);
        }
    }

    private void batchSaveLogs() {
        List<SuperStarLog> batch = new ArrayList<>(100);
        while (!Thread.currentThread().isInterrupted()) {
            try {
                SuperStarLog log = logQueue.poll(1, TimeUnit.SECONDS);
                if (log != null) {
                    batch.add(log);
                    logMap.put(log.getId(), log); // 合并更新
                }
                // 批量保存条件：达到100条或超时
                if (batch.size() >= 100 || (log == null && !batch.isEmpty())) {
                    List<SuperStarLog> toSave = new ArrayList<>(logMap.values());

                    // 为该批次所有日志统一补上机器号，而不是只补最后一条
                    try {
                        String machineNum = serverInfoUtil.getCurrentServerInstance();
                        for (SuperStarLog entry : toSave) {
                            entry.setMachineNum(machineNum);
                        }
                    } catch (NacosException e) {
                        // 获取机器号失败不应杀死日志线程，继续保存
                        System.err.println("获取机器号失败: " + e.getMessage());
                    }
                    superStarLogService.saveOrUpdateBatch(toSave);
                    logMap.clear();
                    batch.clear();

                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                // 任何异常都不能终止日志批保存线程
                System.err.println("日志批量保存异常: " + e.getMessage());
            }
        }
    }

    private SuperStarLog createNewLog(SuperStarTask task) {
        SuperStarLog log = mapperFacade.map(task, SuperStarLog.class);
        log.setStartTime(LocalDateTime.now());
        log.setStatus(WkTaskStatusEnum.PROCESSING.getCode());
        // 首次插入，获取自增ID
        superStarLogService.save(log);
        return log;
    }

    /**
     * 根据账号和课程id获取超星学习任务
     *
     * @param loginAccount 账号
     * @param courseId     课程id
     */
    @Override
    public SuperStarTask getSuperStarTask(String loginAccount, String courseId) {
        LambdaQueryWrapper<SuperStarTask> superStarTaskLambdaQueryWrapper = new LambdaQueryWrapper<>();
        superStarTaskLambdaQueryWrapper.eq(SuperStarTask::getLoginAccount, loginAccount);
        superStarTaskLambdaQueryWrapper.eq(SuperStarTask::getCourseId, courseId);
        return this.getOne(superStarTaskLambdaQueryWrapper);
    }

    /**
     * 根据账号和课程id获取超星学习任务
     *
     * @param loginAccount 账号
     * @param courseName   课程名
     */
    @Override
    public SuperStarTask getSuperStarTaskByCourseName(String loginAccount, String courseName) {
        LambdaQueryWrapper<SuperStarTask> superStarTaskLambdaQueryWrapper = new LambdaQueryWrapper<>();
        superStarTaskLambdaQueryWrapper.eq(SuperStarTask::getLoginAccount, loginAccount);
        superStarTaskLambdaQueryWrapper.eq(SuperStarTask::getCourseName, courseName);
        return this.getOne(superStarTaskLambdaQueryWrapper);
    }

    /**
     * 添加任务到等待队列
     *
     * @param courseSubmitTaskDTO 任务信息
     * @throws NacosException nacos异常
     */
    public void addChaoXingTask(CourseSubmitTaskDTO courseSubmitTaskDTO) throws NacosException {
        SuperStarTask task = null;
        if (courseSubmitTaskDTO.getCourseId() == null) {
            task = getSuperStarTaskByCourseName(courseSubmitTaskDTO.getLoginAccount(), courseSubmitTaskDTO.getCourseName());
        } else {
            task = getSuperStarTask(courseSubmitTaskDTO.getLoginAccount(), courseSubmitTaskDTO.getCourseId());
        }
        if (task == null) {
            SuperStarTask chaoXingTask = mapperFacade.map(courseSubmitTaskDTO, SuperStarTask.class);
            chaoXingTask.setStatus(WkTaskStatusEnum.PENDING.getCode());
            chaoXingTask.setId(LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHHmmssSSS"))); //当前version使用UUID
            chaoXingTask.setPriority(1);
            chaoXingTask.setCreatTime(LocalDateTime.now());
            chaoXingTask.setMachineNum(serverInfoUtil.getCurrentServerInstance());
            this.baseMapper.insert(chaoXingTask);
        } else {
            throw new BusinessException(BizCodeEnum.TASK_ALREADY_EXIST.getCode(), BizCodeEnum.TASK_ALREADY_EXIST.getMsg());
        }
        //TODO 这里似乎不太合理,等待后续优化.......
        startChaoxingTask();
    }

    /**
     * 超星学习任务启动
     */
    @Override
    public void startChaoxingTask() {
        LambdaQueryWrapper<SuperStarTask> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(SuperStarTask::getStatus, WkTaskStatusEnum.PENDING.getCode());
        wrapper.le(SuperStarTask::getRetryCount, RetryConstant.DEFAULT_RETRY_COUNT);
        wrapper.orderByDesc(SuperStarTask::getPriority);
        List<SuperStarTask> tasks = list(wrapper);
//        executeCourseTask(tasks.get(0));

        tasks.forEach(task -> {
            task.setStatus(WkTaskStatusEnum.QUEUE.getCode());
            try {
                task.setMachineNum(serverInfoUtil.getCurrentServerInstance());
            } catch (NacosException e) {
                // 获取机器号失败不应阻断其余任务入队
                log.warn("获取机器号失败, taskId={}", task.getId(), e);
            }
            boolean isUpdated = this.updateById(task);
            if (!isUpdated) {
                // 状态更新失败（可能被其他线程并发改过），跳过入队，避免重复执行
                log.warn("任务状态更新失败，跳过入队, taskId={}", task.getId());
                return;
            }
            Runnable taskWrapper = new PriorityTaskWrapper(() -> {
                runningTaskRegistry.start(task.getLoginAccount(), task.getCourseName());
                try {
                    executeCourseTask(task);
                } catch (TaskPausedException pe) {
                    // 用户手动暂停：置为暂停状态，不再重试，让出线程池给其他待办课程
                    markPaused(task);
                } catch (Exception e) {
                    if (task.getRetryCount() == RetryConstant.DEFAULT_RETRY_COUNT) {
                        task.setStatus(WkTaskStatusEnum.ABNORMAL.getCode());
                    } else {
                        task.setRetryCount(task.getRetryCount() + 1);
                        task.setStatus(WkTaskStatusEnum.PENDING.getCode());
                    }
                    this.updateById(task);
                } finally {
                    runningTaskRegistry.end(task.getLoginAccount(), task.getCourseName());
                    runningTaskRegistry.clearPause(task.getLoginAccount(), task.getCourseName());
                }
            }, task.getPriority(), task.getId());

            taskExecutor.execute(taskWrapper);
        });
    }

    /**
     * 同步任务状态到数据库（任务列表与学习日志共用同一份状态）
     */
    private void updateTaskStatus(SuperStarTask task, int status) {
        task.setStatus(status);
        try {
            this.update(new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<SuperStarTask>()
                    .eq(SuperStarTask::getId, task.getId())
                    .set(SuperStarTask::getStatus, status));
        } catch (Exception e) {
            log.error("更新任务状态失败: {} -> {}", task.getId(), status, e);
        }
    }

    /**
     * 标记任务为暂停状态（单独包一层便于排查更新失败）
     */
    private void markPaused(SuperStarTask task) {
        task.setStatus(WkTaskStatusEnum.PAUSED.getCode());
        try {
            boolean ok = this.update(new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<SuperStarTask>()
                    .eq(SuperStarTask::getId, task.getId())
                    .set(SuperStarTask::getStatus, WkTaskStatusEnum.PAUSED.getCode()));
            log.info("课程已暂停: {} / {} -> {}", task.getLoginAccount(), task.getCourseName(), ok);
        } catch (Exception e) {
            log.error("更新暂停状态失败: {}", task.getId(), e);
        }
    }

    /**
     * 执行超星学习任务
     *
     * @param task 超星学习任务
     */
    public void executeCourseTask(SuperStarTask task) {
        WkUser user = userService.getUserByAccount(task.getLoginAccount());
        SuperStarLog log = superStarLogService.getLatestLogByLoginAccount(task.getLoginAccount(), task.getCourseName());

        if (log == null) {
            log = createNewLog(task);
        } else {
            log.setStartTime(LocalDateTime.now());
        }


        if (user == null || user.getCookies() == null) {
            if (task.getRetryCount() < RetryConstant.DEFAULT_RETRY_COUNT) {
                task.setStatus(WkTaskStatusEnum.PENDING.getCode());
                task.setRetryCount(task.getRetryCount() + 1);
            } else {
                task.setStatus(WkTaskStatusEnum.ABNORMAL.getCode());
            }
            WkUser wkUser = new WkUser();
            wkUser.setAccount(task.getLoginAccount());
            wkUser.setPassword(task.getPassword());
            loginService.login(wkUser, true);
            this.updateById(task);
            log.setStatus(WkTaskStatusEnum.ABNORMAL.getCode());
            log.setErrorMessage("用户未登录");
            logQueue.offer(log);
            return;
        }

        // 任务真正开始执行时同步状态，任务列表与学习日志才能同时显示“进行中”
        updateTaskStatus(task, WkTaskStatusEnum.PROCESSING.getCode());

        try {
            Course readyCourse = new Course();
            courseUtil.setAccount(task.getLoginAccount());
            courseUtil.setCookies(user.getCookies());
            if (task.getCourseId() != null) {
                readyCourse = courseUtil.getCourseList().stream()
                        .filter(course -> course.getCourseId().equals(task.getCourseId()))
                        .findFirst().orElse(null);
            } else if (task.getCourseName() != null) {
                List<Course> courseList = courseUtil.getCourseList();
                 readyCourse = Optional.ofNullable(courseList)
                        .orElse(Collections.emptyList())
                        .stream()
                        .filter(course -> course != null && task != null)
                        .filter(course -> {
                            // 标准化处理
                            String dbTitle = StringUtils.normalizeSpace(course.getTitle());
                            String taskName = StringUtils.normalizeSpace(task.getCourseName());

                            return dbTitle.equalsIgnoreCase(taskName);
                        })
                        .findFirst()
                        .orElse(null);
            }

            if (readyCourse == null) {
                loginService.login(user, true);
                log.setStatus(WkTaskStatusEnum.ABNORMAL.getCode());
                log.setErrorMessage(GlobalConstant.COURSE_INFO_GET_FAIL);
                logQueue.offer(log);
                updateTaskStatus(task, WkTaskStatusEnum.ABNORMAL.getCode());
                return;
            }

            List<CoursePoint> pointList = courseUtil.getCoursePoint(
                    readyCourse.getCourseId(), readyCourse.getClazzId(), readyCourse.getCpi());

            processCoursePoints(task, log, readyCourse, pointList);
            // 课程跑完后按最终日志状态收口任务状态：通过校验=已完成，否则=异常
            boolean finished = log.getStatus() != null
                    && log.getStatus() == WkTaskStatusEnum.FINISHED.getCode();
            updateTaskStatus(task, finished
                    ? WkTaskStatusEnum.FINISHED.getCode() : WkTaskStatusEnum.ABNORMAL.getCode());
        } catch (TaskPausedException pe) {
            log.setStatus(WkTaskStatusEnum.PAUSED.getCode());
            log.setErrorMessage("课程已暂停，可在任务列表点“重启”继续");
            log.setEndTime(LocalDateTime.now());
            logQueue.offer(log);
            throw pe;
        } catch (Exception e) {
            log.setStatus(WkTaskStatusEnum.ABNORMAL.getCode());
            log.setErrorMessage("系统异常: " + e.getClass().getSimpleName() + ": " + e.getMessage());
            logQueue.offer(log);
            updateTaskStatus(task, WkTaskStatusEnum.ABNORMAL.getCode());
        }
    }

    private void processCoursePoints(SuperStarTask task, SuperStarLog log, Course readyCourse, List<CoursePoint> pointList) {
        if (log == null) {
            log = mapperFacade.map(task, SuperStarLog.class);
            log.setId(Long.valueOf(UUID.randomUUID().toString()));
            log.setStatus(WkTaskStatusEnum.PROCESSING.getCode());
            logQueue.offer(log);
        }

        int pointIndex = log.getCurrentChapterIndex() != null ? log.getCurrentChapterIndex() : 0;

        if (pointList == null || pointList.isEmpty() || pointList.get(0).getPoints() == null) {
            log.setStatus(WkTaskStatusEnum.ABNORMAL.getCode());
            log.setErrorMessage("未获取到任务点列表");
            logQueue.offer(log);
            return;
        }
        List<ChapterPoint> chapterPointList = pointList.get(0).getPoints();

        // 新一轮执行先清空上一次的任务点校验结论
        log.setVerifyStatus(null);
        log.setVerifyMessage(null);

        // 指针直接推进到第一个未全部完成的小节，避免每次启动都从第 1 节逐节请求页面空转
        pointIndex = skipFinishedSections(readyCourse, chapterPointList, pointIndex);


        while (pointIndex < chapterPointList.size()) {

            try {
                checkPaused(log);
                log.setCurrentChapterIndex(pointIndex);
                ChapterPoint chapterPoint = chapterPointList.get(pointIndex);

                if (processChapter(log, readyCourse, chapterPoint) < 0) {
                    pointIndex--;
                    rb.addTimes(chapterPoint.getId());
                    continue;
                }

                pointIndex++;

                int totalChapters = chapterPointList.size();
                double currentPercentage = (pointIndex * 100.0) / totalChapters;
                log.setCurrentChapterIndex(pointIndex - 1);
                log.setEndTime(LocalDateTime.now());
                log.setCurrentProgress(BigDecimal.valueOf(currentPercentage));
                logQueue.offer(log);
                // 进入下一个任务点前随机等待 3~6 秒
                sleepTaskGap();


            } catch (TaskPausedException pe) {
                throw pe;
            } catch (Exception e) {
                log.setStatus(WkTaskStatusEnum.ABNORMAL.getCode());
                log.setErrorMessage("章节处理异常: " + e.getClass().getSimpleName() + ": " + e.getMessage());
                logQueue.offer(log);
                break;
            }
        }

        if (pointIndex >= chapterPointList.size()) {
            // 进度到 100% 后校验真实任务点，未拿满则补刷缺失小节
            verifyTaskPoints(log, readyCourse, chapterPointList);

            // 收尾：把本课程仍未提交的章节测验统一作答提交
            questionAnswerService.answerPending(task.getLoginAccount(),
                    task.getCourseName() != null ? task.getCourseName() : readyCourse.getTitle());

            boolean passed = "通过".equals(log.getVerifyStatus());
            log.setEndTime(LocalDateTime.now());
            log.setCurrentChapterIndex(pointIndex - 1);
            log.setCurrentProgress(BigDecimal.valueOf(100));
            log.setStatus(passed ? WkTaskStatusEnum.FINISHED.getCode() : WkTaskStatusEnum.ABNORMAL.getCode());
            if (!passed && (log.getErrorMessage() == null || log.getErrorMessage().isEmpty())) {
                log.setErrorMessage(log.getVerifyMessage());
            }

            logQueue.offer(log);
        }
    }

    /**
     * 依据课程大纲把指针推进到第一个未全部完成的小节
     * 大纲拉取或解析失败时保持原指针，退回逐节检查的旧行为
     */
    private int skipFinishedSections(Course readyCourse, List<ChapterPoint> chapterPointList, int pointIndex) {
        if (pointIndex >= chapterPointList.size()) {
            return pointIndex;
        }
        try {
            String html = courseUtil.getCourseChapterHtml(readyCourse.getCourseId(),
                    readyCourse.getClazzId().toString(), readyCourse.getCpi());
            Map<String, Object> outline = Decode.decodeCourseOutline(html);
            Object chaptersObj = outline.get("chapters");
            if (!(chaptersObj instanceof List)) {
                return pointIndex;
            }
            Set<String> finishedIds = new HashSet<>();
            for (Object chapterObj : (List<?>) chaptersObj) {
                if (!(chapterObj instanceof Map)) {
                    continue;
                }
                Object sectionsObj = ((Map<?, ?>) chapterObj).get("sections");
                if (!(sectionsObj instanceof List)) {
                    continue;
                }
                for (Object sectionObj : (List<?>) sectionsObj) {
                    if (!(sectionObj instanceof Map)) {
                        continue;
                    }
                    Map<?, ?> section = (Map<?, ?>) sectionObj;
                    if (Boolean.TRUE.equals(section.get("done")) && section.get("id") != null) {
                        finishedIds.add(String.valueOf(section.get("id")));
                    }
                }
            }
            if (finishedIds.isEmpty()) {
                return pointIndex;
            }
            int start = pointIndex;
            while (pointIndex < chapterPointList.size()
                    && finishedIds.contains(chapterPointList.get(pointIndex).getId())) {
                pointIndex++;
            }
            if (pointIndex > start) {
                System.out.println("跳过已完成小节 " + (pointIndex - start) + " 个，从第 " + (pointIndex + 1) + " 个小节开始");
            }
            return pointIndex;
        } catch (Exception e) {
            return pointIndex;
        }
    }

    /**
     * 处理单个小节下的全部任务点
     *
     * @return -1 章节未解锁，0 无任务点，1 已处理
     */
    private int processChapter(SuperStarLog log, Course readyCourse, ChapterPoint chapterPoint) throws Exception {
        Pair<List<Job>, List<JobInfo>> result = courseUtil.getJobList(
                readyCourse.getClazzId().toString(),
                readyCourse.getCourseId(),
                readyCourse.getCpi(),
                chapterPoint.getId());

        List<Job> jobs = result.getFirst();
        List<JobInfo> jobInfo = result.getSecond();

        if (jobs.isEmpty()) {
            return 0;
        }

        if (jobs.stream().findFirst().map(job -> job instanceof Map && Boolean.TRUE.equals(((Map<?, ?>) job).get("notOpen"))).orElse(false)) {
            return -1;
        }

        for (Job job : jobs) {
            checkPaused(log);
            try {

                switch (job.getType()) {

                    case JobTypeConstant.VIDEO:
                        // 音频任务点（.mp3/.m4a 等）必须用 Audio 上报，用 Video 会被学习通判为无权限（403 code=6）
                        boolean audioFirst = isAudioJob(job);
                        try {
                            courseUtil.studyVideo(readyCourse, job, jobInfo.get(0), studyProperties.getSpeed(), audioFirst ? "Audio" : "Video", log);
                        } catch (Exception e) {
                            try {
                                courseUtil.studyVideo(readyCourse, job, jobInfo.get(0), studyProperties.getSpeed(), audioFirst ? "Video" : "Audio", log);
                            } catch (Exception ex) {
                                log.setErrorMessage("异常任务 -> 章节: " + job.getId() + "，已跳过");
                            }
                        }
                        break;
                    case JobTypeConstant.DOCUMENT:
                        courseUtil.studyDocument(readyCourse, job);
                        break;
                    case JobTypeConstant.READ:
                        courseUtil.studyRead(readyCourse, job, jobInfo.get(0), log);
                        break;
                    case JobTypeConstant.BOOK:
                        courseUtil.studyBook(readyCourse, job, jobInfo.get(0), log);
                        break;
                    case JobTypeConstant.QUESTION:
                        courseUtil.studyWork(readyCourse, job, jobInfo.get(0), log);
                    default:
                        break;

                }

            } catch (TaskPausedException pe) {
                throw pe;
            } catch (Exception e) {
                log.setEndTime(LocalDateTime.now());
                log.setStatus(WkTaskStatusEnum.ABNORMAL.getCode());
                String jobLabel = job.getName() != null ? job.getName()
                        : (job.getTitle() != null ? job.getTitle() : String.valueOf(job.getJobId()));
                String reason = "任务异常[" + job.getType() + "] " + jobLabel + " -> "
                        + e.getClass().getSimpleName() + ": " + e.getMessage();
                log.setErrorMessage(reason.length() > 240 ? reason.substring(0, 240) : reason);
                System.out.println(reason);
                e.printStackTrace();
            }
            // 进入下一个任务点前随机等待 3~6 秒
            sleepTaskGap();
        }
        return 1;
    }

    /**
     * 判断任务点是否为音频：按任务名后缀识别（学习通把音频也归在 VIDEO 类型里）
     */
    private boolean isAudioJob(Job job) {
        String name = job.getName() == null ? "" : job.getName().toLowerCase();
        return name.endsWith(".mp3") || name.endsWith(".m4a") || name.endsWith(".aac") || name.endsWith(".wav");
    }

    /**
     * 用户点击“暂停”后在下一个任务点前退出，让出线程池给其他待办课程
     */
    private void checkPaused(SuperStarLog log) {
        if (log != null && runningTaskRegistry.isPaused(log.getLoginAccount(), log.getCourseName())) {
            throw new TaskPausedException("课程已暂停: " + log.getCourseName());
        }
    }

    /**
     * 任务点之间的随机间隔 3~6 秒，避免请求过于密集
     */
    private void sleepTaskGap() {
        try {
            Thread.sleep(ThreadLocalRandom.current().nextLong(3000, 6000));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * 任务点校验：读取课程页“已完成任务点 x/y”，未拿满时补刷缺失小节，最多校验两轮
     */
    private void verifyTaskPoints(SuperStarLog log, Course readyCourse, List<ChapterPoint> chapterPointList) {
        for (int round = 1; round <= 2; round++) {
            String html;
            int[] progress;
            try {
                html = courseUtil.getCourseChapterHtml(readyCourse.getCourseId(),
                        String.valueOf(readyCourse.getClazzId()), readyCourse.getCpi());
                progress = Decode.decodeCourseProgress(html);
            } catch (Exception e) {
                setVerify(log, "校验失败", "任务点读取失败: " + e.getMessage());
                logQueue.offer(log);
                return;
            }
            if (progress == null) {
                setVerify(log, "未知", "未能读取任务点进度，可能是登录态失效");
                logQueue.offer(log);
                return;
            }

            int finished = progress[0];
            int total = progress[1];
            if (total <= 0) {
                setVerify(log, "通过", "该课程没有任务点");
                logQueue.offer(log);
                return;
            }
            if (finished >= total) {
                setVerify(log, "通过", "已完成任务点 " + finished + "/" + total);
                logQueue.offer(log);
                return;
            }

            List<Integer> missing = missingSections(html, chapterPointList);
            if (missing.isEmpty() || round == 2) {
                String detail = missing.isEmpty()
                        ? "已完成任务点 " + finished + "/" + total + "，未能定位缺失小节"
                        : "补刷后仍缺 " + (total - finished) + " 个任务点（" + finished + "/" + total + "）";
                setVerify(log, "未通过", detail);
                logQueue.offer(log);
                return;
            }

            setVerify(log, "补刷中", "已完成任务点 " + finished + "/" + total + "，补刷 " + missing.size() + " 个小节");
            logQueue.offer(log);

            for (Integer idx : missing) {
                if (idx == null || idx < 0 || idx >= chapterPointList.size()) {
                    continue;
                }
                try {
                    checkPaused(log);
                    log.setCurrentChapterIndex(idx);
                    processChapter(log, readyCourse, chapterPointList.get(idx));
                } catch (TaskPausedException pe) {
                    throw pe;
                } catch (Exception e) {
                    log.setErrorMessage("补刷小节异常: " + e.getMessage());
                }
            }
        }
    }

    private void setVerify(SuperStarLog log, String status, String message) {
        log.setVerifyStatus(status);
        log.setVerifyMessage(message.length() > 240 ? message.substring(0, 240) : message);
    }

    /**
     * 从课程大纲中找出任务点未完成的小节（返回章节序号，与章节列表顺序一致）
     */
    @SuppressWarnings("unchecked")
    private List<Integer> missingSections(String html, List<ChapterPoint> chapterPointList) {
        List<Integer> missing = new ArrayList<>();
        Map<String, Object> outline = Decode.decodeCourseOutline(html);
        Object chaptersObj = outline.get("chapters");
        if (!(chaptersObj instanceof List)) {
            return missing;
        }
        int flat = 0;
        for (Object chObj : (List<Object>) chaptersObj) {
            if (!(chObj instanceof Map)) {
                continue;
            }
            Object sectionsObj = ((Map<String, Object>) chObj).get("sections");
            if (!(sectionsObj instanceof List)) {
                continue;
            }
            for (Object sObj : (List<Object>) sectionsObj) {
                int current = flat++;
                if (!(sObj instanceof Map)) {
                    continue;
                }
                Map<String, Object> section = (Map<String, Object>) sObj;
                int sTotal = toInt(section.get("total"));
                int sFinished = toInt(section.get("finished"));
                boolean locked = Boolean.TRUE.equals(section.get("locked"));
                if (locked || sTotal <= 0 || sFinished >= sTotal) {
                    continue;
                }
                String title = String.valueOf(section.get("title"));
                int idx = current < chapterPointList.size()
                        && titleMatched(chapterPointList.get(current).getTitle(), title)
                        ? current : indexOfTitle(chapterPointList, title);
                if (idx >= 0 && !missing.contains(idx)) {
                    missing.add(idx);
                }
            }
        }
        return missing;
    }

    private int indexOfTitle(List<ChapterPoint> chapterPointList, String title) {
        for (int i = 0; i < chapterPointList.size(); i++) {
            if (titleMatched(chapterPointList.get(i).getTitle(), title)) {
                return i;
            }
        }
        return -1;
    }

    private boolean titleMatched(String pointTitle, String sectionTitle) {
        if (pointTitle == null || sectionTitle == null) {
            return false;
        }
        String a = pointTitle.replaceAll("\\s+", "");
        String b = sectionTitle.replaceAll("\\s+", "");
        if (a.isEmpty() || b.isEmpty()) {
            return false;
        }
        return a.equals(b) || a.contains(b) || b.contains(a);
    }

    private int toInt(Object value) {
        if (value == null) {
            return 0;
        }
        try {
            return Integer.parseInt(String.valueOf(value).trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}