package com.sol.coursetable;

import java.util.ArrayList;
import java.util.List;

/** 新安装时展示的虚构示例。首次同步成功后由学校数据替换。 */
public class CourseData {
    public static List<Course> create() {
        List<Course> list = new ArrayList<>();
        int[][] term = {{1, 20}};
        list.add(new Course("高等数学", "示例班", "陈老师", "A-101",
                1, 1, 3, 0xFF6C5CE7, term));
        list.add(new Course("学术英语", "示例班", "林老师", "B-202",
                2, 6, 7, 0xFF2F7A63, term));
        list.add(new Course("计算机基础", "示例班", "周老师", "C-303",
                3, 3, 5, 0xFF3B6FA8, term));
        list.add(new Course("科技写作", "示例班", "吴老师", "A-102",
                4, 9, 10, 0xFFB45F8C, term));
        list.add(new Course("专题研讨", "示例班", "陈老师", "A-101",
                5, 11, 13, 0xFF7A5AA8, term));
        return list;
    }
}
