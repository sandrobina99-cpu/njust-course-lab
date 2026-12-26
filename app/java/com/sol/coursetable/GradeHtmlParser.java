package com.sol.coursetable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 从研究生系统「成绩查询」页面的表格里读出成绩列表。
 *
 * 页面结构无法在未登录时确认，所以按表头关键字识别列；
 * 表头识别不出来、但表格里确实有一列成绩时，退回到宽松匹配。
 */
final class GradeHtmlParser {

    private static final String[] SCORE_KEYS = {"总评成绩", "总成绩", "总评", "成绩", "分数"};
    private static final String[] SCORE_EXCLUDE = {"平时", "期末", "期中", "绩点", "排名", "查询", "录入"};
    private static final String[] CREDIT_KEYS = {"学分"};
    private static final String[] CREDIT_EXCLUDE = {"绩点"};
    private static final String[] GPA_KEYS = {"绩点"};
    private static final String[] TERM_KEYS = {"学期", "学年"};
    private static final String[] TYPE_KEYS = {"课程性质", "课程类别", "性质", "类别", "类型"};

    private GradeHtmlParser() {
    }

    static List<Grade> parse(JSONObject page) {
        List<Grade> out = new ArrayList<>();
        JSONArray tables = page == null ? null : page.optJSONArray("tables");
        if (tables == null) return out;

        String pageText = page.optString("text", "");
        boolean gradePage = pageText.contains("成绩") || pageText.contains("绩点");

        for (int i = 0; i < tables.length(); i++) {
            JSONObject table = tables.optJSONObject(i);
            if (table == null) continue;
            List<List<String>> grid = HtmlTables.matrix(table);
            if (grid.size() < 2) continue;
            if (!parseTable(grid, out) && gradePage) {
                parseLoose(grid, out);
            }
        }
        dedupe(out);
        return out;
    }

    private static boolean parseTable(List<List<String>> grid, List<Grade> out) {
        int headerRow = HtmlTables.bestHeaderRow(grid, GradeHtmlParser::headerScore);
        if (headerRow < 0) return false;

        List<String> header = grid.get(headerRow);
        int nameCol = HtmlTables.courseNameColumn(header);
        int scoreCol = HtmlTables.columnOf(header, SCORE_KEYS, SCORE_EXCLUDE);
        if (nameCol < 0 || scoreCol < 0) return false;

        int creditCol = HtmlTables.columnOf(header, CREDIT_KEYS, CREDIT_EXCLUDE);
        int gpaCol = HtmlTables.columnOf(header, GPA_KEYS, null);
        int termCol = HtmlTables.columnOf(header, TERM_KEYS, null);
        int typeCol = HtmlTables.columnOf(header, TYPE_KEYS, null);

        boolean found = false;
        for (int r = headerRow + 1; r < grid.size(); r++) {
            String name = HtmlTables.at(grid, r, nameCol);
            if (name.isEmpty() || isHeaderLike(name)) continue;
            out.add(new Grade(name,
                    HtmlTables.at(grid, r, termCol),
                    HtmlTables.at(grid, r, creditCol),
                    HtmlTables.at(grid, r, scoreCol),
                    HtmlTables.at(grid, r, gpaCol),
                    HtmlTables.at(grid, r, typeCol)));
            found = true;
        }
        return found;
    }

    private static int headerScore(List<String> row) {
        int score = 0;
        if (HtmlTables.courseNameColumn(row) >= 0) score += 2;
        if (HtmlTables.columnOf(row, SCORE_KEYS, SCORE_EXCLUDE) >= 0) score += 3;
        if (HtmlTables.columnOf(row, CREDIT_KEYS, CREDIT_EXCLUDE) >= 0) score += 1;
        if (HtmlTables.columnOf(row, GPA_KEYS, null) >= 0) score += 1;
        if (HtmlTables.columnOf(row, TERM_KEYS, null) >= 0) score += 1;
        if (HtmlTables.columnOf(row, TYPE_KEYS, null) >= 0) score += 1;
        return score;
    }

    /** 没有表头时：数值最大的一列当成绩，最像文字的一列当课程名。 */
    private static void parseLoose(List<List<String>> grid, List<Grade> out) {
        int width = 0;
        for (List<String> row : grid) width = Math.max(width, row.size());
        if (width < 2) return;

        int[] filled = new int[width];
        int[] numeric = new int[width];
        int[] text = new int[width];
        double[] sums = new double[width];
        for (List<String> row : grid) {
            for (int c = 0; c < row.size(); c++) {
                String value = row.get(c);
                if (value == null || value.isEmpty()) continue;
                filled[c]++;
                double score = Grade.number(value);
                if (score >= 0 && score <= 100) {
                    numeric[c]++;
                    sums[c] += score;
                } else if (value.length() >= 2) {
                    text[c]++;
                }
            }
        }

        int scoreCol = -1;
        double bestSum = -1;
        for (int c = 0; c < width; c++) {
            if (filled[c] < 2 || numeric[c] < filled[c] * 0.7) continue;
            if (sums[c] > bestSum) {
                bestSum = sums[c];
                scoreCol = c;
            }
        }
        if (scoreCol < 0) return;

        int nameCol = -1;
        int bestText = 0;
        for (int c = 0; c < width; c++) {
            if (c != scoreCol && text[c] > bestText) {
                bestText = text[c];
                nameCol = c;
            }
        }
        if (nameCol < 0) return;

        for (int r = 0; r < grid.size(); r++) {
            String name = HtmlTables.at(grid, r, nameCol);
            String score = HtmlTables.at(grid, r, scoreCol);
            if (name.isEmpty() || score.isEmpty() || isHeaderLike(name)) continue;
            out.add(new Grade(name, "", "", score, "", ""));
        }
    }

    private static boolean isHeaderLike(String s) {
        return HtmlTables.containsAny(s, "课程名称", "成绩", "学分", "绩点", "序号", "合计")
                || s.equals("课程") || s.equals("学期");
    }

    private static void dedupe(List<Grade> list) {
        Set<List<String>> seen = new HashSet<>();
        list.removeIf(g -> !seen.add(Arrays.asList(g.name, g.term, g.score)));
    }
}
