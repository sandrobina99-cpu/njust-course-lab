package com.sol.coursetable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 一场考试，来自研究生系统「考试安排」页面。 */
public class Exam {

    static final Pattern FULL_DATE =
            Pattern.compile("(20[0-9]{2})\\s*[-/.年]\\s*([0-9]{1,2})\\s*[-/.月]\\s*([0-9]{1,2})");
    private static final Pattern SHORT_DATE =
            Pattern.compile("(?<![0-9-])([0-9]{1,2})\\s*[-/月]\\s*([0-9]{1,2})\\s*日?(?![0-9-])");
    private static final Pattern SHORT_NUMERIC_DATE =
            Pattern.compile("^\\s*[0-9]{1,2}\\s*[-/]\\s*[0-9]{1,2}(\\s.*)?$");

    public final String name;
    public final String time;   // 页面上的原始时间文本
    public final String room;
    public final String seat;
    public final String mode;   // 考试方式 / 备注
    public final LocalDate date; // 识别不出来时为 null

    public Exam(String name, String time, String room, String seat, String mode, LocalDate date) {
        this.name = name == null ? "" : name.trim();
        this.time = time == null ? "" : time.trim();
        this.room = room == null ? "" : room.trim();
        this.seat = seat == null ? "" : seat.trim();
        this.mode = mode == null ? "" : mode.trim();
        this.date = date;
    }

    /** 从「2026-12-20 08:00-10:00」「12月20日」这类文本里取日期。 */
    public static LocalDate parseDate(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        if (s.isEmpty()) return null;

        Matcher m = FULL_DATE.matcher(s);
        if (m.find()) return safeDate(Integer.parseInt(m.group(1)),
                Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)));

        // 只有月日时按当前学年补年份，避免把「第12-20周」这类文本当成日期
        if (s.contains("月") || SHORT_NUMERIC_DATE.matcher(s).matches()) {
            m = SHORT_DATE.matcher(s);
            if (m.find()) {
                int month = Integer.parseInt(m.group(1));
                int day = Integer.parseInt(m.group(2));
                LocalDate today = LocalDate.now();
                int year = today.getYear();
                LocalDate candidate = safeDate(year, month, day);
                if (candidate != null && candidate.isBefore(today.minusDays(180))) {
                    candidate = safeDate(year + 1, month, day);
                }
                return candidate;
            }
        }
        return null;
    }

    private static LocalDate safeDate(int year, int month, int day) {
        try {
            return LocalDate.of(year, month, day);
        } catch (DateTimeException e) {
            return null;
        }
    }

    public static String toJson(List<Exam> list) {
        if (list == null) return "[]";
        try {
            JSONArray arr = new JSONArray();
            for (Exam e : list) {
                if (e == null) return "[]";
                JSONObject o = new JSONObject();
                o.put("name", e.name);
                o.put("time", e.time);
                o.put("room", e.room);
                o.put("seat", e.seat);
                o.put("mode", e.mode);
                if (e.date != null) o.put("date", e.date.toString());
                arr.put(o);
            }
            return arr.toString();
        } catch (JSONException e) {
            return "[]";
        }
    }

    public static List<Exam> parse(String json) {
        List<Exam> out = new ArrayList<>();
        if (json == null || json.trim().isEmpty()) return out;
        try {
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null || o.isNull("name")) continue;
                String name = o.optString("name", "").trim();
                if (name.isEmpty()) continue;
                LocalDate date = null;
                String ds = o.optString("date", "");
                if (!ds.isEmpty()) {
                    try {
                        date = LocalDate.parse(ds);
                    } catch (DateTimeParseException ignored) {
                        // 保留原始考试时间文本，即使保存的日期无效。
                    }
                }
                out.add(new Exam(name, o.optString("time", ""), o.optString("room", ""),
                        o.optString("seat", ""), o.optString("mode", ""), date));
            }
        } catch (JSONException ignored) {
            // 无法读取本地缓存时返回空列表。
        }
        return out;
    }
}
