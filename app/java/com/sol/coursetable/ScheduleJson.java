package com.sol.coursetable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * 课表数据的 JSON 导入 / 导出。
 *
 * 格式示例：
 * {
 *   "title": "2026-2027秋学期",
 *   "studentId": "",
 *   "start": "2026-08-24",
 *   "weeks": 20,
 *   "courses": [
 *     {"name":"高等数学","class":"示例班","teacher":"陈老师","room":"A-101",
 *      "day":1,"start":1,"end":3,"color":"#6C5CE7","weeks":[[4,6],[8,13]]}
 *   ]
 * }
 *
 * weeks 也支持字符串写法："4-6,8-13"。
 */
public final class ScheduleJson {

    public static final class Data {
        public String title;
        public String studentId;
        public LocalDate start;
        public int weeks;
        public List<Course> courses;
    }

    private ScheduleJson() {
    }

    public static String export(Prefs prefs, List<Course> list) {
        Data d = new Data();
        d.title = prefs.title();
        d.studentId = prefs.studentId();
        d.start = LocalDate.ofEpochDay(prefs.startEpochDay());
        d.weeks = prefs.totalWeeks();
        d.courses = list;
        return toJson(d, prefs);
    }

    /** 把导入结果直接转成预览 JSON；缺失字段回退到当前设置。 */
    public static String toJson(Data d, Prefs prefs) {
        try {
            JSONObject root = new JSONObject();
            String title = d.title != null && !d.title.isEmpty() ? d.title : prefs.title();
            String studentId = d.studentId != null && !d.studentId.isEmpty()
                    ? d.studentId : prefs.studentId();
            LocalDate start = d.start != null
                    ? d.start : LocalDate.ofEpochDay(prefs.startEpochDay());
            int totalWeeks = d.weeks > 0 ? d.weeks : prefs.totalWeeks();

            root.put("title", title);
            if (!studentId.isEmpty()) root.put("studentId", studentId);
            root.put("start", start.toString());
            root.put("weeks", totalWeeks);

            JSONArray courses = new JSONArray();
            for (Course c : d.courses) {
                JSONObject o = new JSONObject();
                o.put("name", c.name);
                o.put("class", c.clazz);
                o.put("teacher", c.teacher);
                o.put("room", c.room);
                o.put("day", c.day);
                o.put("start", c.start);
                o.put("end", c.end);
                o.put("color", String.format("#%06X", c.color & 0xFFFFFF));

                JSONArray weekArray = new JSONArray();
                for (int[] r : c.weekRanges()) {
                    JSONArray pair = new JSONArray();
                    pair.put(r[0]);
                    pair.put(r[1]);
                    weekArray.put(pair);
                }
                o.put("weeks", weekArray);
                courses.put(o);
            }
            root.put("courses", courses);
            return root.toString(2);
        } catch (JSONException e) {
            throw new IllegalStateException("导出课表失败", e);
        }
    }

    public static Data parse(String json) throws JSONException {
        if (json == null || json.trim().isEmpty()) {
            throw new JSONException("内容为空");
        }
        JSONObject root = new JSONObject(json);

        Data d = new Data();
        d.title = root.isNull("title") ? null : trimToNull(root.optString("title", null));
        d.studentId = root.isNull("studentId") ? null : trimToNull(root.optString("studentId", null));
        if (!root.isNull("weeks")) {
            int w = root.optInt("weeks", 0);
            if (w > 0) d.weeks = Math.min(30, w);
        }
        if (!root.isNull("start")) {
            try {
                d.start = LocalDate.parse(root.getString("start").trim());
            } catch (Exception e) {
                throw new JSONException("start 日期格式应为 2026-08-24");
            }
        }

        JSONArray arr = root.optJSONArray("courses");
        if (arr == null) throw new JSONException("缺少 courses 数组");

        d.courses = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) throw new JSONException("第 " + (i + 1) + " 项不是对象");

            String name = trimToNull(o.optString("name", null));
            if (name == null) throw new JSONException("第 " + (i + 1) + " 门课程缺少 name");

            int day = o.optInt("day", 0);
            if (day < 1 || day > 7) {
                throw new JSONException("「" + name + "」的 day 应为 1-7（周一至周日）");
            }
            int start = o.optInt("start", 0);
            int end = o.optInt("end", start);
            if (start < 1 || start > TimetableGrid.PERIOD_TIME.length
                    || end < 1 || end > TimetableGrid.PERIOD_TIME.length) {
                throw new JSONException("「" + name + "」的节次应为 1-"
                        + TimetableGrid.PERIOD_TIME.length);
            }
            if (start > end) {
                int t = start;
                start = end;
                end = t;
            }

            d.courses.add(new Course(
                    name,
                    fallback(o.optString("class", null)),
                    fallback(o.optString("teacher", null)),
                    fallback(o.optString("room", null)),
                    day, start, end,
                    parseColor(o.optString("color", "#6C5CE7")),
                    parseWeeks(o.opt("weeks"))));
        }

        if (d.courses.isEmpty()) throw new JSONException("courses 不能为空");
        return d;
    }

    private static int[][] parseWeeks(Object value) throws JSONException {
        if (value == null || value == JSONObject.NULL) {
            return new int[][]{{1, 30}};
        }
        List<int[]> out = new ArrayList<>();

        if (value instanceof String) {
            String s = ((String) value).trim();
            if (s.isEmpty()) return new int[][]{{1, 30}};
            for (String part : s.split("[,，、\\s]+")) {
                if (part.isEmpty()) continue;
                int dash = part.indexOf('-');
                if (dash > 0) {
                    int a = parseInt(part.substring(0, dash));
                    int b = parseInt(part.substring(dash + 1));
                    out.add(new int[]{Math.min(a, b), Math.max(a, b)});
                } else {
                    int a = parseInt(part);
                    out.add(new int[]{a, a});
                }
            }
        } else if (value instanceof JSONArray) {
            JSONArray arr = (JSONArray) value;
            for (int i = 0; i < arr.length(); i++) {
                Object item = arr.opt(i);
                if (item instanceof JSONArray) {
                    JSONArray pair = (JSONArray) item;
                    if (pair.length() < 1) continue;
                    int a = pair.optInt(0, 0);
                    int b = pair.length() > 1 ? pair.optInt(1, a) : a;
                    out.add(new int[]{Math.min(a, b), Math.max(a, b)});
                } else if (item instanceof Number) {
                    int a = ((Number) item).intValue();
                    out.add(new int[]{a, a});
                }
            }
        } else {
            throw new JSONException("weeks 应为数组或 \"4-6,8-13\" 字符串");
        }

        if (out.isEmpty()) return new int[][]{{1, 30}};
        return out.toArray(new int[0][]);
    }

    private static int parseInt(String s) throws JSONException {
        try {
            return Integer.parseInt(s.trim());
        } catch (Exception e) {
            throw new JSONException("无法识别的周次：" + s);
        }
    }

    private static int parseColor(String value) {
        if (value == null) return 0xFF6C5CE7;
        String s = value.trim();
        if (s.startsWith("#")) s = s.substring(1);
        if (s.length() == 3) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 3; i++) sb.append(s.charAt(i)).append(s.charAt(i));
            s = sb.toString();
        }
        try {
            long v = Long.parseLong(s, 16);
            return (int) (0xFF000000L | (v & 0xFFFFFF));
        } catch (Exception e) {
            return 0xFF6C5CE7;
        }
    }

    private static String trimToNull(String s) {
        if (s == null) return null;
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }

    private static String fallback(String s) {
        String t = trimToNull(s);
        return t == null ? "" : t;
    }
}
