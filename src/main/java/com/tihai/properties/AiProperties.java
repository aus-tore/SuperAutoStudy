package com.tihai.properties;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * @Description : 火山方舟（豆包）答题模型配置
 **/
@Data
@Configuration
@ConfigurationProperties(prefix = "ai")
public class AiProperties {

    /** OpenAI 兼容接口地址 */
    private String baseUrl = "https://ark.cn-beijing.volces.com/api/v3";

    /** API Key，留空时只走本地题库与默认答案 */
    private String apiKey;

    /** 模型 ID */
    private String model = "doubao-seed-2-0-mini-260428";

    /** 思考模式：disabled / enabled / auto，留空则不传该参数（非思考模型需留空） */
    private String thinkingType = "disabled";

    /** 单次请求最多题目数 */
    private Integer batchSize = 20;

    /** 请求超时（秒） */
    private Integer timeout = 60;
}
