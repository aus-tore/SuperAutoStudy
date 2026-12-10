package com.tihai.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tihai.common.R;
import com.tihai.domain.chaoxing.SuperStarQuestion;
import com.tihai.domain.chaoxing.SuperStarQuestionBank;
import com.tihai.domain.chaoxing.SuperStarTask;
import com.tihai.domain.chaoxing.SuperStarWork;
import com.tihai.manager.RunningTaskRegistry;
import com.tihai.mapper.SuperStarQuestionBankMapper;
import com.tihai.mapper.SuperStarQuestionMapper;
import com.tihai.mapper.SuperStarWorkMapper;
import com.tihai.service.superstar.impl.SuperStarTaskServiceImpl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * @Description : 控制台扩展接口：总览统计、题库管理、任务暂停/删除
 **/
@RestController
@RequestMapping("/chaoxing/dashboard")
public class SuperStarExtendController {

    private static final Logger log = LoggerFactory.getLogger(SuperStarExtendController.class);

    @Autowired
    private SuperStarTaskServiceImpl taskService;

    @Autowired
    private SuperStarWorkMapper workMapper;

    @Autowired
    private SuperStarQuestionMapper questionMapper;

    @Autowired
    private SuperStarQuestionBankMapper bankMapper;

    @Autowired
    private RunningTaskRegistry runningTaskRegistry;

    private final ObjectMapper json = new ObjectMapper();

    /**
     * 顶部总览：任务状态、收题、作答、题库命中
     */
    @GetMapping("/overview")
    public R overview() {
        Map<String, Object> data = new HashMap<>();
        Map<String, Long> statusCounts = new LinkedHashMap<>();
        for (int status = 0; status <= 6; status++) {
            LambdaQueryWrapper<SuperStarTask> wrapper = new LambdaQueryWrapper<>();
            wrapper.eq(SuperStarTask::getStatus, status);
            statusCounts.put(String.valueOf(status), (long) taskService.count(wrapper));
        }
        data.put("statusCounts", statusCounts);
        data.put("totalWorks", count(workMapper.selectCount(null)));
        data.put("submittedWorks", count(workMapper.selectCount(
                new LambdaQueryWrapper<SuperStarWork>().eq(SuperStarWork::getStatus, 2))));
        data.put("failedWorks", count(workMapper.selectCount(
                new LambdaQueryWrapper<SuperStarWork>().eq(SuperStarWork::getStatus, 3))));
        data.put("pendingWorks", count(workMapper.selectCount(
                new LambdaQueryWrapper<SuperStarWork>().in(SuperStarWork::getStatus, 0, 1))));
        data.put("totalQuestions", count(questionMapper.selectCount(null)));
        data.put("answeredQuestions", count(questionMapper.selectCount(
                new LambdaQueryWrapper<SuperStarQuestion>().gt(SuperStarQuestion::getAnswerSource, 0))));
        data.put("bankCount", count(bankMapper.selectCount(null)));
        data.put("bankHits", count(questionMapper.selectCount(
                new LambdaQueryWrapper<SuperStarQuestion>().eq(SuperStarQuestion::getAnswerSource, 1))));
        data.put("aiQuestions", count(questionMapper.selectCount(
                new LambdaQueryWrapper<SuperStarQuestion>().eq(SuperStarQuestion::getAnswerSource, 2))));
        data.put("defaultQuestions", count(questionMapper.selectCount(
                new LambdaQueryWrapper<SuperStarQuestion>().eq(SuperStarQuestion::getAnswerSource, 3))));
        return R.ok().put(data);
    }

    /**
     * 题库列表（按更新时间倒序，支持题干关键字过滤）
     */
    @GetMapping("/bank")
    public R bank(@RequestParam(required = false) String keyword,
                  @RequestParam(required = false, defaultValue = "200") Integer limit) {
        LambdaQueryWrapper<SuperStarQuestionBank> wrapper = new LambdaQueryWrapper<>();
        if (keyword != null && !keyword.trim().isEmpty()) {
            wrapper.like(SuperStarQuestionBank::getTitle, keyword.trim());
        }
        wrapper.orderByDesc(SuperStarQuestionBank::getUpdateTime)
                .last("limit " + Math.max(1, Math.min(500, limit == null ? 200 : limit)));
        return R.ok().put(bankMapper.selectList(wrapper));
    }

    /**
     * 修改题库答案（支持多个答案用 | 分隔）
     */
    @PostMapping("/bank/{id}")
    public R updateBank(@PathVariable Long id, @RequestParam String answer) {
        SuperStarQuestionBank bank = bankMapper.selectById(id);
        if (bank == null) {
            return R.error(404, "题库记录不存在");
        }
        if (answer == null || answer.trim().isEmpty()) {
            return R.error(400, "答案不能为空");
        }
        bank.setAnswer(answer.trim()).setUpdateTime(LocalDateTime.now());
        bankMapper.updateById(bank);
        return R.ok("已保存");
    }

    /**
     * 删除题库记录
     */
    @DeleteMapping("/bank/{id}")
    public R deleteBank(@PathVariable Long id) {
        bankMapper.deleteById(id);
        return R.ok();
    }

    /**
     * 导出题库 JSON
     */
    @GetMapping("/bank/export")
    public R exportBank() {
        List<SuperStarQuestionBank> list = bankMapper.selectList(
                new LambdaQueryWrapper<SuperStarQuestionBank>().orderByDesc(SuperStarQuestionBank::getUpdateTime));
        List<Map<String, Object>> out = new ArrayList<>();
        for (SuperStarQuestionBank b : list) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("stemHash", b.getStemHash());
            row.put("qType", b.getQType());
            row.put("title", b.getTitle());
            row.put("options", b.getOptions());
            row.put("answer", b.getAnswer());
            out.add(row);
        }
        return R.ok().put(out);
    }

    /**
     * 导入题库 JSON（数组，元素含 title/answer/qType/options）
     */
    @PostMapping("/bank/import")
    public R importBank(@RequestBody String body) {
        int added = 0;
        int updated = 0;
        try {
            JsonNode root = json.readTree(body);
            JsonNode array = root.isArray() ? root : root.path("data");
            if (!array.isArray()) {
                return R.error(400, "导入内容必须是 JSON 数组");
            }
            for (JsonNode node : array) {
                String title = node.path("title").asText("").trim();
                String answer = node.path("answer").asText("").trim();
                if (title.isEmpty() || answer.isEmpty()) {
                    continue;
                }
                String hash = com.tihai.utils.AnswerUtil.stemHash(title);
                List<SuperStarQuestionBank> olds = bankMapper.selectList(
                        new LambdaQueryWrapper<SuperStarQuestionBank>().eq(SuperStarQuestionBank::getStemHash, hash));
                if (!olds.isEmpty()) {
                    SuperStarQuestionBank old = olds.get(0);
                    if (!answer.equals(old.getAnswer())) {
                        old.setAnswer(answer).setUpdateTime(LocalDateTime.now());
                        bankMapper.updateById(old);
                        updated++;
                    }
                    continue;
                }
                bankMapper.insert(new SuperStarQuestionBank()
                        .setStemHash(hash)
                        .setQType(node.path("qType").asText("single"))
                        .setTitle(title)
                        .setOptions(node.path("options").asText(""))
                        .setAnswer(answer)
                        .setHitCount(0)
                        .setSource("import")
                        .setUpdateTime(LocalDateTime.now()));
                added++;
            }
        } catch (Exception e) {
            log.error("题库导入失败", e);
            return R.error(400, "导入失败：" + e.getMessage());
        }
        return R.ok("新增 " + added + " 条，更新 " + updated + " 条");
    }

    /**
     * 按任务 ID 暂停
     */
    @PostMapping("/tasks/{id}/pause")
    public R pauseTask(@PathVariable String id) {
        SuperStarTask task = taskService.getById(id);
        if (task == null) {
            return R.error(404, "任务不存在");
        }
        if (!runningTaskRegistry.isCourseRunning(task.getLoginAccount(), task.getCourseName())) {
            return R.error(400, "该课程当前没有在运行");
        }
        runningTaskRegistry.pause(task.getLoginAccount(), task.getCourseName());
        return R.ok("已暂停，正在停止该课程");
    }

    /**
     * 删除任务（运行中的先暂停）
     */
    @DeleteMapping("/tasks/{id}")
    public R deleteTask(@PathVariable String id) {
        SuperStarTask task = taskService.getById(id);
        if (task == null) {
            return R.error(404, "任务不存在");
        }
        if (runningTaskRegistry.isCourseRunning(task.getLoginAccount(), task.getCourseName())) {
            runningTaskRegistry.pause(task.getLoginAccount(), task.getCourseName());
        }
        taskService.removeById(id);
        runningTaskRegistry.clearPause(task.getLoginAccount(), task.getCourseName());
        return R.ok("已删除任务");
    }

    private long count(Object value) {
        if (value == null) {
            return 0L;
        }
        return Long.parseLong(String.valueOf(value));
    }
}
