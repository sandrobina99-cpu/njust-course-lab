package com.sol.coursetable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 从研究生系统「考试安排」页面的表格里读出考试列表。
 *
 * 页面结构无法在未登录时确认，所以这里按表头关键字识别列，
 * 表头识别不出来时退回到「哪一格带日期、哪一格像课程名」的宽松匹配。
 */
final class ExamHtmlParser {

    private static final String[] TIME_KEYS = {"考试时间", "时间", "日期"};
    private static final String[] ROOM_KEYS = {"考试地点", "考场", "地点", "教室", "校区"};
    private static final String[] SEAT_KEYS = {"座位", "考位"};
    private static final String[] MODE_KEYS = {"考试方式", "方式", "性质", "备注", "说明"};

    private static final Pattern SEAT_IN_TEXT =
            Pattern.compile("(?:座位|考位)\\s*[:：]?\\s*([0-9]{1,3})");
    private static final Pattern ROOM_CODE =
            Pattern.compile(".*[A-Za-z]{1,3}\\s*[-－]?\\s*[0-9]{2,4}.*");
    private static final Pattern NUMERIC = Pattern.compile("[0-9.:：\\-/ ]+");
    private static final Pattern CLOCK = Pattern.compile("[0-9]{1,2}\\s*[:：]\\s*[0-9]{2}");

    private ExamHtmlParser() {
    }

    static List<Exam> parse(JSONObject page) {
        List<Exam> out = new ArrayList<>();
        JSONArray tables = page == null ? null : page.optJSONArray("tables");
        if (tables == null) return out;

        String pageText = page.optString("text", "");
        boolean examPage = pageText.contains("考试") || pageText.contains("考场")
                || pageText.contains("座位");

        for (int i = 0; i < tables.length(); i++) {
            JSONObject table = tables.optJSONObject(i);
            if (table == null) continue;
            List<List<String>> grid = HtmlTables.matrix(table);
            if (grid.size() < 2) continue;
            if (!parseTable(grid, out) && examPage) {
                parseLoose(grid, out);
            }
        }
        dedupe(out);
        return out;
    }

    /** 识别到表头并读出数据时返回 true。 */
    private static boolean parseTable(List<List<String>> grid, List<Exam> out) {
        int headerRow = HtmlTables.bestHeaderRow(grid, ExamHtmlParser::headerScore);
        if (headerRow < 0) return false;

        List<String> header = grid.get(headerRow);
        int nameCol = HtmlTables.courseNameColumn(header);
        int timeCol = HtmlTables.columnOf(header, TIME_KEYS, null);
        int roomCol = HtmlTables.columnOf(header, ROOM_KEYS, null);
        if (nameCol < 0 || (timeCol < 0 && roomCol < 0)) return false;

        int seatCol = HtmlTables.columnOf(header, SEAT_KEYS, null);
        int modeCol = HtmlTables.columnOf(header, MODE_KEYS, null);

        boolean found = false;
        String groupDate = "";
        for (int r = headerRow + 1; r < grid.size(); r++) {
            List<String> row = grid.get(r);
            String name = HtmlTables.at(grid, r, nameCol);
            String time = HtmlTables.at(grid, r, timeCol);
            String room = HtmlTables.at(grid, r, roomCol);

            // 只有日期的分组行：日期写在这一行，课程从下一行开始
            boolean groupRow = dateOnlyRow(row)
                    || (!name.isEmpty() && time.isEmpty() && room.isEmpty()
                        && dateTextOf(name) != null);
            if (groupRow) {
                String g = dateInRow(row);
                if (g != null) groupDate = g;
                continue;
            }
            if (name.isEmpty() || isHeaderLike(name)) continue;
            if (time.isEmpty() && room.isEmpty()) continue;

            String seat = HtmlTables.at(grid, r, seatCol);
            if (seat.isEmpty()) seat = seatIn(room);

            String dateText = dateInRow(row);
            if (dateText == null && !groupDate.isEmpty()) dateText = groupDate;

            LocalDate date = Exam.parseDate(time);
            if (date == null && dateText != null) date = Exam.parseDate(dateText);
            if (date != null && dateText != null && !dateText.isEmpty()
                    && !time.contains(dateText)) {
                time = time.isEmpty() ? dateText : dateText + " " + time;
            }

            out.add(new Exam(name, time, room, seat,
                    HtmlTables.at(grid, r, modeCol), date));
            found = true;
        }
        return found;
    }

    /** 一行里第一个带日期的格子；没有就返回 null。 */
    private static String dateInRow(List<String> row) {
        if (row == null) return null;
        for (String cell : row) {
            String t = dateTextOf(cell);
            if (t != null) return t;
        }
        return null;
    }

    /** 整行只有日期（分组行），不是考试数据行。 */
    private static boolean dateOnlyRow(List<String> row) {
        if (row == null) return false;
        boolean any = false;
        for (String cell : row) {
            if (cell == null || cell.isEmpty()) continue;
            if (dateTextOf(cell) == null) return false;
            any = true;
        }
        return any;
    }

    private static String dateTextOf(String cell) {
        if (cell == null || cell.isEmpty()) return null;
        Matcher m = Exam.FULL_DATE.matcher(cell);
        if (m.find()) return m.group(0).replaceAll("\\s+", "");
        // 只有月日的写法要求带「月」或带钟点，避免把座位号之类的「12-05」当成日期
        if (!cell.contains("月") && !CLOCK.matcher(cell).find()) return null;
        return Exam.parseDate(cell) == null ? null : cell.trim();
    }

    private static int headerScore(List<String> row) {
        int score = 0;
        if (HtmlTables.courseNameColumn(row) >= 0) score += 2;
        if (HtmlTables.columnOf(row, TIME_KEYS, null) >= 0) score += 2;
        if (HtmlTables.columnOf(row, ROOM_KEYS, null) >= 0) score += 2;
        if (HtmlTables.columnOf(row, SEAT_KEYS, null) >= 0) score += 1;
        if (HtmlTables.columnOf(row, MODE_KEYS, null) >= 0) score += 1;
        return score;
    }

    /** 没有可识别表头时：带日期的格子当时间，最长的非数字格子当课程名。 */
    private static void parseLoose(List<List<String>> grid, List<Exam> out) {
        String groupDate = "";
        for (List<String> row : grid) {
            if (dateOnlyRow(row)) {
                String g = dateInRow(row);
                groupDate = g == null ? "" : g;
                continue;
            }

            String dateCell = null;
            String clock = "";
            String name = "";
            String room = "";
            String seat = "";
            for (int c = 0; c < row.size(); c++) {
                String t = row.get(c);
                if (t == null || t.isEmpty()) continue;
                if (dateTextOf(t) != null) {
                    if (dateCell == null) dateCell = t;
                    continue;
                }
                if (CLOCK.matcher(t).find()) {
                    if (clock.isEmpty()) clock = t;
                    continue;
                }
                if (seat.isEmpty()) seat = seatIn(t);
                if (room.isEmpty() && looksLikeRoom(t)) {
                    room = t;
                } else if (t.length() > name.length() && t.length() <= 40
                        && !NUMERIC.matcher(t).matches()) {
                    name = t;
                }
            }
            if (name.isEmpty() || isHeaderLike(name)) continue;

            String time = dateCell != null ? dateCell : groupDate;
            if (!clock.isEmpty() && !time.contains(clock)) {
                time = time.isEmpty() ? clock : time + " " + clock;
            }
            if (time.isEmpty()) continue;

            out.add(new Exam(name, time, room, seat, "", Exam.parseDate(time)));
        }
    }

    private static String seatIn(String text) {
        if (text == null || text.isEmpty()) return "";
        Matcher m = SEAT_IN_TEXT.matcher(text);
        return m.find() ? m.group(1) : "";
    }

    private static boolean looksLikeRoom(String s) {
        return HtmlTables.containsAny(s, "楼", "考场", "教室") || ROOM_CODE.matcher(s).matches();
    }

    private static boolean isHeaderLike(String s) {
        return HtmlTables.containsAny(s, "课程名称", "考试时间", "考试地点", "序号", "合计")
                || s.equals("课程") || s.equals("时间") || s.equals("地点");
    }

    private static void dedupe(List<Exam> list) {
        Set<List<String>> seen = new HashSet<>();
        list.removeIf(e -> !seen.add(Arrays.asList(e.name, e.time, e.room)));
    }
}
