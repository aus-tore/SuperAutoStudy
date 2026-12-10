package com.tihai.domain.chaoxing;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.experimental.Accessors;

import java.time.LocalDateTime;

/**
 * @Description : 章节测验题目
 **/
@Data
@Accessors(chain = true)
@TableName("th_wk_question")
public class SuperStarQuestion {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 所属作业id */
    private Long workId;

    /** 题目id */
    private String qid;

    /** 题型 single/multiple/judgement/completion */
    private String qType;

    /** 题干 */
    private String title;

    /** 选项(换行分隔) */
    private String options;

    /** 答案 */
    private String answer;

    /** 0-未答 1-题库 2-AI 3-默认 */
    private Integer answerSource;

    /** 题干归一化hash */
    private String stemHash;

    /** 题目序号 */
    private Integer seq;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;
}
