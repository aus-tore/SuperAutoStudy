package com.tihai.dubbo.dto;

import lombok.Data;

import java.io.Serializable;
import java.util.List;

/**
 * @Description : 课程任务点进度查询请求
 **/
@Data
public class CourseProgressDTO implements Serializable {

    /**
     * 账号
     */
    private String account;

    /**
     * 密码
     */
    private String password;

    /**
     * 待查询的课程列表
     */
    private List<CourseRef> courses;

    @Data
    public static class CourseRef implements Serializable {

        /**
         * 课程id
         */
        private String courseId;

        /**
         * 班级id
         */
        private String clazzId;

        /**
         * 课程点id
         */
        private String cpi;
    }
}
