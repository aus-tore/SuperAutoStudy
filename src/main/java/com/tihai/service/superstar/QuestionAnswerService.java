package com.tihai.service.superstar;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tihai.common.Job;
import com.tihai.common.JobInfo;
import com.tihai.domain.chaoxing.SuperStarLog;
import com.tihai.domain.chaoxing.SuperStarQuestion;
import com.tihai.domain.chaoxing.SuperStarQuestionBank;
import com.tihai.domain.chaoxing.SuperStarWork;
import com.tihai.domain.chaoxing.WkUser;
import com.tihai.dubbo.pojo.course.Course;
import com.tihai.manager.RunningTaskRegistry;
import com.tihai.mapper.SuperStarQuestionBankMapper;
import com.tihai.mapper.SuperStarQuestionMapper;
import com.tihai.mapper.SuperStarWorkMapper;
import com.tihai.properties.AiProperties;
import com.tihai.utils.Decode;
import lombok.extern.slf4j.Slf4j;
import okhttp3.FormBody;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import javax.annotation.PreDestroy;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * @Description : 章节测验收集与“一键作答”
 * 刷课阶段只收题落库；一键作答时本地题库优先 -> 按章节批量调 AI -> 回写题库 -> 逐份提交
 **/
@Service
@Slf4j
public class QuestionAnswerService {

    /** 作业状态：0-待作答 1-已作答待提交 2-已提交 3-失败 */
    public static final int WORK_PENDING = 0;
    public static final int WORK_ANSWERED = 1;
    public static final int WORK_SUBMITTED = 2;
    public static final int WORK_FAILED = 3;

    private static final String UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/129.0.0.0 Safari/537.36";
    private static final String WORK_API = "https://mooc1.chaoxing.com/mooc-ans/api/work";
    private static final String SUBMIT_API = "https://mooc1.chaoxing.com/mooc-ans/work/addStudentWorkNewWeb";

    @Autowired
    private SuperStarWorkMapper workMapper;
    @Autowired
    private SuperStarQuestionMapper questionMapper;
    @Autowired
    private SuperStarQuestionBankMapper bankMapper;
    @Autowired
    private SuperStarUserService userService;
    @Autowired
    private RunningTaskRegistry runningTaskRegistry;
    @Autowired
    private AiProperties aiProperties;

    private final ObjectMapper json = new ObjectMapper();
    private final OkHttpClient http = new OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build();

    /** 答题单线程池：保证同一时间只提交一份，避免请求过密 */
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "answer-pool-1");
        t.setDaemon(true);
        return t;
    });

    private final Map<String, RunState> states = new ConcurrentHashMap<>();
    private final Set<String> activeAccounts = ConcurrentHashMap.newKeySet();

    @PreDestroy
    public void shutdown() {
        executor.shutdownNow();
    }

    /* ============================ 收集 ============================ */

    /**
     * 刷课时收集题目（不提交）
     *
     * @return 需要作答的作业记录；已交卷或无法收集时返回 null
     */
    public SuperStarWork collect(Course course, Job job, JobInfo jobInfo, SuperStarLog starLog, Map<String, Object> form) {
        if (course == null || job == null || starLog == null || form == null) {
            return null;
        }
        Object qsObj = form.get("questions");
        if (!(qsObj instanceof List) || ((List<?>) qsObj).isEmpty()) {
            // 已交卷或已锁定的测验不再收集
            return null;
        }
        String account = starLog.getLoginAccount();
        String courseName = starLog.getCourseName();
        if (account == null || courseName == null || job.getJobId() == null) {
            return null;
        }
        LambdaQueryWrapper<SuperStarWork> exists = new LambdaQueryWrapper<>();
        exists.eq(SuperStarWork::getLoginAccount, account)
                .eq(SuperStarWork::getCourseName, courseName)
                .eq(SuperStarWork::getJobId, job.getJobId());
        List<SuperStarWork> olds = workMapper.selectList(exists);
        if (!olds.isEmpty()) {
            SuperStarWork old = olds.get(0);
            // 已提交的不再重复作答；未提交的（失败/中断）直接复用已有题目继续作答
            return WORK_SUBMITTED == (old.getStatus() == null ? 0 : old.getStatus()) ? null : old;
        }

        SuperStarWork work = new SuperStarWork()
                .setLoginAccount(account)
                .setCourseName(courseName)
                .setCourseId(course.getCourseId())
                .setClazzId(course.getClazzId() == null ? null : String.valueOf(course.getClazzId()))
                .setCpi(course.getCpi())
                .setKnowledgeId(jobInfo == null ? null : jobInfo.getKnowledgeid())
                .setJobId(job.getJobId())
                .setWorkId(job.getJobId().replace("work-", ""))
                .setEnc(job.getEnc())
                .setKtoken(jobInfo == null ? null : jobInfo.getKtoken())
                .setChapterIndex(starLog.getCurrentChapterIndex() == null ? 0 : starLog.getCurrentChapterIndex())
                .setSectionTitle(job.getTitle() != null && !job.getTitle().isEmpty() ? job.getTitle() : job.getJobId())
                .setQuestionCount(((List<?>) qsObj).size())
                .setAnsweredCount(0)
                .setStatus(WORK_PENDING)
                .setCreateTime(LocalDateTime.now())
                .setUpdateTime(LocalDateTime.now());

        Map<String, Object> hidden = new HashMap<>(form);
        hidden.remove("questions");
        try {
            work.setFormJson(json.writeValueAsString(hidden));
        } catch (Exception ignore) {
            // 表单序列化失败不影响收题
        }
        workMapper.insert(work);

        List<SuperStarQuestion> rows = new ArrayList<>();
        int seq = 0;
        for (Object o : (List<?>) qsObj) {
            if (!(o instanceof Map)) {
                continue;
            }
            Map<?, ?> m = (Map<?, ?>) o;
            String title = str(m.get("title"));
            rows.add(new SuperStarQuestion()
                    .setWorkId(work.getId())
                    .setQid(str(m.get("id")))
                    .setQType(str(m.get("type")))
                    .setTitle(title)
                    .setOptions(str(m.get("options")))
                    .setAnswerSource(0)
                    .setStemHash(stemHash(title))
                    .setSeq(seq++)
                    .setCreateTime(LocalDateTime.now())
                    .setUpdateTime(LocalDateTime.now()));
        }
        if (rows.isEmpty()) {
            workMapper.deleteById(work.getId());
            return null;
        }
        rows.forEach(questionMapper::insert);
        log.info("收题完成: {} / {} / {} 共 {} 题", account, courseName, work.getSectionTitle(), rows.size());
        return work;
    }

    /**
     * 刷课内联作答：收题 → 本地题库 → AI → 兜底 → 立即提交
     *
     * @return null 表示已提交或无需处理，否则返回失败原因
     */
    public String collectAndAnswer(Course course, Job job, JobInfo jobInfo, SuperStarLog starLog, Map<String, Object> form) {
        SuperStarWork work = collect(course, job, jobInfo, starLog, form);
        if (work == null) {
            return null;
        }
        String account = starLog.getLoginAccount();
        String courseName = starLog.getCourseName();
        RunState st = state(account, courseName);
        st.setRunning(true);
        st.setPhase("整理答案");
        st.setMessage(work.getSectionTitle());
        try {
            WkUser user = userService.getUserByAccount(account);
            String cookie = user == null ? null : cookieHeader(user.getCookies());
            if (cookie == null || cookie.isEmpty()) {
                markFailed(work, "账号登录态缺失，无法提交测验");
                st.setMessage("账号登录态缺失");
                return "账号登录态缺失，无法提交测验";
            }

            List<SuperStarQuestion> questions = loadQuestions(Collections.singletonList(work));
            st.addBank(fillFromBank(questions));

            List<SuperStarQuestion> remain = emptyAnswers(questions);
            if (!remain.isEmpty() && aiEnabled()) {
                st.setPhase("AI作答");
                st.setMessage(work.getSectionTitle() + " · 待答 " + remain.size() + " 题");
                aiFill(remain, st);
            }

            List<SuperStarQuestion> afterAi = emptyAnswers(questions);
            if (!afterAi.isEmpty()) {
                st.setPhase("默认兜底");
                fillDefaults(afterAi);
            }

            for (SuperStarQuestion q : questions) {
                if (q.getAnswer() != null && !q.getAnswer().isEmpty()) {
                    questionMapper.updateById(q);
                }
            }

            st.setPhase("提交");
            submitWork(work, cookie, st);
            return work.getStatus() != null && work.getStatus() == WORK_SUBMITTED ? null : work.getErrorMessage();
        } catch (Throwable e) {
            log.error("内联作答异常: {} / {}", account, work.getSectionTitle(), e);
            String reason = trim(e.getClass().getSimpleName() + ": " + e.getMessage());
            markFailed(work, reason);
            return reason;
        } finally {
            st.setRunning(false);
            st.setPhase("空闲");
        }
    }

    private void markFailed(SuperStarWork work, String reason) {
        try {
            work.setStatus(WORK_FAILED).setErrorMessage(reason).setUpdateTime(LocalDateTime.now());
            workMapper.updateById(work);
        } catch (Exception ignore) {
            // 状态写入失败不影响刷课主流程
        }
    }

    /**
     * 课程收尾：把该课程仍未提交的测验统一作答提交（含历史遗留、内联失败的题目）
     * 由刷课线程在课程跑完后调用，不加“刷课进行中”限制
     */
    public void answerPending(String account, String courseName) {
        if (account == null || courseName == null) {
            return;
        }
        try {
            answerCourse(account, courseName, state(account, courseName));
        } catch (Exception e) {
            log.error("课程收尾作答异常: {} / {}", account, courseName, e);
        }
    }

    /* ============================ 触发 ============================ */

    /**
     * 单门课程一键作答，返回 null 表示已启动，否则返回错误信息
     */
    public synchronized String startCourse(String account, String courseName) {
        String err = precheck(account);
        if (err != null) {
            return err;
        }
        if (activeAccounts.contains(account)) {
            return "该账号已有作答任务在运行";
        }
        activeAccounts.add(account);
        RunState st = state(account, courseName);
        st.reset();
        st.setPhase("排队中");
        executor.execute(() -> {
            try {
                answerCourse(account, courseName, st);
            } catch (Exception e) {
                log.error("一键作答异常", e);
                st.setPhase("失败");
                st.setMessage(trim(e.getClass().getSimpleName() + ": " + e.getMessage()));
            } finally {
                st.setRunning(false);
                activeAccounts.remove(account);
            }
        });
        return null;
    }

    /**
     * 账号下全部课程一键作答（按课程串行）
     */
    public synchronized String startAccount(String account) {
        String err = precheck(account);
        if (err != null) {
            return err;
        }
        if (activeAccounts.contains(account)) {
            return "该账号已有作答任务在运行";
        }
        LambdaQueryWrapper<SuperStarWork> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(SuperStarWork::getLoginAccount, account)
                .in(SuperStarWork::getStatus, WORK_PENDING, WORK_ANSWERED, WORK_FAILED)
                .orderByAsc(SuperStarWork::getCourseName)
                .orderByAsc(SuperStarWork::getChapterIndex);
        List<SuperStarWork> works = workMapper.selectList(wrapper);
        LinkedHashSet<String> courses = new LinkedHashSet<>();
        works.forEach(w -> {
            if (w.getCourseName() != null) {
                courses.add(w.getCourseName());
            }
        });
        if (courses.isEmpty()) {
            return "没有待作答的题目，请先把课程刷完";
        }
        activeAccounts.add(account);
        executor.execute(() -> {
            try {
                for (String courseName : courses) {
                    answerCourse(account, courseName, state(account, courseName));
                }
            } catch (Exception e) {
                log.error("账号一键作答异常", e);
            } finally {
                activeAccounts.remove(account);
            }
        });
        return null;
    }

    private String precheck(String account) {
        if (account == null || account.isEmpty()) {
            return "账号不能为空";
        }
        WkUser user = userService.getUserByAccount(account);
        if (user == null || user.getCookies() == null || user.getCookies().isEmpty()) {
            return "账号登录态缺失，请先在“查询我的课程”里重新登录";
        }
        if (runningTaskRegistry.isAccountRunning(account)) {
            return "该账号的刷课任务正在进行，请等课程跑完再一键作答";
        }
        return null;
    }

    /* ============================ 作答 ============================ */

    private void answerCourse(String account, String courseName, RunState st) throws Exception {
        st.reset();
        st.setRunning(true);
        st.setPhase("准备");
        st.setMessage("加载待答测验");

        WkUser user = userService.getUserByAccount(account);
        String cookie = user == null ? null : cookieHeader(user.getCookies());
        if (cookie == null || cookie.isEmpty()) {
            st.setPhase("失败");
            st.setMessage("账号登录态缺失");
            return;
        }

        LambdaQueryWrapper<SuperStarWork> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(SuperStarWork::getLoginAccount, account)
                .eq(SuperStarWork::getCourseName, courseName)
                .in(SuperStarWork::getStatus, WORK_PENDING, WORK_ANSWERED, WORK_FAILED)
                .orderByAsc(SuperStarWork::getChapterIndex)
                .orderByAsc(SuperStarWork::getId);
        List<SuperStarWork> works = workMapper.selectList(wrapper);
        if (works.isEmpty()) {
            st.setPhase("完成");
            st.setMessage("没有待作答的测验");
            return;
        }

        Map<Integer, List<SuperStarWork>> chapters = new TreeMap<>();
        for (SuperStarWork w : works) {
            int idx = w.getChapterIndex() == null ? 0 : w.getChapterIndex();
            chapters.computeIfAbsent(idx, k -> new ArrayList<>()).add(w);
        }
        st.setChapterTotal(chapters.size());

        int chapterNo = 0;
        for (Map.Entry<Integer, List<SuperStarWork>> entry : chapters.entrySet()) {
            st.setChapterNo(++chapterNo);
            st.setChapterIndex(entry.getKey());
            st.setPhase("匹配题库");
            st.setMessage("第 " + (entry.getKey() + 1) + " 章");

            List<SuperStarWork> chapterWorks = entry.getValue();
            List<SuperStarQuestion> questions = loadQuestions(chapterWorks);
            if (questions.isEmpty()) {
                // 没有题目记录，直接尝试提交（可能已交）
                for (SuperStarWork w : chapterWorks) {
                    submitWork(w, cookie, st);
                    sleepRandom();
                }
                continue;
            }

            int bankHits = fillFromBank(questions);
            st.addBank(bankHits);

            List<SuperStarQuestion> remain = emptyAnswers(questions);
            if (!remain.isEmpty() && aiEnabled()) {
                st.setPhase("AI作答");
                st.setMessage("第 " + (entry.getKey() + 1) + " 章 · 待答 " + remain.size() + " 题");
                aiFill(remain, st);
            }

            List<SuperStarQuestion> afterAi = emptyAnswers(questions);
            if (!afterAi.isEmpty()) {
                st.setPhase("默认兜底");
                fillDefaults(afterAi);
            }

            for (SuperStarQuestion q : questions) {
                if (q.getAnswer() != null && !q.getAnswer().isEmpty() && q.getAnswerSource() != null) {
                    questionMapper.updateById(q);
                }
            }

            st.setPhase("提交");
            for (SuperStarWork w : chapterWorks) {
                submitWork(w, cookie, st);
                sleepRandom();
            }
        }
        st.setPhase("完成");
        st.setMessage("答题任务结束");
    }

    private List<SuperStarQuestion> loadQuestions(List<SuperStarWork> works) {
        if (works.isEmpty()) {
            return Collections.emptyList();
        }
        List<Long> ids = new ArrayList<>();
        works.forEach(w -> ids.add(w.getId()));
        return questionMapper.selectList(new LambdaQueryWrapper<SuperStarQuestion>()
                .in(SuperStarQuestion::getWorkId, ids)
                .orderByAsc(SuperStarQuestion::getWorkId)
                .orderByAsc(SuperStarQuestion::getSeq));
    }

    private List<SuperStarQuestion> emptyAnswers(List<SuperStarQuestion> questions) {
        List<SuperStarQuestion> out = new ArrayList<>();
        for (SuperStarQuestion q : questions) {
            if (q.getAnswer() == null || q.getAnswer().isEmpty()) {
                out.add(q);
            }
        }
        return out;
    }

    /** 本地题库优先，命中直接填答案 */
    private int fillFromBank(List<SuperStarQuestion> questions) {
        List<String> hashes = new ArrayList<>();
        for (SuperStarQuestion q : questions) {
            if ((q.getAnswer() == null || q.getAnswer().isEmpty()) && q.getStemHash() != null) {
                hashes.add(q.getStemHash());
            }
        }
        if (hashes.isEmpty()) {
            return 0;
        }
        Map<String, String> bank = new HashMap<>();
        for (int i = 0; i < hashes.size(); i += 300) {
            List<String> part = hashes.subList(i, Math.min(i + 300, hashes.size()));
            List<SuperStarQuestionBank> list = bankMapper.selectList(
                    new LambdaQueryWrapper<SuperStarQuestionBank>().in(SuperStarQuestionBank::getStemHash, part));
            for (SuperStarQuestionBank b : list) {
                if (b.getAnswer() != null && !b.getAnswer().isEmpty()) {
                    bank.put(b.getStemHash(), b.getAnswer());
                }
            }
        }
        int hit = 0;
        for (SuperStarQuestion q : questions) {
            if (q.getAnswer() != null && !q.getAnswer().isEmpty()) {
                continue;
            }
            String ans = pickAnswer(bank.get(q.getStemHash()));
            if (ans != null && !ans.isEmpty()) {
                q.setAnswer(normalize(q.getQType(), ans));
                q.setAnswerSource(1);
                hit++;
            }
        }
        return hit;
    }

    private boolean aiEnabled() {
        return aiProperties.getApiKey() != null && !aiProperties.getApiKey().trim().isEmpty()
                && aiProperties.getBaseUrl() != null && !aiProperties.getBaseUrl().trim().isEmpty()
                && aiProperties.getModel() != null && !aiProperties.getModel().trim().isEmpty();
    }

    /** 按题干去重后分批调 AI */
    private void aiFill(List<SuperStarQuestion> questions, RunState st) {
        Map<String, List<SuperStarQuestion>> groups = new LinkedHashMap<>();
        for (SuperStarQuestion q : questions) {
            if (q.getAnswer() != null && !q.getAnswer().isEmpty()) {
                continue;
            }
            String key = q.getStemHash() == null ? String.valueOf(q.getId()) : q.getStemHash();
            groups.computeIfAbsent(key, k -> new ArrayList<>()).add(q);
        }
        List<SuperStarQuestion> unique = new ArrayList<>();
        groups.values().forEach(list -> unique.add(list.get(0)));
        int batchSize = aiProperties.getBatchSize() == null || aiProperties.getBatchSize() < 1 ? 20 : aiProperties.getBatchSize();

        for (int i = 0; i < unique.size(); i += batchSize) {
            List<SuperStarQuestion> part = new ArrayList<>();
            for (int j = i; j < Math.min(i + batchSize, unique.size()); j++) {
                part.add(unique.get(j));
            }
            Map<String, String> result;
            try {
                // 两批 AI 请求之间随机停顿，模拟人工节奏
                if (i > 0) {
                    humanPause(500, 1400);
                }
                result = requestAi(part, st);
            } catch (Throwable e) {
                // AI 调用失败（含类加载错误）只降级为默认答案，不能中断刷课任务
                st.setMessage("AI 调用异常: " + trim(e.getMessage()));
                continue;
            }
            for (SuperStarQuestion q : part) {
                String ans = result.get(q.getStemHash() == null ? String.valueOf(q.getId()) : q.getStemHash());
                if (ans == null || ans.isEmpty()) {
                    continue;
                }
                for (SuperStarQuestion same : groups.get(q.getStemHash() == null ? String.valueOf(q.getId()) : q.getStemHash())) {
                    same.setAnswer(ans);
                    same.setAnswerSource(2);
                }
                st.addAi(1);
                saveBank(q, ans);
            }
        }
    }

    private Map<String, String> requestAi(List<SuperStarQuestion> part, RunState st) throws Exception {
        List<Map<String, Object>> payload = new ArrayList<>();
        for (int i = 0; i < part.size(); i++) {
            SuperStarQuestion q = part.get(i);
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("i", i + 1);
            item.put("t", q.getQType());
            item.put("q", q.getTitle());
            item.put("o", splitOptions(q.getOptions()));
            payload.add(item);
        }
        String system = "你是学习通课程测验的答题助手。只输出 JSON 数组，不要解释、不要 Markdown。"
                + "元素格式 {\"i\":题号,\"a\":答案}。"
                + "single 的 a 为一个选项字母（如 A）；multiple 的 a 为升序拼接的字母（如 AC）；"
                + "judgement 的 a 为 true 或 false；completion 的 a 为答案原文，多个空用 # 分隔。";

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", aiProperties.getModel());
        body.put("temperature", 0.1);
        body.put("max_tokens", Math.max(512, part.size() * 40));
        String thinkingType = aiProperties.getThinkingType();
        if (thinkingType != null && !thinkingType.trim().isEmpty()) {
            // 关闭思考可显著减少输出 token 与等待时间
            body.put("thinking", Collections.singletonMap("type", thinkingType.trim()));
        }
        body.put("messages", Arrays.asList(
                msg("system", system),
                msg("user", json.writeValueAsString(payload))
        ));

        String base = aiProperties.getBaseUrl() == null ? "" : aiProperties.getBaseUrl().trim();
        if (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        if (base.isEmpty()) {
            // baseUrl 未配置时拼出的是相对路径，直接跳过 AI 请求，交给默认答案兜底
            st.setMessage("AI baseUrl 未配置，跳过");
            return Collections.emptyMap();
        }
        Request request = new Request.Builder()
                .url(base + "/chat/completions")
                .header("Authorization", "Bearer " + aiProperties.getApiKey().trim())
                .header("Content-Type", "application/json")
                .post(RequestBody.create(json.writeValueAsBytes(body), MediaType.parse("application/json")))
                .build();

        try (Response response = http.newCall(request).execute()) {
            String raw = response.body() == null ? "" : response.body().string();
            if (!response.isSuccessful()) {
                st.setMessage("AI 请求失败 HTTP " + response.code());
                return Collections.emptyMap();
            }
            JsonNode root = json.readTree(raw);
            String content = root.path("choices").path(0).path("message").path("content").asText("");
            return parseAiAnswers(content, part);
        }
    }

    private Map<String, String> parseAiAnswers(String content, List<SuperStarQuestion> part) {
        Map<String, String> out = new HashMap<>();
        if (content == null || content.isEmpty()) {
            return out;
        }
        String text = content.trim();
        if (text.startsWith("```")) {
            int nl = text.indexOf('\n');
            text = nl > 0 ? text.substring(nl + 1) : text;
            if (text.endsWith("```")) {
                text = text.substring(0, text.length() - 3);
            }
        }
        int start = text.indexOf('[');
        int end = text.lastIndexOf(']');
        if (start < 0 || end <= start) {
            return out;
        }
        try {
            JsonNode arr = json.readTree(text.substring(start, end + 1));
            for (JsonNode node : arr) {
                int i = node.path("i").asInt(0);
                if (i < 1 || i > part.size()) {
                    continue;
                }
                SuperStarQuestion q = part.get(i - 1);
                String ans = normalize(q.getQType(), node.path("a").asText(""));
                if (ans != null && !ans.isEmpty()) {
                    out.put(q.getStemHash() == null ? String.valueOf(q.getId()) : q.getStemHash(), ans);
                }
            }
        } catch (Exception e) {
            log.warn("AI 返回解析失败: {}", trim(e.getMessage()));
        }
        return out;
    }

    private void saveBank(SuperStarQuestion q, String answer) {
        if (q.getStemHash() == null || answer == null || answer.isEmpty()) {
            return;
        }
        try {
            List<SuperStarQuestionBank> olds = bankMapper.selectList(new LambdaQueryWrapper<SuperStarQuestionBank>()
                    .eq(SuperStarQuestionBank::getStemHash, q.getStemHash()));
            if (!olds.isEmpty()) {
                // 一题多解：同一题干保留多个可选答案，作答时随机取一个，更像人工
                SuperStarQuestionBank old = olds.get(0);
                String merged = mergeAnswer(old.getAnswer(), answer);
                if (!merged.equals(old.getAnswer())) {
                    old.setAnswer(merged).setUpdateTime(LocalDateTime.now());
                    bankMapper.updateById(old);
                }
                return;
            }
            bankMapper.insert(new SuperStarQuestionBank()
                    .setStemHash(q.getStemHash())
                    .setQType(q.getQType())
                    .setTitle(q.getTitle())
                    .setOptions(q.getOptions())
                    .setAnswer(answer)
                    .setHitCount(0)
                    .setSource("ai")
                    .setUpdateTime(LocalDateTime.now()));
        } catch (Exception ignore) {
            // 唯一键冲突表示已被并发写入
        }
    }

    /** 合并多解答案，最多保留 3 个，用 | 分隔 */
    private String mergeAnswer(String oldAnswer, String answer) {
        java.util.LinkedHashSet<String> set = new java.util.LinkedHashSet<>();
        if (oldAnswer != null) {
            for (String part : oldAnswer.split("\\|")) {
                if (!part.trim().isEmpty()) {
                    set.add(part.trim());
                }
            }
        }
        set.add(answer.trim());
        List<String> list = new ArrayList<>(set);
        if (list.size() > 3) {
            list = list.subList(0, 3);
        }
        return String.join("|", list);
    }

    /** 一题多解时随机取一个答案 */
    private String pickAnswer(String raw) {
        if (raw == null || raw.isEmpty()) {
            return raw;
        }
        String[] parts = raw.split("\\|");
        if (parts.length == 1) {
            return parts[0];
        }
        return parts[java.util.concurrent.ThreadLocalRandom.current().nextInt(parts.length)];
    }

    /** 模拟人工操作的随机停顿 */
    private void humanPause(int minMs, int maxMs) {
        try {
            Thread.sleep(java.util.concurrent.ThreadLocalRandom.current().nextLong(minMs, maxMs));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** 无 AI 或无答案时的兜底 */
    private void fillDefaults(List<SuperStarQuestion> questions) {
        for (SuperStarQuestion q : questions) {
            String type = q.getQType() == null ? "" : q.getQType();
            String ans;
            if ("judgement".equals(type)) {
                ans = "true";
            } else if ("completion".equals(type)) {
                // 填空/简答无法兜底，保持空，提交前会被拦截
                continue;
            } else {
                ans = firstOptionLetter(q.getOptions());
            }
            if (ans != null && !ans.isEmpty()) {
                q.setAnswer(ans);
                q.setAnswerSource(3);
            }
        }
    }

    private String firstOptionLetter(String options) {
        if (options == null) {
            return "A";
        }
        for (String line : options.split("\\n")) {
            Matcher m = Pattern.compile("^\\s*([A-Za-z])").matcher(line);
            if (m.find()) {
                return m.group(1).toUpperCase();
            }
        }
        return "A";
    }

    /* ============================ 提交 ============================ */

    private void submitWork(SuperStarWork work, String cookie, RunState st) {
        if (work.getStatus() != null && work.getStatus() == WORK_SUBMITTED) {
            return;
        }
        st.setMessage("提交 " + work.getSectionTitle());
        try {
            // 打开测验页前随机停顿，模拟人工
            humanPause(700, 1800);
            String html = fetchWorkPage(work, cookie);
            Map<String, Object> form = html == null ? null : Decode.decodeQuestionsInfo(html);
            Object decoded = form == null ? null : form.get("questions");
            if (!(decoded instanceof List) || ((List<?>) decoded).isEmpty()) {
                // 页面无题目：已交卷 / 已完成，或是登录态失效
                boolean alreadyDone = html != null && (html.contains("已完成") || html.contains("已提交")
                        || html.contains("已批阅") || html.contains("作业已") || html.contains("我的答案")
                        || html.contains("查看答案"));
                if (alreadyDone) {
                    work.setStatus(WORK_SUBMITTED).setErrorMessage("").setUpdateTime(LocalDateTime.now());
                    workMapper.updateById(work);
                    st.addSubmitted(1);
                } else {
                    work.setStatus(WORK_FAILED)
                            .setErrorMessage("测验页面无题目，可能登录态失效或测验未开放")
                            .setUpdateTime(LocalDateTime.now());
                    workMapper.updateById(work);
                    st.addFailed(1);
                }
                return;
            }
            List<SuperStarQuestion> rows = questionMapper.selectList(new LambdaQueryWrapper<SuperStarQuestion>()
                    .eq(SuperStarQuestion::getWorkId, work.getId()));
            Map<String, SuperStarQuestion> byQid = new HashMap<>();
            rows.forEach(q -> byQid.put(q.getQid(), q));

            int filled = 0;
            int missing = 0;
            for (Object o : (List<?>) decoded) {
                if (!(o instanceof Map)) {
                    continue;
                }
                Map<?, ?> m = (Map<?, ?>) o;
                String qid = str(m.get("id"));
                SuperStarQuestion row = byQid.get(qid);
                if (row == null || row.getAnswer() == null || row.getAnswer().isEmpty()) {
                    missing++;
                    continue;
                }
                form.put("answer" + qid, row.getAnswer());
                // 题型编码必须以本次题目页的隐藏域为准：简答/填空等复杂题型的编码无法由类型名推导
                form.put("answertype" + qid, pageAnswerType(m, qid));
                filled++;
            }
            if (missing > 0) {
                work.setStatus(WORK_FAILED)
                        .setAnsweredCount(filled)
                        .setErrorMessage("有 " + missing + " 题未获取到答案，暂不提交")
                        .setUpdateTime(LocalDateTime.now());
                workMapper.updateById(work);
                st.addFailed(1);
                return;
            }
            form.remove("questions");
            // 提交地址与作业答案 ID 都要取本次页面上的真实值，否则服务端会返回“无效的参数”
            String answerId = hiddenValue(html, "answerId");
            if (answerId != null && !answerId.isEmpty()) {
                form.put("answerId", answerId);
            }
            String action = formAction(html);
            if ((action == null || action.isEmpty()) && html.contains("我的答案")) {
                // 已交卷后的查看页没有提交表单，直接标记为已提交，避免反复重试
                work.setStatus(WORK_SUBMITTED).setAnsweredCount(filled).setErrorMessage("")
                        .setUpdateTime(LocalDateTime.now());
                workMapper.updateById(work);
                st.addSubmitted(1);
                return;
            }
            String submitUrl = buildSubmitUrl(action);
            String raw = postAnswers(submitUrl, form, cookie);
            if (isSubmitSuccess(raw)) {
                work.setStatus(WORK_SUBMITTED)
                        .setAnsweredCount(filled)
                        .setErrorMessage(null)
                        .setUpdateTime(LocalDateTime.now());
                workMapper.updateById(work);
                st.addSubmitted(1);
            } else {
                work.setStatus(WORK_FAILED)
                        .setAnsweredCount(filled)
                        .setErrorMessage(submitFailReason(raw))
                        .setUpdateTime(LocalDateTime.now());
                workMapper.updateById(work);
                st.addFailed(1);
            }
        } catch (Exception e) {
            work.setStatus(WORK_FAILED)
                    .setErrorMessage(trim(e.getClass().getSimpleName() + ": " + e.getMessage()))
                    .setUpdateTime(LocalDateTime.now());
            workMapper.updateById(work);
            st.addFailed(1);
        }
    }

    private String fetchWorkPage(SuperStarWork work, String cookie) throws Exception {
        HttpUrl.Builder b = HttpUrl.parse(WORK_API).newBuilder()
                .addQueryParameter("api", "1")
                .addQueryParameter("workId", nz(work.getWorkId()))
                .addQueryParameter("jobid", nz(work.getJobId()))
                .addQueryParameter("originJobId", nz(work.getJobId()))
                .addQueryParameter("needRedirect", "true")
                .addQueryParameter("skipHeader", "true")
                .addQueryParameter("knowledgeid", nz(work.getKnowledgeId()))
                .addQueryParameter("ktoken", nz(work.getKtoken()))
                .addQueryParameter("cpi", nz(work.getCpi()))
                .addQueryParameter("ut", "s")
                .addQueryParameter("clazzId", nz(work.getClazzId()))
                .addQueryParameter("enc", nz(work.getEnc()))
                .addQueryParameter("mooc2", "1")
                .addQueryParameter("courseid", nz(work.getCourseId()));
        Request request = new Request.Builder()
                .url(b.build())
                .header("Cookie", cookie)
                .header("User-Agent", UA)
                .get()
                .build();
        try (Response response = http.newCall(request).execute()) {
            if (response.body() == null) {
                return null;
            }
            return response.body().string();
        }
    }

    private String postAnswers(String url, Map<String, Object> form, String cookie) throws Exception {
        FormBody.Builder fb = new FormBody.Builder(StandardCharsets.UTF_8);
        for (Map.Entry<String, Object> e : form.entrySet()) {
            if (e.getValue() != null) {
                fb.add(e.getKey(), String.valueOf(e.getValue()));
            }
        }
        Request request = new Request.Builder()
                .url(url)
                .post(fb.build())
                .header("Cookie", cookie)
                .header("Host", "mooc1.chaoxing.com")
                .header("X-Requested-With", "XMLHttpRequest")
                .header("User-Agent", UA)
                .header("Accept", "application/json, text/javascript, */*; q=0.01")
                .header("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                .header("Origin", "https://mooc1.chaoxing.com")
                .build();
        try (Response response = http.newCall(request).execute()) {
            return response.body() == null ? "" : response.body().string();
        }
    }

    /** 题目页里的表单 action（含 workid / token 等必需参数） */
    private String formAction(String html) {
        org.jsoup.nodes.Document doc = Jsoup.parse(html);
        Element form = doc.selectFirst("form[action*=addStudentWorkNewWeb]");
        if (form == null) {
            form = doc.selectFirst("form:has(div.singleQuesId)");
        }
        return form == null ? null : form.attr("action");
    }

    /** 取题目页中的隐藏域值 */
    private String hiddenValue(String html, String name) {
        Element input = Jsoup.parse(html).selectFirst("input[name=" + name + "]");
        return input == null ? "" : input.attr("value");
    }

    /** 优先使用题目页自带的题型编码，缺失时按类型名推导 */
    private String pageAnswerType(Map<?, ?> question, String qid) {
        Object field = question.get("answerField");
        if (field instanceof Map) {
            Object type = ((Map<?, ?>) field).get("answertype" + qid);
            if (type != null && !String.valueOf(type).isEmpty()) {
                return String.valueOf(type);
            }
        }
        return typeCode(str(question.get("type")));
    }

    private String buildSubmitUrl(String action) {
        if (action == null || action.isEmpty()) {
            return SUBMIT_API;
        }
        String url = action.startsWith("http") ? action : "https://mooc1.chaoxing.com/mooc-ans/work/" + action;
        return url + "&ua=pc&formType=post&saveStatus=1&version=1";
    }

    private boolean isSubmitSuccess(String raw) {
        if (raw == null) {
            return false;
        }
        String lower = raw.toLowerCase();
        return lower.contains("\"msg\":\"success") || lower.contains("\"msg\": \"success")
                || lower.contains("\"status\":true") || lower.contains("\"status\": true");
    }

    /** 把服务端原始返回压缩成可读的失败原因 */
    private String submitFailReason(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return "提交无响应，请检查网络或登录态";
        }
        if (raw.contains("passport2.chaoxing.com") || raw.trim().startsWith("<")) {
            return "登录态已失效，请重新登录账号后再试";
        }
        String reason = raw.replaceAll("\\s+", " ").trim();
        if (reason.length() > 120) {
            reason = reason.substring(0, 120) + "…";
        }
        return "提交失败：" + reason;
    }


    /* ============================ 进度 ============================ */

    /**
     * 账号下每门课程的作答进度（数据库统计 + 当前运行状态）
     */
    public Map<String, Object> progress(String account) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("account", account);
        List<SuperStarWork> works = workMapper.selectList(new LambdaQueryWrapper<SuperStarWork>()
                .eq(SuperStarWork::getLoginAccount, account)
                .orderByAsc(SuperStarWork::getCourseName)
                .orderByAsc(SuperStarWork::getChapterIndex)
                .orderByAsc(SuperStarWork::getId));
        if (works.isEmpty()) {
            out.put("courses", Collections.emptyList());
            return out;
        }
        Map<String, List<SuperStarWork>> byCourse = new LinkedHashMap<>();
        for (SuperStarWork w : works) {
            byCourse.computeIfAbsent(w.getCourseName() == null ? "" : w.getCourseName(), k -> new ArrayList<>()).add(w);
        }
        List<Map<String, Object>> courses = new ArrayList<>();
        for (Map.Entry<String, List<SuperStarWork>> entry : byCourse.entrySet()) {
            courses.add(courseProgress(account, entry.getKey(), entry.getValue()));
        }
        out.put("courses", courses);
        return out;
    }

    private Map<String, Object> courseProgress(String account, String courseName, List<SuperStarWork> works) {
        Map<String, Object> c = new LinkedHashMap<>();
        int total = works.size();
        int submitted = 0;
        int failed = 0;
        int pending = 0;
        Map<Integer, Map<String, Object>> chapterMap = new TreeMap<>();
        List<Long> ids = new ArrayList<>();
        for (SuperStarWork w : works) {
            ids.add(w.getId());
            int status = w.getStatus() == null ? 0 : w.getStatus();
            if (status == WORK_SUBMITTED) {
                submitted++;
            } else if (status == WORK_FAILED) {
                failed++;
            } else {
                pending++;
            }
            int idx = w.getChapterIndex() == null ? 0 : w.getChapterIndex();
            Map<String, Object> ch = chapterMap.computeIfAbsent(idx, k -> {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("index", k);
                m.put("works", new ArrayList<Map<String, Object>>());
                return m;
            });
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", String.valueOf(w.getId()));
            item.put("title", w.getSectionTitle());
            item.put("questions", w.getQuestionCount());
            item.put("answered", w.getAnsweredCount());
            item.put("status", status);
            item.put("error", w.getErrorMessage());
            ((List<Map<String, Object>>) ch.get("works")).add(item);
        }

        List<SuperStarQuestion> questions = questionMapper.selectList(new LambdaQueryWrapper<SuperStarQuestion>()
                .in(SuperStarQuestion::getWorkId, ids));
        int totalQ = questions.size();
        int bankHits = 0;
        int aiCount = 0;
        int answered = 0;
        for (SuperStarQuestion q : questions) {
            if (q.getAnswer() != null && !q.getAnswer().isEmpty()) {
                answered++;
            }
            int src = q.getAnswerSource() == null ? 0 : q.getAnswerSource();
            if (src == 1) {
                bankHits++;
            } else if (src == 2) {
                aiCount++;
            }
        }

        RunState st = states.get(account + "|" + courseName);
        c.put("account", account);
        c.put("courseName", courseName);
        c.put("totalWorks", total);
        c.put("submittedWorks", submitted);
        c.put("failedWorks", failed);
        c.put("pendingWorks", pending);
        c.put("totalQuestions", totalQ);
        c.put("answeredQuestions", answered);
        c.put("bankHits", bankHits);
        c.put("aiQuestions", aiCount);
        c.put("running", st != null && st.isRunning());
        c.put("phase", st == null ? "" : st.getPhase());
        c.put("message", st == null ? "" : st.getMessage());
        c.put("chapterIndex", st == null ? -1 : st.getChapterIndex());
        c.put("chapterNo", st == null ? 0 : st.getChapterNo());
        c.put("chapterTotal", st == null ? 0 : st.getChapterTotal());
        c.put("percent", total == 0 ? 0 : Math.round(submitted * 1000.0 / total) / 10.0);
        List<Map<String, Object>> chapters = new ArrayList<>(chapterMap.values());
        for (Map<String, Object> ch : chapters) {
            List<Map<String, Object>> ws = (List<Map<String, Object>>) ch.get("works");
            ch.put("title", "第 " + (((Integer) ch.get("index")) + 1) + " 章");
            ch.put("count", ws.size());
        }
        c.put("chapters", chapters);
        return c;
    }

    /* ============================ 工具 ============================ */

    private RunState state(String account, String courseName) {
        return states.computeIfAbsent(account + "|" + courseName, k -> new RunState());
    }

    private Map<String, Object> msg(String role, String content) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("role", role);
        m.put("content", content);
        return m;
    }

    private List<String> splitOptions(String options) {
        List<String> list = new ArrayList<>();
        if (options == null || options.isEmpty()) {
            return list;
        }
        for (String line : options.split("\\n")) {
            if (!line.trim().isEmpty()) {
                list.add(line.trim());
            }
        }
        return list;
    }

    private String normalize(String type, String raw) {
        if (raw == null) {
            return null;
        }
        String text = raw.trim();
        if (text.isEmpty()) {
            return null;
        }
        String t = type == null ? "" : type;
        switch (t) {
            case "judgement": {
                String s = text.toLowerCase();
                if (s.contains("true") || s.contains("正确") || s.equals("t") || s.equals("对") || s.equals("√")) {
                    return "true";
                }
                if (s.contains("false") || s.contains("错误") || s.equals("f") || s.equals("错") || s.equals("×")) {
                    return "false";
                }
                return null;
            }
            case "multiple": {
                StringBuilder sb = new StringBuilder();
                for (char ch : text.toUpperCase().toCharArray()) {
                    if (ch >= 'A' && ch <= 'Z' && sb.indexOf(String.valueOf(ch)) < 0) {
                        sb.append(ch);
                    }
                }
                if (sb.length() == 0) {
                    return null;
                }
                char[] arr = sb.toString().toCharArray();
                Arrays.sort(arr);
                return new String(arr);
            }
            case "single": {
                for (char ch : text.toUpperCase().toCharArray()) {
                    if (ch >= 'A' && ch <= 'Z') {
                        return String.valueOf(ch);
                    }
                }
                return null;
            }
            case "completion":
                return text;
            default:
                return text;
        }
    }

    private String typeCode(String type) {
        if ("multiple".equals(type)) {
            return "1";
        }
        if ("completion".equals(type)) {
            return "2";
        }
        if ("judgement".equals(type)) {
            return "3";
        }
        return "0";
    }

    private String stemHash(String title) {
        return com.tihai.utils.AnswerUtil.stemHash(title);
    }

    private String cookieHeader(String raw) {
        if (raw == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (String part : raw.split(",\\s*")) {
            String kv = part.split(";")[0].trim();
            if (!kv.contains("=")) {
                continue;
            }
            String key = kv.substring(0, kv.indexOf('=')).toLowerCase();
            if ("path".equals(key) || "domain".equals(key) || "expires".equals(key)) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append("; ");
            }
            sb.append(kv);
        }
        return sb.toString();
    }

    private void sleepRandom() {
        try {
            Thread.sleep(ThreadLocalRandom.current().nextLong(2500, 6500));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    private String nz(String s) {
        return s == null ? "" : s;
    }

    private String trim(String s) {
        if (s == null) {
            return "";
        }
        return s.length() > 220 ? s.substring(0, 220) : s;
    }

    /**
     * 单门课程运行状态
     */
    public static class RunState {
        private volatile boolean running;
        private volatile String phase = "";
        private volatile String message = "";
        private volatile int chapterIndex = -1;
        private volatile int chapterNo;
        private volatile int chapterTotal;
        private volatile int bankHits;
        private volatile int aiQuestions;
        private volatile int submitted;
        private volatile int failed;

        void reset() {
            phase = "";
            message = "";
            chapterIndex = -1;
            chapterNo = 0;
            chapterTotal = 0;
            bankHits = 0;
            aiQuestions = 0;
            submitted = 0;
            failed = 0;
        }

        public boolean isRunning() {
            return running;
        }

        public void setRunning(boolean running) {
            this.running = running;
        }

        public String getPhase() {
            return phase;
        }

        public void setPhase(String phase) {
            this.phase = phase;
        }

        public String getMessage() {
            return message;
        }

        public void setMessage(String message) {
            this.message = message;
        }

        public int getChapterIndex() {
            return chapterIndex;
        }

        public void setChapterIndex(int chapterIndex) {
            this.chapterIndex = chapterIndex;
        }

        public int getChapterNo() {
            return chapterNo;
        }

        public void setChapterNo(int chapterNo) {
            this.chapterNo = chapterNo;
        }

        public int getChapterTotal() {
            return chapterTotal;
        }

        public void setChapterTotal(int chapterTotal) {
            this.chapterTotal = chapterTotal;
        }

        void addBank(int n) {
            bankHits += n;
        }

        void addAi(int n) {
            aiQuestions += n;
        }

        void addSubmitted(int n) {
            submitted += n;
        }

        void addFailed(int n) {
            failed += n;
        }
    }
}
