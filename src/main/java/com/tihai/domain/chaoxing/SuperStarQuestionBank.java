package com.tihai.domain.chaoxing;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.experimental.Accessors;

import java.time.LocalDateTime;

/**
 * @Description : 本地题库（题干归一化 hash 匹配，AI 答案回写）
 **/
@Data
@Accessors(chain = true)
@TableName("th_wk_question_bank")
public class SuperStarQuestionBank {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 题干归一化hash */
    private String stemHash;

    /** 题型 */
    private String qType;

    /** 题干 */
    private String title;

    /** 选项 */
    private String options;

    /** 答案 */
    private String answer;

    /** 命中次数 */
    private Integer hitCount;

    /** 来源 ai/manual */
    private String source;

    private LocalDateTime updateTime;
}
