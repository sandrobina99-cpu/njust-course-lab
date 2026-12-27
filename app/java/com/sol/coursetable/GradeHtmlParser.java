package com.sol.coursetable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 从研究生系统「成绩查询」页面的表格里读出成绩列表。
 *
 * 页面结构无法在未登录时确认，所以按表头关键字识别列；
 * 支持学年/学期分列、合并学期列以及跨行或独立分组行。
 */
final class GradeHtmlParser {

    private static final String[] SCORE_KEYS = {"总评成绩", "总成绩", "总评", "成绩", "分数"};
    private static final String[] SCORE_EXCLUDE = {"平时", "期末", "期中", "绩点", "排名", "查询", "录入"};
    private static final String[] CREDIT_KEYS = {"学分"};
    private static final String[] CREDIT_EXCLUDE = {"绩点"};
    private static final String[] GPA_KEYS = {"绩点"};
    private static final String[] TERM_KEYS = {"学期", "学年"};
    private static final String[] TYPE_KEYS = {"课程性质", "课程类别", "性质", "类别", "类型"};
    private static final String[] SUMMARY_KEYS = {
            "合计", "总计", "小计", "汇总", "共计", "总学分", "总成绩",
            "平均分", "平均成绩", "平均学分绩", "平均绩点", "总平均"
    };
    private static final Pattern YEAR_RANGE =
            Pattern.compile("\\d{4}\\s*[-–—－/]\\s*\\d{4}");
    private static final Pattern YEAR_ONLY =
            Pattern.compile("^\\d{4}\\s*年(?:度)?$");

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
            String caption = table.optString("caption", "");
            if (!parseTable(grid, out, looksLikeTerm(caption) ? caption : "") && gradePage) {
                parseLoose(grid, out);
            }
        }
        dedupe(out);
        return out;
    }

    private static boolean parseTable(List<List<String>> grid, List<Grade> out, String groupTerm) {
        int headerRow = HtmlTables.bestHeaderRow(grid, GradeHtmlParser::headerScore);
        if (headerRow < 0) return false;

        List<String> header = grid.get(headerRow);
        int nameCol = HtmlTables.courseNameColumn(header);
        int scoreCol = HtmlTables.columnOf(header, SCORE_KEYS, SCORE_EXCLUDE);
        if (nameCol < 0 || scoreCol < 0) return false;

        int creditCol = HtmlTables.columnOf(header, CREDIT_KEYS, CREDIT_EXCLUDE);
        int gpaCol = HtmlTables.columnOf(header, GPA_KEYS, null);
        int typeCol = HtmlTables.columnOf(header, TYPE_KEYS, null);

        int mergedTermCol = -1;
        int yearCol = -1;
        int termCol = -1;
        for (int c = 0; c < header.size(); c++) {
            String h = header.get(c);
            if (h == null || h.isEmpty()) continue;
            boolean hasYear = h.contains("学年") || h.equals("年度") || h.equals("开课年度");
            boolean hasTerm = h.contains("学期");
            if (hasYear && hasTerm) {
                if (mergedTermCol < 0) mergedTermCol = c;
            } else if (hasYear) {
                if (yearCol < 0) yearCol = c;
            } else if (hasTerm) {
                if (termCol < 0) termCol = c;
            }
        }

        boolean found = false;
        for (int r = 0; r < headerRow; r++) {
            String group = groupTermOf(grid.get(r));
            if (group != null) groupTerm = group;
        }
        for (int r = headerRow + 1; r < grid.size(); r++) {
            List<String> row = grid.get(r);
            if (row == null || row.isEmpty()) continue;
            if (isHeaderRow(row)) continue;

            String group = groupTermOf(row);
            if (group != null) {
                groupTerm = group;
                continue;
            }
            if (isSummaryRow(row, nameCol, scoreCol)) continue;

            String name = HtmlTables.at(grid, r, nameCol);
            if (name.isEmpty() || isHeaderLike(name)) continue;

            String rowTerm = termAt(row, mergedTermCol, yearCol, termCol);
            String term = GradeBook.termInGroup(rowTerm, groupTerm);
            out.add(new Grade(name, term,
                    HtmlTables.at(grid, r, creditCol),
                    HtmlTables.at(grid, r, scoreCol),
                    HtmlTables.at(grid, r, gpaCol),
                    HtmlTables.at(grid, r, typeCol)));
            found = true;
        }
        return found;
    }

    private static String termAt(List<String> row, int mergedCol, int yearCol, int termCol) {
        String merged = cell(row, mergedCol);
        if (GradeBook.isKnownTerm(merged)) return merged;
        String year = yearCol >= 0 ? cell(row, yearCol) : "";
        String term = termCol >= 0 ? cell(row, termCol) : "";
        if (GradeBook.isKnownTerm(term)) return term;
        if (term.isEmpty()) term = merged;
        if (year.isEmpty() && YEAR_RANGE.matcher(merged).matches()) year = merged;
        if (!year.isEmpty() && !term.isEmpty() && !year.equals(term)) {
            // 单列学年为起始年份，春季是该学年的后半段。
            if (year.matches("[0-9]{4}") && term.contains("春")) {
                return year + "-" + (Integer.parseInt(year) + 1) + " " + term;
            }
            return year + " " + term;
        }
        return !year.isEmpty() ? year : term;
    }

    private static String cell(List<String> row, int c) {
        if (row == null || c < 0 || c >= row.size()) return "";
        String s = row.get(c);
        return s == null ? "" : s;
    }

    private static boolean isHeaderRow(List<String> row) {
        if (HtmlTables.courseNameColumn(row) >= 0
                && HtmlTables.columnOf(row, SCORE_KEYS, SCORE_EXCLUDE) >= 0) {
            return true;
        }
        for (String cell : row) {
            if ("课程名称".equals(cell) || "课程名".equals(cell)) return true;
        }
        return false;
    }

    /** 整行只有一个重复的学期文本（colspan 或独立分组行）时返回该文本。 */
    private static String groupTermOf(List<String> row) {
        String only = null;
        for (String cell : row) {
            if (cell == null || cell.isEmpty()) continue;
            if (only == null) {
                only = cell;
            } else if (!only.equals(cell)) {
                return null;
            }
        }
        return only != null && looksLikeTerm(only) ? only : null;
    }

    private static boolean looksLikeTerm(String s) {
        if (GradeBook.isKnownTerm(s)) return true;
        if (YEAR_RANGE.matcher(s).find()) return true;
        boolean hasDigit = false;
        for (int i = 0; i < s.length(); i++) {
            if (Character.isDigit(s.charAt(i))) {
                hasDigit = true;
                break;
            }
        }
        return hasDigit && (s.contains("学年") || s.contains("学期")
                || s.contains("年度") || YEAR_ONLY.matcher(s).matches());
    }

    private static boolean isSummaryRow(List<String> row, int nameCol, int scoreCol) {
        if (isSummaryText(cell(row, nameCol)) || isSummaryText(cell(row, scoreCol))) return true;
        for (String cell : row) {
            if (cell != null && !cell.isEmpty()) return isSummaryText(cell);
        }
        return false;
    }

    private static boolean isSummaryText(String s) {
        if (s == null || s.isEmpty()) return false;
        return s.equals("平均") || HtmlTables.containsAny(s, SUMMARY_KEYS);
    }

    private static boolean hasSummaryCell(List<String> row) {
        if (row == null) return false;
        for (String cell : row) {
            if (isSummaryText(cell)) return true;
        }
        return false;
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
            if (row == null || isHeaderRow(row) || groupTermOf(row) != null
                    || hasSummaryCell(row)) continue;
            for (int c = 0; c < row.size(); c++) {
                String value = row.get(c);
                if (value == null || value.isEmpty()) continue;
                filled[c]++;
                double score = Grade.number(value);
                if (Double.isFinite(score) && score >= 0 && score <= 100) {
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

        String groupTerm = "";
        for (int r = 0; r < grid.size(); r++) {
            List<String> row = grid.get(r);
            if (row == null || isHeaderRow(row)) continue;
            String group = groupTermOf(row);
            if (group != null) {
                groupTerm = group;
                continue;
            }
            if (isSummaryRow(row, nameCol, scoreCol)) continue;
            String name = HtmlTables.at(grid, r, nameCol);
            String score = HtmlTables.at(grid, r, scoreCol);
            if (name.isEmpty() || score.isEmpty() || isHeaderLike(name)) continue;
            out.add(new Grade(name, groupTerm, "", score, "", ""));
        }
    }

    private static boolean isHeaderLike(String s) {
        return HtmlTables.containsAny(s, "课程名称", "成绩", "学分", "绩点", "序号", "合计", "总计", "小计")
                || s.equals("课程") || s.equals("学期") || s.equals("学年");
    }

    private static void dedupe(List<Grade> list) {
        Set<List<String>> seen = new HashSet<>();
        list.removeIf(g -> !seen.add(Arrays.asList(g.name, GradeBook.normalize(g.term), g.score)));
    }
}
