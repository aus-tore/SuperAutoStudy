package com.tihai.domain.chaoxing;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.experimental.Accessors;

import java.time.LocalDateTime;

/**
 * @Description : 章节测验（作业）收集记录，刷课时只收题不交卷
 **/
@Data
@Accessors(chain = true)
@TableName("th_wk_work")
public class SuperStarWork {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 登录账号 */
    private String loginAccount;

    /** 课程名称 */
    private String courseName;

    /** 课程id */
    private String courseId;

    /** 班级id */
    private String clazzId;

    /** cpi */
    private String cpi;

    /** 章节知识点id */
    private String knowledgeId;

    /** 任务点jobid */
    private String jobId;

    /** 作业id */
    private String workId;

    /** enc */
    private String enc;

    /** ktoken */
    private String ktoken;

    /** 章节序号 */
    private Integer chapterIndex;

    /** 小节/测验标题 */
    private String sectionTitle;

    /** 题目数量 */
    private Integer questionCount;

    /** 已作答数量 */
    private Integer answeredCount;

    /** 0-待作答 1-已作答待提交 2-已提交 3-失败 */
    private Integer status;

    /** 错误信息 */
    private String errorMessage;

    /** 提交表单原始字段(JSON) */
    private String formJson;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;
}
