package com.sol.coursetable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** 一门课的成绩，来自研究生系统「成绩查询」页面。 */
public class Grade {

    public final String name;
    public final String term;    // 学期 / 学年
    final String sourceTerm;     // 推断学年时保留原始学期代码
    public final String credit;  // 学分
    public final String score;   // 成绩原文，可能是「优秀」这类文字
    public final String gpa;     // 绩点
    public final String type;    // 课程性质 / 类别

    public Grade(String name, String term, String credit, String score, String gpa, String type) {
        this(name, term, credit, score, gpa, type, "");
    }

    private Grade(String name, String term, String credit, String score, String gpa, String type,
                  String sourceTerm) {
        this.sourceTerm = sourceTerm;
        this.name = name == null ? "" : name.trim();
        this.term = term == null ? "" : term.trim();
        this.credit = credit == null ? "" : credit.trim();
        this.score = score == null ? "" : score.trim();
        this.gpa = gpa == null ? "" : gpa.trim();
        this.type = type == null ? "" : type.trim();
    }

    Grade withTerm(String resolved) {
        return new Grade(name, resolved, credit, score, gpa, type, term);
    }

    /** 数值成绩，无法解析时返回 -1（例如「优秀」「缓考」）。 */
    public double scoreValue() {
        return number(score);
    }

    public double creditValue() {
        double v = number(credit);
        return v < 0 ? 0 : v;
    }

    public double gpaValue() {
        return number(gpa);
    }

    static double number(String s) {
        if (s == null) return -1;
        String t = s.trim().replace(',', '.');
        if (t.isEmpty()) return -1;
        try {
            return Double.parseDouble(t);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    public static String toJson(List<Grade> list) {
        if (list == null) return "[]";
        try {
            JSONArray arr = new JSONArray();
            for (Grade g : list) {
                if (g == null) return "[]";
                JSONObject o = new JSONObject();
                o.put("name", g.name);
                o.put("term", g.term);
                if (!g.sourceTerm.isEmpty()) o.put("sourceTerm", g.sourceTerm);
                o.put("credit", g.credit);
                o.put("score", g.score);
                o.put("gpa", g.gpa);
                o.put("type", g.type);
                arr.put(o);
            }
            return arr.toString();
        } catch (JSONException e) {
            return "[]";
        }
    }

    public static List<Grade> parse(String json) {
        List<Grade> out = new ArrayList<>();
        if (json == null || json.trim().isEmpty()) return out;
        try {
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null || o.isNull("name")) continue;
                String name = o.optString("name", "").trim();
                if (name.isEmpty()) continue;
                out.add(new Grade(name, o.optString("term", ""), o.optString("credit", ""),
                        o.optString("score", ""), o.optString("gpa", ""), o.optString("type", ""),
                        o.optString("sourceTerm", "")));
            }
        } catch (JSONException ignored) {
            // 无法读取本地缓存时返回空列表。
        }
        return out;
    }
}
