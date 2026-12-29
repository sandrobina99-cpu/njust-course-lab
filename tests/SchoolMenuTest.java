package com.sol.coursetable;

import java.util.Arrays;
import java.util.List;
import static com.sol.coursetable.NjustPages.*;

public final class SchoolMenuTest {
    private static Link menu(String name) {
        return new Link(name, "");
    }

    public static void main(String[] args) {
        Link term = menu("学期课表信息查询");
        Link week = menu("本周课表信息查询");
        Link exam = menu("学期考试信息查询");
        Link grade = menu("课程成绩信息查询");
        List<Link> links = Arrays.asList(menu("学期注册信息管理"), menu("个人基本信息管理"),
                menu("培养计划信息查询"), menu("培养计划修改申请"), menu("课程网上选课管理"),
                menu("课程重修申请管理"), menu("考试报名"), menu("成绩复核申请"), week, grade, term, exam);
        List<Link> schedule = candidatesFor(TASK_SCHEDULE, links);
        if (schedule.size() != 4 || schedule.get(0) != term || schedule.get(1) != week
                || !WEEK_URL.equals(schedule.get(2).href) || !LIST_URL.equals(schedule.get(3).href)
                || !candidatesFor(TASK_EXAM, links).equals(Arrays.asList(exam))
                || !candidatesFor(TASK_GRADE, links).equals(Arrays.asList(grade))) {
            throw new AssertionError("菜单匹配错误");
        }
        System.out.println("SchoolMenuTest: 课表、考试、成绩查询及排除无关栏目通过");
    }
}
