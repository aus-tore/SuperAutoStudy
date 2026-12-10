package com.tihai.controller;

import com.tihai.common.R;
import com.tihai.service.superstar.AiConfigService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.sql.DataSource;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * @Description : 运行环境自检接口：Java / MySQL 版本、数据库连通性、配置目录可写性
 * 供控制台“智能诊断”判断安装环境是否满足要求，异常时引导用户反馈或提交 PR
 **/
@RestController
@RequestMapping("/chaoxing/dashboard")
public class SuperStarEnvController {

    private static final Logger log = LoggerFactory.getLogger(SuperStarEnvController.class);

    /** 最低要求：Java 17，MySQL 5.7 */
    private static final int MIN_JAVA = 17;
    private static final String MIN_MYSQL = "5.7";

    @Autowired
    private DataSource dataSource;

    @Autowired
    private AiConfigService aiConfigService;

    @Value("${app.version:1.0.0}")
    private String appVersion;

    @GetMapping("/env")
    public R env() {
        Map<String, Object> data = new LinkedHashMap<>();
        List<Map<String, Object>> checks = new ArrayList<>();

        String javaVersion = System.getProperty("java.version", "unknown");
        String javaVendor = System.getProperty("java.vendor", "");
        int javaMajor = parseJavaMajor(javaVersion);
        checks.add(check("java", "Java 运行环境",
                ">=" + MIN_JAVA, javaVersion + "（" + javaVendor + "）",
                javaMajor >= MIN_JAVA,
                javaMajor >= MIN_JAVA ? "版本满足要求"
                        : "Java 版本过低，请安装 JDK 17 或使用新版本安装包（内置运行环境）"));

        String mysqlVersion = "";
        boolean dbOk = false;
        String dbError = "";
        String dbUrl = "";
        try (Connection conn = dataSource.getConnection()) {
            mysqlVersion = conn.getMetaData().getDatabaseProductVersion();
            dbUrl = conn.getMetaData().getURL();
            dbOk = true;
        } catch (Exception e) {
            dbError = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            log.warn("环境自检：数据库连接失败 {}", dbError);
        }
        checks.add(check("database", "MySQL 数据库连接",
                "可连接", dbOk ? ("已连接 · " + mysqlVersion) : ("不可用 · " + dbError),
                dbOk,
                dbOk ? "数据库连接正常" : "数据库未启动、端口不通或账号密码不正确，请检查 MySQL 服务与配置"));

        boolean mysqlPass = dbOk && versionAtLeast(mysqlVersion, MIN_MYSQL);
        checks.add(check("mysql", "MySQL 版本",
                ">=" + MIN_MYSQL, mysqlVersion.isEmpty() ? "未知" : mysqlVersion,
                mysqlPass,
                mysqlPass ? "版本满足要求"
                        : (dbOk ? "MySQL 版本过低，建议升级到 8.0" : "无法读取版本（数据库未连接）")));

        Path configPath = aiConfigService.configPath();
        boolean writable;
        String writeError = "";
        try {
            if (configPath.getParent() != null) {
                Files.createDirectories(configPath.getParent());
            }
            writable = Files.isWritable(configPath.getParent());
        } catch (Exception e) {
            writable = false;
            writeError = e.getMessage();
        }
        checks.add(check("config", "配置目录可写",
                "可写", writable ? configPath.getParent().toString() : ("不可写 · " + writeError),
                writable,
                writable ? "可以保存 AI 配置" : "安装目录权限不足，请以管理员身份运行或更换安装位置"));

        data.put("appVersion", appVersion);
        data.put("os", System.getProperty("os.name") + " " + System.getProperty("os.arch"));
        data.put("javaVersion", javaVersion);
        data.put("javaHome", System.getProperty("java.home", ""));
        data.put("mysqlVersion", mysqlVersion);
        data.put("dbUrl", maskUrl(dbUrl));
        data.put("configPath", configPath.toString());
        data.put("aiConfigured", aiConfigService.configured());
        data.put("checks", checks);

        boolean allPass = checks.stream().allMatch(c -> Boolean.TRUE.equals(c.get("pass")));
        data.put("allPass", allPass);
        List<Map<String, Object>> failed = new ArrayList<>();
        checks.stream().filter(c -> !Boolean.TRUE.equals(c.get("pass"))).forEach(failed::add);
        data.put("failed", failed);
        return R.ok().put(data);
    }

    private Map<String, Object> check(String key, String name, String required,
                                      String actual, boolean pass, String hint) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("key", key);
        item.put("name", name);
        item.put("required", required);
        item.put("actual", actual);
        item.put("pass", pass);
        item.put("hint", hint);
        return item;
    }

    private static int parseJavaMajor(String version) {
        if (version == null || version.isEmpty()) {
            return -1;
        }
        try {
            String v = version.startsWith("1.") ? version.substring(2) : version;
            int dot = v.indexOf('.');
            return Integer.parseInt(dot > 0 ? v.substring(0, dot) : v);
        } catch (Exception e) {
            return -1;
        }
    }

    /** 简化版本比较：只比较主版本，MySQL 5.7 视为满足 */
    private static boolean versionAtLeast(String version, String min) {
        if (version == null || version.isEmpty()) {
            return false;
        }
        try {
            String v = version.trim();
            int major = Integer.parseInt(v.split("[.]")[0]);
            int minMajor = Integer.parseInt(min.split("[.]")[0]);
            if (major != minMajor) {
                return major > minMajor;
            }
            int minMinor = Integer.parseInt(min.split("[.]")[1]);
            String[] parts = v.split("[.]");
            int minor = parts.length > 1 ? Integer.parseInt(parts[1], 0, Math.min(2, parts[1].length()), 10) : 0;
            return minor >= minMinor;
        } catch (Exception e) {
            return false;
        }
    }

    /** JDBC URL 里可能带账号信息，这里只保留 host/port/database */
    private static String maskUrl(String url) {
        if (url == null) {
            return "";
        }
        int q = url.indexOf('?');
        String head = q > 0 ? url.substring(0, q) : url;
        return head.replaceAll("(?i)(user|password)=[^&]*", "$1=***");
    }
}
