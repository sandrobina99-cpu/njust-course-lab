package com.sol.coursetable;

import java.util.ArrayList;
import java.util.List;

public class Course {
    public final String name;
    public final String clazz;
    public final String teacher;
    public final String room;
    public final int day;      // 1 = 周一 ... 7 = 周日
    public final int start;    // 起始节次
    public final int end;      // 结束节次
    public final int color;
    private final boolean[] weeks = new boolean[31];

    public Course(String name, String clazz, String teacher, String room,
                  int day, int start, int end, int color, int[][] ranges) {
        this.name = name;
        this.clazz = clazz;
        this.teacher = teacher;
        this.room = room;
        this.day = day;
        this.start = start;
        this.end = end;
        this.color = color;
        if (ranges == null) return;
        for (int[] range : ranges) {
            if (range == null || range.length < 2) continue;
            int first = Math.max(1, range[0]);
            int last = Math.min(weeks.length - 1, range[1]);
            for (int w = first; w <= last; w++) weeks[w] = true;
        }
    }

    public boolean inWeek(int w) {
        return w > 0 && w < weeks.length && weeks[w];
    }

    public List<int[]> weekRanges() {
        List<int[]> out = new ArrayList<>();
        int from = -1;
        for (int w = 1; w < weeks.length; w++) {
            if (weeks[w]) {
                if (from < 0) from = w;
            } else if (from > 0) {
                out.add(new int[]{from, w - 1});
                from = -1;
            }
        }
        if (from > 0) out.add(new int[]{from, weeks.length - 1});
        return out;
    }

    public String weeksText() {
        StringBuilder sb = new StringBuilder();
        for (int[] r : weekRanges()) {
            if (sb.length() > 0) sb.append("、");
            if (r[0] == r[1]) sb.append(r[0]);
            else sb.append(r[0]).append('-').append(r[1]);
        }
        return sb.append("周").toString();
    }

    public String dayText() {
        return "周" + "一二三四五六日".charAt(day - 1);
    }

    public String periodText() {
        return start == end ? (start + "节") : (start + "-" + end + "节");
    }
}
