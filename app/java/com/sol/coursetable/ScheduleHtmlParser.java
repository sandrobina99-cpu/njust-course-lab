package com.sol.coursetable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 把研究生系统课表页面（由 NjustImporter 注入 JS 提取出的表格矩阵）转换成课表数据。
 *
 * 主要适配“学期课表信息查询”页面：
 * 表头为 时间 / 节次 / 星期一 ... 星期日，课程所在单元格使用 rowspan 跨节。
 * 同时兼容常见的“课程列表”表格（课程名称 / 教师 / 上课时间 / 地点）。
 */
final class ScheduleHtmlParser {

    private static final int PERIODS = 13;

    private static final int[] PALETTE = {
            0xFF6C5CE7, 0xFF2F7A63, 0xFF3B6FA8, 0xFFB45F8C, 0xFFC08A3E,
            0xFF7A5AA8, 0xFF3F7F8F, 0xFF9A6B3F
    };

    private static final Pattern DAY_PATTERN =
            Pattern.compile("(?:星期|周)([一二三四五六日天])");
    private static final Pattern WEEK_LIST_PATTERN =
            Pattern.compile("([0-9]{1,2}(?:\\s*[-~—至]\\s*[0-9]{1,2})?"
                    + "(?:\\s*[、,，]\\s*[0-9]{1,2}(?:\\s*[-~—至]\\s*[0-9]{1,2})?)*)\\s*周");
    private static final Pattern PERIOD_RANGE_PATTERN =
            Pattern.compile("第?\\s*([0-9]{1,2})\\s*[-~—至]\\s*([0-9]{1,2})\\s*节");
    private static final Pattern PERIOD_SINGLE_PATTERN =
            Pattern.compile("第?\\s*([0-9]{1,2})\\s*节");
    private static final Pattern PERIOD_NUMBER = Pattern.compile("([0-9]{1,2})");
    private static final Pattern WEEK_RANGE =
            Pattern.compile("([0-9]{1,2})\\s*[-~—至]\\s*([0-9]{1,2})");
    private static final Pattern WEEK_SEPARATOR = Pattern.compile("[、,，]");
    private static final Pattern TEACHER_PATTERN =
            Pattern.compile("教师\\s*[:：]\\s*([^,，;；}\\)）]+)");
    private static final Pattern ROOM_PATTERN =
            Pattern.compile("地点\\s*[:：]\\s*([^,，;；}\\)）]+)");
    private static final Pattern CLASS_PATTERN =
            Pattern.compile("([0-9一二三四五六七八九十]{1,3}\\s*班)");
    private static final Pattern UNLABELED_TEACHER =
            Pattern.compile("[{（(]\\s*([\\u4e00-\\u9fa5]{2,4})\\s*[,，]");
    private static final Pattern ROOM_NUMBER =
            Pattern.compile("([A-Za-z]{1,3}\\s*[-－]?\\s*[0-9]{2,4})");
    private static final Pattern ROOM_NAME =
            Pattern.compile("([\\u4e00-\\u9fa5]{1,12}(?:楼|室|馆|中心)[A-Za-z0-9－-]*)");
    private static final Pattern TRAILING_NAME_PUNCTUATION = Pattern.compile("[\\s,，;；:：、]+$");
    private static final Pattern TRAILING_BRACKETS = Pattern.compile("[\\s\\]\\}\\)）］｝]+$");
    private static final String DETAIL_OPEN = "({[（｛［";
    private static final String[] DETAIL_LABELS = {"教师:", "教师：", "地点:", "地点："};
    private static final Pattern TITLE_PATTERN =
            Pattern.compile("(20[0-9]{2}\\s*[-—]\\s*20[0-9]{2}\\s*(?:学年)?\\s*[^\\s，,。；;]{0,12}(?:学期|季学期))");
    private static final Pattern WEEKS_TOTAL_PATTERN =
            Pattern.compile("(?:共|教学周|总周数)\\s*[:：]?\\s*([0-9]{1,2})\\s*周");
    private static final Pattern START_PATTERN =
            Pattern.compile("(20[0-9]{2})\\s*[-年/.]\\s*([0-9]{1,2})\\s*[-月/.]\\s*([0-9]{1,2})");

    private ScheduleHtmlParser() {
    }

    static ScheduleJson.Data parse(JSONObject page, String studentId, int defaultWeeks) {
        ScheduleJson.Data data = new ScheduleJson.Data();
        data.studentId = studentId;
        data.courses = new ArrayList<>();
        data.weeks = defaultWeeks;

        String text = page == null ? "" : page.optString("text", "");
        String title = findTitle(text);
        if (title != null) data.title = title;
        int totalWeeks = findTotalWeeks(text);
        if (totalWeeks > 0) data.weeks = totalWeeks;
        data.start = findStart(text);

        JSONArray tables = page == null ? null : page.optJSONArray("tables");
        if (tables != null) {
            for (int i = 0; i < tables.length(); i++) {
                JSONObject table = tables.optJSONObject(i);
                if (table == null) continue;
                List<List<Cell>> grid = HtmlTables.matrix(table, 20, 10, Cell::new);
                if (grid.size() < 2) continue;
                parseGrid(grid, data.courses, data.weeks);
                parseList(grid, data.courses, data.weeks);
            }
        }

        if (data.courses.isEmpty()) parseTextBody(text, data.courses, data.weeks);

        dedupe(data.courses);

        int maxWeek = 0;
        for (Course c : data.courses) {
            for (int[] r : c.weekRanges()) maxWeek = Math.max(maxWeek, r[1]);
        }
        if (maxWeek > data.weeks) data.weeks = Math.min(30, maxWeek);
        if (data.weeks <= 0) data.weeks = 20;
        return data;
    }

    // ------------------------------------------------------------------ 表格矩阵

    private static final class Cell {
        final String text;
        final int row;
        final int col;
        final int rowspan;
        final int colspan;

        Cell(String text, int row, int col, int rowspan, int colspan) {
            this.text = text.replace('；', ';');
            this.row = row;
            this.col = col;
            this.rowspan = rowspan;
            this.colspan = colspan;
        }
    }

    private static String textAt(List<List<Cell>> grid, int r, int c) {
        Cell cell = HtmlTables.cellAt(grid, r, c);
        return cell == null ? "" : cell.text;
    }

    // ------------------------------------------------------------------ 周课表网格

    private static void parseGrid(List<List<Cell>> grid, List<Course> out, int defaultWeeks) {
        int headerRow = findDayHeaderRow(grid);
        if (headerRow < 0) return;

        Map<Integer, Integer> dayCols = mapDayColumns(grid.get(headerRow));
        if (dayCols.size() < 5) return;

        int firstDayCol = Integer.MAX_VALUE;
        for (int c : dayCols.values()) firstDayCol = Math.min(firstDayCol, c);
        if (firstDayCol <= 0) return;

        int periodCol = -1;
        List<Cell> header = grid.get(headerRow);
        for (int c = 0; c < header.size(); c++) {
            Cell cell = header.get(c);
            if (cell != null && cell.text.contains("节次")) {
                periodCol = c;
                break;
            }
        }
        if (periodCol < 0) periodCol = firstDayCol - 1;

        for (int r = headerRow + 1; r < grid.size(); r++) {
            int period = periodAt(grid, r, periodCol, headerRow);
            if (period < 1 || period > PERIODS) continue;

            for (Map.Entry<Integer, Integer> e : dayCols.entrySet()) {
                int day = e.getKey();
                int col = e.getValue();
                Cell cell = HtmlTables.cellAt(grid, r, col);
                if (cell == null || cell.row != r || cell.col != col || cell.text.isEmpty()) continue;

                int end = Math.min(PERIODS, period + cell.rowspan - 1);
                Course course = toCourse(cell.text, day, period, end, defaultWeeks);
                if (course != null) out.add(course);
            }
        }
    }

    private static int findDayHeaderRow(List<List<Cell>> grid) {
        int bestRow = -1;
        int bestCount = 0;
        for (int r = 0; r < Math.min(grid.size(), 8); r++) {
            int count = 0;
            Set<Integer> seen = new HashSet<>();
            for (Cell cell : grid.get(r)) {
                if (cell == null) continue;
                int day = dayOf(cell.text);
                if (day > 0 && seen.add(day)) count++;
                if (day == 6 && cell.text.contains("日")) {
                    if (seen.add(7)) count++;
                }
            }
            if (count > bestCount) {
                bestCount = count;
                bestRow = r;
            }
        }
        return bestCount >= 5 ? bestRow : -1;
    }

    private static Map<Integer, Integer> mapDayColumns(List<Cell> header) {
        Map<Integer, Integer> map = new HashMap<>();
        for (int c = 0; c < header.size(); c++) {
            Cell cell = header.get(c);
            if (cell == null || cell.col != c) continue;
            String t = cell.text;
            int day = dayOf(t);
            if (day <= 0) continue;
            if (day == 6 && t.contains("日") && cell.colspan >= 2
                    && c + 1 < header.size() && header.get(c + 1) == cell) {
                map.put(6, c);
                map.put(7, c + 1);
            } else {
                map.putIfAbsent(day, c);
            }
        }
        return map;
    }

    private static int periodAt(List<List<Cell>> grid, int r, int periodCol, int headerRow) {
        for (int c = periodCol; c >= 0; c--) {
            String text = textAt(grid, r, c);
            if (text.isEmpty() || text.equals("上午") || text.equals("下午") || text.equals("晚上")) {
                continue;
            }
            Matcher m = PERIOD_NUMBER.matcher(text);
            if (m.find()) {
                int p = parseInt(m.group(1), -1);
                if (p >= 1 && p <= PERIODS) return p;
            }
            break;
        }
        int guess = r - headerRow;
        return Math.max(1, Math.min(PERIODS, guess));
    }

    // ------------------------------------------------------------------ 课程列表表格

    private static void parseList(List<List<Cell>> grid, List<Course> out, int defaultWeeks) {
        int headerRow = findListHeaderRow(grid);
        if (headerRow < 0) return;

        List<Cell> header = grid.get(headerRow);
        int nameCol = -1, teacherCol = -1, timeCol = -1, roomCol = -1;
        int classCol = -1, weeksCol = -1, dayCol = -1, periodCol = -1;

        for (int c = 0; c < header.size(); c++) {
            Cell cell = header.get(c);
            if (cell == null) continue;
            String t = cell.text;
            if (t.isEmpty()) continue;
            if (nameCol < 0 && isCourseNameHeader(t)) nameCol = c;
            if (teacherCol < 0 && (t.contains("教师") || t.contains("任课"))) teacherCol = c;
            if (timeCol < 0 && (t.contains("上课时间") || t.equals("时间") || t.contains("节次"))) timeCol = c;
            if (roomCol < 0 && (t.contains("地点") || t.contains("教室") || t.contains("上课地"))) roomCol = c;
            if (classCol < 0 && (t.contains("班级") || t.contains("教学班"))) classCol = c;
            if (weeksCol < 0 && (t.contains("周次") || t.contains("上课周"))) weeksCol = c;
            if (dayCol < 0 && (t.contains("星期") || t.contains("周几"))) dayCol = c;
            if (periodCol < 0 && (t.contains("节次") || t.contains("节"))) periodCol = c;
        }

        if (nameCol < 0 || (timeCol < 0 && dayCol < 0)) return;

        for (int r = headerRow + 1; r < grid.size(); r++) {
            String name = textAt(grid, r, nameCol);
            if (name.isEmpty() || isHeaderLike(name)) continue;
            String teacher = cleanField(textAt(grid, r, teacherCol));
            String room = cleanField(textAt(grid, r, roomCol));
            String clazz = cleanField(textAt(grid, r, classCol));

            List<TimeGroup> groups = parseTimeGroups(textAt(grid, r, timeCol), defaultWeeks);
            if (groups.isEmpty() && dayCol >= 0) {
                int day = dayOf(textAt(grid, r, dayCol));
                int[] periods = parsePeriods(textAt(grid, r, periodCol >= 0 ? periodCol : timeCol));
                if (day > 0 && periods != null && periods[1] <= PERIODS) {
                    int[][] weeks = parseWeeks(textAt(grid, r, weeksCol), defaultWeeks);
                    groups.add(new TimeGroup(day, periods[0], periods[1], weeks));
                }
            }
            for (TimeGroup g : groups) {
                out.add(buildCourse(name, clazz, teacher, room, g.day, g.start, g.end, g.weeks));
            }
        }
    }

    private static boolean isCourseNameHeader(String t) {
        if (t.contains("课程编号") || t.contains("课程性质") || t.contains("课程类别")) return false;
        return t.contains("课程名称") || t.equals("课程") || t.equals("课程名");
    }

    private static boolean isHeaderLike(String t) {
        return t.contains("课程名称") || t.contains("上课时间") || t.contains("任课教师")
                || t.contains("星期") || t.equals("合计");
    }

    private static int findListHeaderRow(List<List<Cell>> grid) {
        int bestRow = -1;
        int bestScore = 0;
        for (int r = 0; r < Math.min(grid.size(), 8); r++) {
            int score = 0;
            for (Cell cell : grid.get(r)) {
                if (cell == null) continue;
                String t = cell.text;
                if (isCourseNameHeader(t)) score++;
                if (t.contains("教师") || t.contains("任课")) score++;
                if (t.contains("时间") || t.contains("节次")) score++;
                if (t.contains("地点") || t.contains("教室")) score++;
                if (t.contains("周次") || t.contains("星期") || t.contains("班级")) score++;
            }
            if (score > bestScore) {
                bestScore = score;
                bestRow = r;
            }
        }
        return bestScore >= 2 ? bestRow : -1;
    }

    private static final class TimeGroup {
        final int day;
        final int start;
        final int end;
        final int[][] weeks;

        TimeGroup(int day, int start, int end, int[][] weeks) {
            this.day = day;
            this.start = start;
            this.end = end;
            this.weeks = weeks;
        }
    }

    private static List<TimeGroup> parseTimeGroups(String text, int defaultWeeks) {
        List<TimeGroup> out = new ArrayList<>();
        if (text == null || text.isEmpty()) return out;
        String s = normalize(text);

        Matcher dm = DAY_PATTERN.matcher(s);
        List<Integer> starts = new ArrayList<>();
        List<Integer> days = new ArrayList<>();
        while (dm.find()) {
            starts.add(dm.start());
            days.add(dayChar(dm.group(1)));
        }
        if (days.isEmpty()) return out;

        for (int i = 0; i < days.size(); i++) {
            int from = starts.get(i);
            int to = i + 1 < starts.size() ? starts.get(i + 1) : s.length();
            String segment = s.substring(from, to);
            int[][] weeks = parseWeeks(segment, defaultWeeks);

            Matcher pm = PERIOD_RANGE_PATTERN.matcher(segment);
            boolean found = false;
            while (pm.find()) {
                int a = parseInt(pm.group(1), -1);
                int b = parseInt(pm.group(2), a);
                if (Math.min(a, b) >= 1 && Math.max(a, b) <= PERIODS) {
                    out.add(new TimeGroup(days.get(i), Math.min(a, b), Math.max(a, b), weeks));
                    found = true;
                }
            }
            if (!found) {
                Matcher sm = PERIOD_SINGLE_PATTERN.matcher(segment);
                while (sm.find()) {
                    int a = parseInt(sm.group(1), -1);
                    if (a >= 1 && a <= PERIODS) {
                        out.add(new TimeGroup(days.get(i), a, a, weeks));
                    }
                }
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ 单条课程文本

    private static Course toCourse(String text, int day, int start, int end, int defaultWeeks) {
        String s = normalize(text);
        int dayFromText = dayOf(s);
        if (dayFromText > 0) day = dayFromText;

        int[] periods = parsePeriods(s);
        if (periods != null) {
            start = periods[0];
            end = Math.min(PERIODS, periods[1]);
        }
        if (day < 1 || day > 7 || start < 1 || start > PERIODS || end < start) return null;

        int[][] weeks = parseWeeks(s, defaultWeeks);
        String teacher = cleanField(match(s, TEACHER_PATTERN));
        String room = cleanField(match(s, ROOM_PATTERN));
        String clazz = cleanField(match(s, CLASS_PATTERN));

        // 课程名后面的 {周次[教师:..,地点:..]}、(班级) 这类附加信息不并进名字
        String name = s;
        int cut = detailStart(name);
        if (cut > 0) {
            String head = name.substring(0, cut).trim();
            if (!head.isEmpty()) name = head;
        }
        if (!clazz.isEmpty() && name.endsWith(clazz)) {
            name = name.substring(0, name.length() - clazz.length()).trim();
        }
        name = TRAILING_NAME_PUNCTUATION.matcher(name).replaceFirst("").trim();
        if (name.isEmpty() || name.length() > 60) return null;
        if (name.contains("星期") || name.contains("节次") || name.equals("时间")) return null;

        if (teacher.isEmpty()) teacher = cleanField(guessTeacher(s));
        if (room.isEmpty()) room = cleanField(guessRoom(s));

        return buildCourse(name, clazz, teacher, room, day, start, end, weeks);
    }

    private static Course buildCourse(String name, String clazz, String teacher, String room,
                                      int day, int start, int end, int[][] weeks) {
        return new Course(name.trim(), clazz.trim(), teacher.trim(), room.trim(),
                day, start, end, colorFor(name), weeks);
    }

    private static String guessTeacher(String s) {
        // 只在文本里没有“教师:”标签时兜底，避免把课程名当成姓名
        return match(s, UNLABELED_TEACHER);
    }

    private static String guessRoom(String s) {
        Matcher m = ROOM_NUMBER.matcher(s);
        if (m.find()) return m.group(1).replace(" ", "");
        return match(s, ROOM_NAME);
    }

    // ------------------------------------------------------------------ 纯文本兜底

    private static void parseTextBody(String text, List<Course> out, int defaultWeeks) {
        if (text == null || text.isEmpty()) return;
        String[] lines = text.split("\\r?\\n");
        String previous = "";
        for (String raw : lines) {
            String line = normalize(raw);
            if (line.isEmpty()) continue;
            if (line.contains("星期") && line.contains("节") && line.contains("周")) {
                String candidate = line;
                int dayPos = firstDayIndex(line);
                if (dayPos > 1) {
                    candidate = line.substring(0, dayPos);
                } else if (!previous.isEmpty()) {
                    candidate = previous + " " + line;
                }
                Course c = toCourse(candidate, dayOf(line), 1, 1, defaultWeeks);
                if (c != null && c.day >= 1) out.add(c);
            }
            previous = line;
        }
    }

    // ------------------------------------------------------------------ 解析工具

    static int dayOf(String raw) {
        if (raw == null || raw.isEmpty()) return 0;
        String s = normalize(raw);
        Matcher m = DAY_PATTERN.matcher(s);
        if (m.find()) return dayChar(m.group(1));
        String t = s.replace(" ", "");
        if (t.equals("一") || t.equals("二") || t.equals("三") || t.equals("四")
                || t.equals("五") || t.equals("六") || t.equals("日") || t.equals("天")) {
            return dayChar(t);
        }
        return 0;
    }

    private static int dayChar(String c) {
        if (c == null || c.isEmpty()) return 0;
        char ch = c.charAt(0);
        if (ch == '一') return 1;
        if (ch == '二') return 2;
        if (ch == '三') return 3;
        if (ch == '四') return 4;
        if (ch == '五') return 5;
        if (ch == '六') return 6;
        if (ch == '日' || ch == '天') return 7;
        return 0;
    }

    private static int firstDayIndex(String s) {
        Matcher m = DAY_PATTERN.matcher(s);
        return m.find() ? m.start() : -1;
    }

    static int[] parsePeriods(String raw) {
        if (raw == null || raw.isEmpty()) return null;
        String s = normalize(raw);
        Matcher m = PERIOD_RANGE_PATTERN.matcher(s);
        if (m.find()) {
            int a = parseInt(m.group(1), -1);
            int b = parseInt(m.group(2), a);
            if (a >= 1 && b >= 1) {
                return new int[]{Math.min(a, b), Math.max(a, b)};
            }
        }
        m = PERIOD_SINGLE_PATTERN.matcher(s);
        if (m.find()) {
            int a = parseInt(m.group(1), -1);
            if (a >= 1) return new int[]{a, a};
        }
        return null;
    }

    static int[][] parseWeeks(String raw, int defaultWeeks) {
        List<int[]> out = new ArrayList<>();
        if (raw != null && !raw.isEmpty()) {
            Matcher m = WEEK_LIST_PATTERN.matcher(normalize(raw));
            while (m.find()) {
                String list = m.group(1);
                for (String part : WEEK_SEPARATOR.split(list)) {
                    part = part.trim();
                    if (part.isEmpty()) continue;
                    Matcher r = WEEK_RANGE.matcher(part);
                    boolean range = r.find();
                    int a = clampWeek(parseInt(range ? r.group(1) : part, 0));
                    int b = range ? clampWeek(parseInt(r.group(2), a)) : a;
                    out.add(new int[]{Math.min(a, b), Math.max(a, b)});
                }
            }
        }
        if (out.isEmpty()) {
            return new int[][]{{1, Math.max(1, defaultWeeks)}};
        }
        return out.toArray(new int[0][]);
    }

    private static int clampWeek(int week) {
        return Math.max(1, Math.min(30, week));
    }

    private static String match(String s, Pattern p) {
        Matcher m = p.matcher(s);
        if (m.find()) return m.group(1).trim();
        return "";
    }

    /** 附加信息块的起点：课程名后面第一个括号 / 花括号 / 方括号、周次、或者“教师:”“地点:”标签。 */
    private static int detailStart(String s) {
        int cut = -1;
        for (int i = 0; i < s.length(); i++) {
            if (DETAIL_OPEN.indexOf(s.charAt(i)) >= 0) {
                cut = i;
                break;
            }
        }
        Matcher w = WEEK_LIST_PATTERN.matcher(s);
        if (w.find()) cut = cut < 0 ? w.start() : Math.min(cut, w.start());
        for (String label : DETAIL_LABELS) {
            int i = s.indexOf(label);
            if (i > 0) cut = cut < 0 ? i : Math.min(cut, i);
        }
        return cut;
    }

    /** 去掉字段尾部残留的右括号，例如地点里带出来的 “C-303]}”。 */
    private static String cleanField(String s) {
        if (s == null || s.isEmpty()) return "";
        return TRAILING_BRACKETS.matcher(s).replaceFirst("").trim();
    }

    private static String findTitle(String text) {
        if (text == null) return null;
        Matcher m = TITLE_PATTERN.matcher(text.replace('\u00a0', ' '));
        if (m.find()) return m.group(1).replaceAll("\\s+", " ").trim();
        return null;
    }

    private static int findTotalWeeks(String text) {
        if (text == null) return 0;
        Matcher m = WEEKS_TOTAL_PATTERN.matcher(text);
        if (m.find()) return parseInt(m.group(1), 0);
        return 0;
    }

    private static LocalDate findStart(String text) {
        if (text == null) return null;
        int idx = text.indexOf("开学");
        String scope = idx >= 0 ? text.substring(Math.max(0, idx - 40), Math.min(text.length(), idx + 120)) : text;
        Matcher m = START_PATTERN.matcher(scope);
        if (m.find()) {
            try {
                int y = Integer.parseInt(m.group(1));
                int mo = Integer.parseInt(m.group(2));
                int d = Integer.parseInt(m.group(3));
                return LocalDate.of(y, mo, d);
            } catch (DateTimeException ignored) {
                return null;
            }
        }
        return null;
    }

    private static int colorFor(String name) {
        int h = name == null ? 0 : name.hashCode();
        return PALETTE[Math.abs(h) % PALETTE.length];
    }

    private static void dedupe(List<Course> courses) {
        Set<String> seen = new HashSet<>();
        List<Course> keep = new ArrayList<>();
        for (Course c : courses) {
            StringBuilder key = new StringBuilder();
            key.append(c.name).append('|').append(c.day).append('|')
                    .append(c.start).append('-').append(c.end);
            for (int[] r : c.weekRanges()) key.append('|').append(r[0]).append('-').append(r[1]);
            if (seen.add(key.toString())) keep.add(c);
        }
        courses.clear();
        courses.addAll(keep);
    }

    private static String normalize(String s) {
        return HtmlTables.norm(s).replace('；', ';');
    }

    private static int parseInt(String s, int fallback) {
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
