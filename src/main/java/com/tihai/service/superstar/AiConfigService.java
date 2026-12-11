package com.tihai.service.superstar;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tihai.properties.AiProperties;
import lombok.extern.slf4j.Slf4j;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import javax.annotation.PostConstruct;
import java.io.InputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.TimeUnit;

/**
 * @Description : AI 接口配置的运行时读写
 * 配置保存在安装目录的 data/ai.dat（可用 -Dsas.config.dir 覆盖），API Key 使用
 * Windows DPAPI（CurrentUser）加密，安装包内只放空配置。
 * 每个使用者安装后自行填写自己的 API Key，不会随程序分发。
 **/
@Service
@Slf4j
public class AiConfigService {

    private static final String FILE_NAME = "ai.dat";
    private static final String LEGACY_FILE_NAME = "ai.properties";
    private static final String DEFAULT_BASE_URL = "https://ark.cn-beijing.volces.com/api/v3";

    private final AiProperties aiProperties;
    private final ObjectMapper json = new ObjectMapper();
    private final OkHttpClient http = new OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .build();

    @Autowired
    public AiConfigService(AiProperties aiProperties) {
        this.aiProperties = aiProperties;
    }

    @PostConstruct
    public void init() {
        load();
    }

    /** 配置文件位置：-Dsas.config.dir > 环境变量 SAS_CONFIG_DIR > 程序运行目录/data（避免写入系统盘） */
    public Path configPath() {
        String dir = System.getProperty("sas.config.dir");
        if (!notBlank(dir)) {
            dir = System.getenv("SAS_CONFIG_DIR");
        }
        Path base = notBlank(dir)
                ? Paths.get(dir.trim())
                : Paths.get(System.getProperty("user.dir"), "data");
        return base.resolve(FILE_NAME);
    }

    private void load() {
        Path path = configPath();
        if (!Files.isRegularFile(path)) {
            loadLegacy();
            log.info("AI 未配置：可在控制台“AI 接入”中填写 API Key（配置文件：{}）", path);
            return;
        }
        Properties props = new Properties();
        try (InputStream in = Files.newInputStream(path)) {
            props.load(new java.io.InputStreamReader(in, StandardCharsets.UTF_8));
        } catch (Exception e) {
            log.warn("AI 配置文件读取失败：{}（{}）", path, e.getMessage());
            return;
        }
        String key = "";
        String cipher = props.getProperty("api-key-dpapi");
        if (notBlank(cipher)) {
            try {
                key = dpapi(false, cipher.trim());
            } catch (Exception e) {
                log.warn("API Key 解密失败（可能是换了 Windows 用户或拷贝了别的机器的配置文件）：{}", e.getMessage());
            }
        }
        // 兼容旧版本的明文 key 字段
        if (!notBlank(key)) {
            key = props.getProperty("api-key");
        }
        apply(props.getProperty("base-url"), key,
                props.getProperty("model"), props.getProperty("thinking-type"));
        log.info("AI 配置已从 {} 载入，当前状态：{}", path, configured() ? "已配置" : "未配置");
    }

    /** 迁移旧版明文配置（ai.properties）：重新加密保存后删除明文文件 */
    private void loadLegacy() {
        Path legacy = configPath().resolveSibling(LEGACY_FILE_NAME);
        if (!Files.isRegularFile(legacy)) {
            return;
        }
        Properties props = new Properties();
        try (InputStream in = Files.newInputStream(legacy)) {
            props.load(new java.io.InputStreamReader(in, StandardCharsets.UTF_8));
        } catch (Exception e) {
            log.warn("旧版 AI 配置读取失败：{}（{}）", legacy, e.getMessage());
            return;
        }
        apply(props.getProperty("base-url"), props.getProperty("api-key"),
                props.getProperty("model"), props.getProperty("thinking-type"));
        if (notBlank(aiProperties.getApiKey())) {
            try {
                persist();
                Files.deleteIfExists(legacy);
                log.info("旧版明文 AI 配置已加密迁移到 {}，并删除明文文件", configPath());
            } catch (Exception e) {
                log.warn("旧版 AI 配置迁移失败：{}", e.getMessage());
            }
        }
    }

    /**
     * 调用 Windows DPAPI（当前用户范围）加解密，密钥由系统托管，无需用户再记密码。
     *
     * @param encrypt true=加密，false=解密
     */
    private static String dpapi(boolean encrypt, String input) throws Exception {
        String script = encrypt
                ? "Add-Type -AssemblyName System.Security;" +
                  "$b=[Text.Encoding]::UTF8.GetBytes($env:SAS_SECRET);" +
                  "$p=[Security.Cryptography.ProtectedData]::Protect($b,$null,'CurrentUser');" +
                  "[Convert]::ToBase64String($p)"
                : "Add-Type -AssemblyName System.Security;" +
                  "$b=[Convert]::FromBase64String($env:SAS_SECRET);" +
                  "$p=[Security.Cryptography.ProtectedData]::Unprotect($b,$null,'CurrentUser');" +
                  "[Text.Encoding]::UTF8.GetString($p)";
        ProcessBuilder pb = new ProcessBuilder("powershell", "-NoProfile", "-NonInteractive", "-Command", script);
        pb.environment().put("SAS_SECRET", input);
        pb.redirectErrorStream(true);
        Process process = pb.start();
        StringBuilder out = new StringBuilder();
        try (java.io.BufferedReader reader = new java.io.BufferedReader(
                new java.io.InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                out.append(line);
            }
        }
        if (!process.waitFor(20, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new IllegalStateException("DPAPI 调用超时");
        }
        String result = out.toString().trim();
        if (process.exitValue() != 0 || result.isEmpty()) {
            throw new IllegalStateException("DPAPI 调用失败：" + result);
        }
        return result;
    }

    private void apply(String baseUrl, String apiKey, String model, String thinkingType) {
        if (notBlank(baseUrl)) {
            aiProperties.setBaseUrl(baseUrl.trim());
        }
        if (notBlank(apiKey)) {
            aiProperties.setApiKey(apiKey.trim());
        }
        if (notBlank(model)) {
            aiProperties.setModel(model.trim());
        }
        if (thinkingType != null) {
            // 允许显式留空：表示不向接口传 thinking 参数（非思考模型）
            aiProperties.setThinkingType(thinkingType.trim());
        }
    }

    /** AI 是否可用：地址 / Key / 模型三项齐全 */
    public boolean configured() {
        return notBlank(aiProperties.getApiKey())
                && notBlank(aiProperties.getBaseUrl())
                && notBlank(aiProperties.getModel());
    }

    /** 供控制台展示的配置视图（Key 脱敏） */
    public Map<String, Object> view() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("configured", configured());
        data.put("baseUrl", aiProperties.getBaseUrl());
        data.put("model", aiProperties.getModel());
        data.put("thinkingType", aiProperties.getThinkingType());
        data.put("keyMasked", maskKey(aiProperties.getApiKey()));
        data.put("hasKey", notBlank(aiProperties.getApiKey()));
        data.put("configPath", configPath().toString());
        return data;
    }

    /**
     * 保存配置。apiKey 留空表示沿用已保存的 Key（方便只改模型/地址）。
     */
    public void save(String baseUrl, String apiKey, String model, String thinkingType) {
        String url = baseUrl == null ? "" : baseUrl.trim();
        if (url.isEmpty()) {
            url = DEFAULT_BASE_URL;
        }
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            throw new IllegalArgumentException("接口地址必须以 http:// 或 https:// 开头");
        }
        try {
            new URL(url);
        } catch (Exception e) {
            throw new IllegalArgumentException("接口地址格式不正确");
        }
        String key = apiKey == null ? "" : apiKey.trim();
        if (key.isEmpty()) {
            key = aiProperties.getApiKey();
        }
        if (!notBlank(key)) {
            throw new IllegalArgumentException("API Key 不能为空");
        }
        String mdl = model == null ? "" : model.trim();
        if (mdl.isEmpty()) {
            throw new IllegalArgumentException("模型 ID 不能为空");
        }
        apply(url, key, mdl, thinkingType);
        persist();
        log.info("AI 配置已更新：baseUrl={}, model={}, key={}", url, mdl, maskKey(key));
    }

    /** 清除已保存的 Key，回到未配置状态 */
    public void clear() {
        aiProperties.setApiKey("");
        persist();
        log.info("AI 配置已清除，答题将只使用本地题库与默认答案");
    }

    /** 用当前保存的配置发起一次最小请求，验证 Key / 模型 / 地址是否可用 */
    public Map<String, Object> test() throws Exception {
        if (!configured()) {
            throw new IllegalStateException("尚未配置 API Key，请先填写并保存");
        }
        String base = aiProperties.getBaseUrl().trim();
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        Map<String, String> message = new LinkedHashMap<>();
        message.put("role", "user");
        message.put("content", "这是一次连接测试，请只回复 OK");
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("model", aiProperties.getModel());
        payload.put("max_tokens", 16);
        payload.put("messages", java.util.Collections.singletonList(message));

        long start = System.currentTimeMillis();
        Request request = new Request.Builder()
                .url(base + "/chat/completions")
                .header("Authorization", "Bearer " + aiProperties.getApiKey().trim())
                .header("Content-Type", "application/json")
                .post(RequestBody.create(json.writeValueAsString(payload),
                        MediaType.parse("application/json; charset=utf-8")))
                .build();

        Map<String, Object> result = new LinkedHashMap<>();
        try (Response response = http.newCall(request).execute()) {
            long cost = System.currentTimeMillis() - start;
            String body = response.body() == null ? "" : response.body().string();
            result.put("httpStatus", response.code());
            result.put("costMs", cost);
            if (!response.isSuccessful()) {
                result.put("ok", false);
                result.put("message", "接口返回 " + response.code() + "：" + errorMessage(body));
                return result;
            }
            JsonNode root = json.readTree(body);
            JsonNode content = root.path("choices").path(0).path("message").path("content");
            result.put("ok", true);
            result.put("reply", content.isMissingNode() ? "" : content.asText(""));
            result.put("message", "连接成功，耗时 " + cost + " ms");
            return result;
        }
    }

    private String errorMessage(String body) {
        if (body == null || body.isEmpty()) {
            return "无返回内容";
        }
        try {
            JsonNode root = json.readTree(body);
            JsonNode err = root.path("error");
            if (!err.isMissingNode()) {
                String code = err.path("code").asText("");
                String message = err.path("message").asText("");
                return (code.isEmpty() ? "" : code + " ") + message;
            }
        } catch (Exception ignore) {
            // 非 JSON 时截断返回原文
        }
        return body.length() > 300 ? body.substring(0, 300) + "…" : body;
    }

    private void persist() {
        Path path = configPath();
        Properties props = new Properties();
        props.setProperty("base-url", nullToEmpty(aiProperties.getBaseUrl()));
        props.setProperty("model", nullToEmpty(aiProperties.getModel()));
        props.setProperty("thinking-type", nullToEmpty(aiProperties.getThinkingType()));
        if (notBlank(aiProperties.getApiKey())) {
            try {
                props.setProperty("api-key-dpapi", dpapi(true, aiProperties.getApiKey().trim()));
            } catch (Exception e) {
                throw new IllegalStateException("API Key 加密失败：" + e.getMessage(), e);
            }
        }
        try {
            if (path.getParent() != null) {
                Files.createDirectories(path.getParent());
            }
            try (Writer writer = new OutputStreamWriter(Files.newOutputStream(path), StandardCharsets.UTF_8)) {
                props.store(writer, "SuperAutoStudy AI config (api-key encrypted by Windows DPAPI, current user only)");
            }
        } catch (Exception e) {
            throw new IllegalStateException("配置文件写入失败：" + e.getMessage(), e);
        }
    }

    private static boolean notBlank(String value) {
        return value != null && !value.trim().isEmpty();
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    /** Key 脱敏展示：保留前 8 位与后 4 位 */
    private static String maskKey(String key) {
        if (!notBlank(key)) {
            return "";
        }
        String k = key.trim();
        if (k.length() <= 14) {
            return k.substring(0, Math.min(4, k.length())) + "****";
        }
        return k.substring(0, 8) + "****" + k.substring(k.length() - 4);
    }
}
