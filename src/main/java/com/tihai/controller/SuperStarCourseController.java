package com.tihai.controller;

import com.tihai.dubbo.pojo.course.Course;
import com.tihai.common.R;
import com.tihai.domain.chaoxing.WkUser;
import com.tihai.dubbo.dto.CourseProgressDTO;
import com.tihai.dubbo.dto.WKUserDTO;
import com.tihai.enums.BizCodeEnum;
import com.tihai.service.superstar.SuperStarLoginService;
import com.tihai.service.superstar.SuperStarUserService;
import com.tihai.utils.CourseUtil;
import com.tihai.utils.Decode;
import ma.glasnost.orika.MapperFacade;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * @Copyright : DuanInnovator
 * @Description : 超星-学习通获取用户课程
 * @Author : DuanInnovator
 * @CreateTime : 2025/3/4
 * @Link : <a href="https://github.com/DuanInnovator/SuperAutotudy">...</a>
 **/
@RestController
@RequestMapping("/chaoxing")
public class SuperStarCourseController {

    @Autowired
    private SuperStarLoginService loginService;
    @Autowired
    private CourseUtil courseUtil;

    @Autowired
    private MapperFacade mapperFacade;

    @Autowired
    private SuperStarUserService userService;


    /**
     * 超星-学习通获取用户课程
     * @param userDTO 用户信息
     * @return 课程列表
     */
    @PostMapping("/course")
    public R getCourseList(@RequestBody WKUserDTO userDTO) throws IOException {
        String cookies = loginService.login(mapperFacade.map(userDTO, WkUser.class),false);
        if(cookies!=null){
            courseUtil.setCookies(cookies);
            courseUtil.setAccount(userDTO.getAccount());
            List<Course> courseList = courseUtil.getCourseList();
            return R.ok().put(courseList);

        }else {
            return R.error(BizCodeEnum.ACCOUNT_OR_PASSWORD_ERROR.getCode(), BizCodeEnum.ACCOUNT_OR_PASSWORD_ERROR.getMsg());
        }

    }


    /**
     * 超星-批量查询课程任务点完成进度
     * @param dto 账号、密码与课程列表
     * @return 每门课程的已完成任务点/总任务点/百分比
     */
    @PostMapping("/course/progress")
    public R getCourseProgress(@RequestBody CourseProgressDTO dto) throws IOException {
        WKUserDTO userDTO = new WKUserDTO();
        userDTO.setAccount(dto.getAccount());
        userDTO.setPassword(dto.getPassword());
        String cookies = loginService.login(mapperFacade.map(userDTO, WkUser.class), false);
        if (cookies == null) {
            return R.error(BizCodeEnum.ACCOUNT_OR_PASSWORD_ERROR.getCode(), BizCodeEnum.ACCOUNT_OR_PASSWORD_ERROR.getMsg());
        }
        courseUtil.setCookies(cookies);
        courseUtil.setAccount(dto.getAccount());

        List<Map<String, Object>> result = dto.getCourses().parallelStream().map(ref -> {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("courseId", ref.getCourseId());
            try {
                String html = courseUtil.getCourseChapterHtml(ref.getCourseId(), ref.getClazzId(), ref.getCpi());
                int[] progress = Decode.decodeCourseProgress(html);
                if (progress == null) {
                    item.put("ok", false);
                    item.put("message", "未获取到任务点进度");
                } else {
                    int finished = progress[0];
                    int total = progress[1];
                    item.put("ok", true);
                    item.put("finished", finished);
                    item.put("total", total);
                    item.put("percent", total > 0 ? Math.round(finished * 1000.0 / total) / 10.0 : 0.0);
                }
            } catch (Exception e) {
                item.put("ok", false);
                item.put("message", "获取失败：" + e.getMessage());
            }
            return item;
        }).collect(Collectors.toList());

        return R.ok().put(result);
    }


    /**
     * 超星-课程大纲（章 → 小节）及每小节任务点完成情况
     * 使用数据库中已保存的登录 Cookie，避免重复登录
     */
    @GetMapping("/course/outline")
    public R getCourseOutline(@RequestParam String account, @RequestParam String courseId) {
        WkUser user = userService.getUserByAccount(account);
        if (user == null || user.getCookies() == null) {
            return R.error(404, "账号未登录，请先查询课程或创建任务");
        }
        try {
            courseUtil.setCookies(user.getCookies());
            courseUtil.setAccount(account);
            Course target = courseUtil.getCourseList().stream()
                    .filter(c -> courseId.equals(c.getCourseId()))
                    .findFirst().orElse(null);
            if (target == null) {
                return R.error(404, "未找到课程：" + courseId);
            }
            String html = courseUtil.getCourseChapterHtml(courseId, target.getClazzId(), target.getCpi());
            return R.ok().put(Decode.decodeCourseOutline(html));
        } catch (Exception e) {
            return R.error(500, "课程大纲获取失败：" + e.getMessage());
        }
    }



}

