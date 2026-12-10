package com.tihai.controller;

import com.tihai.common.R;
import com.tihai.service.superstar.AiConfigService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * @Description : 控制台“AI 接入”配置接口
 * 配置只写入本机用户目录，安装包与仓库都不包含任何 Key
 **/
@RestController
@RequestMapping("/chaoxing/dashboard/ai")
public class AiConfigController {

    private static final Logger log = LoggerFactory.getLogger(AiConfigController.class);

    @Autowired
    private AiConfigService aiConfigService;

    /** 读取当前配置（Key 脱敏） */
    @GetMapping("/config")
    public R config() {
        return R.ok().put(aiConfigService.view());
    }

    /** 保存配置：apiKey 留空表示沿用已保存的 Key */
    @PostMapping("/config")
    public R save(@RequestBody Map<String, String> body) {
        try {
            aiConfigService.save(body.get("baseUrl"), body.get("apiKey"),
                    body.get("model"), body.get("thinkingType"));
            R r = R.ok().put(aiConfigService.view());
            r.put("msg", "已保存 AI 配置");
            return r;
        } catch (IllegalArgumentException e) {
            return R.error(400, e.getMessage());
        } catch (Exception e) {
            log.error("保存 AI 配置失败", e);
            return R.error(500, "保存失败：" + e.getMessage());
        }
    }

    /** 用当前配置发起一次最小请求，验证 Key 与模型是否可用 */
    @PostMapping("/test")
    public R test() {
        try {
            return R.ok().put(aiConfigService.test());
        } catch (IllegalStateException e) {
            return R.error(400, e.getMessage());
        } catch (Exception e) {
            log.warn("AI 连接测试失败：{}", e.getMessage());
            return R.error(500, "连接测试失败：" + e.getMessage());
        }
    }

    /** 清除已保存的 Key */
    @DeleteMapping("/config")
    public R clear() {
        try {
            aiConfigService.clear();
            R r = R.ok().put(aiConfigService.view());
            r.put("msg", "已清除 AI 配置");
            return r;
        } catch (Exception e) {
            log.error("清除 AI 配置失败", e);
            return R.error(500, "清除失败：" + e.getMessage());
        }
    }
}
