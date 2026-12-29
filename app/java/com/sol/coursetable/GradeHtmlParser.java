package com.sol.coursetable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 从研究生系统「成绩查询」页面的表格里读出成绩列表。
 *
 * 页面结构无法在未登录时确认，所以按表头关键字识别列；
 * 支持学年/学期分列、合并学期列以及跨行或独立分组行。
 */
final class GradeHtmlParser {

    private static final String[] SCORE_KEYS = {"总评成绩", "总成绩", "总评", "成绩", "分数"};
    private static final String[] SCORE_EXCLUDE = {"平时", "期末", "期中", "绩点", "排名", "名次", "排位", "查询", "录入"};
    private static final String[] CREDIT_KEYS = {"学分"};
    private static final String[] CREDIT_EXCLUDE = {"绩点", "排名", "名次", "排位"};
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

    private static final Pattern CLASS_RANK_HEADER = Pattern.compile(
            "(?:教学班级?|课程班级?|班级|班内|班上|班)(?:成绩)?(?:排名|名次|排位)"
            + "|(?:排名|名次|排位)\\((?:教学班|班级|班内)\\)");
    private static final Pattern CLASS_SIZE_HEADER = Pattern.compile(
            "(?:教学班级?|课程班级?|班级|班内|班)(?:总)?人数");
    private static final Pattern INLINE_RANK = Pattern.compile(
            "([0-9]{1,3}(?:[.][0-9]+)?)分?[,;\\[(]?(?:教学班|班级|班内)(?:排名|名次|排位):?(.+?)[\\])]?");
    private static final Pattern RANK_VALUE = Pattern.compile(
            "(?:班级排名:?|班级名次:?)?(并列)?第?([0-9]{1,5})(?:名|位)?"
            + "(?:(?:/共?|,?共|\\(共?)([0-9]{1,5})(?:人|名)?\\)?)?");
    private static final Pattern SIZE_VALUE = Pattern.compile("共?([0-9]{1,5})人?");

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
            if (!parseTable(grid, out, looksLikeTerm(caption) ? caption : "") && gradePage
                    && !hasRankHeader(grid)) {
                parseLoose(grid, out);
            }
        }
        dedupe(out);
        return out;
    }

    private static boolean parseTable(List<List<String>> grid, List<Grade> out, String groupTerm) {
        int headerRow = HtmlTables.bestHeaderRow(grid, GradeHtmlParser::headerScore);
        if (headerRow < 0) return false;

        List<String> header = new ArrayList<>(grid.get(headerRow));
        for (int c = 0; c < header.size(); c++) {
            String label = compact(cell(header, c));
            String sub = compact(HtmlTables.at(grid, headerRow + 1, c));
            if (label.matches("排名|名次|排位") && sub.matches("班级|教学班|专业|年级|学院")) {
                label = sub + label;
            } else if (label.matches("班级|教学班|班级排名|教学班排名") && sub.matches("名次|排名|人数|总人数")) {
                label = "班级" + sub;
            }
            header.set(c, label);
        }
        int nameCol = HtmlTables.courseNameColumn(header);
        int scoreCol = HtmlTables.columnOf(header, SCORE_KEYS, SCORE_EXCLUDE);
        if (nameCol < 0 || scoreCol < 0) return false;

        int creditCol = HtmlTables.columnOf(header, CREDIT_KEYS, CREDIT_EXCLUDE);
        int gpaCol = HtmlTables.columnOf(header, GPA_KEYS, new String[]{"排名", "名次", "排位"});
        int typeCol = HtmlTables.columnOf(header, TYPE_KEYS, null);

        int rankCol = -1, sizeCol = -1, genericRank = -1;
        for (int c = 0; c < header.size(); c++) {
            String h = header.get(c);
            if (CLASS_RANK_HEADER.matcher(h).find() && !HtmlTables.containsAny(h, "专业", "年级", "学院", "百分")) {
                rankCol = c;
            } else if (CLASS_SIZE_HEADER.matcher(h).matches()) {
                sizeCol = c;
            } else if (h.matches("排名|名次|排位")) {
                genericRank = c;
            }
        }
        // 没有明确范围的名次，只有同表提供班级人数时才按班级展示。
        if (rankCol < 0 && sizeCol >= 0) rankCol = genericRank;

        int mergedTermCol = -1;
        int yearCol = -1;
        int termCol = -1;
        for (int c = 0; c < header.size(); c++) {
            String h = header.get(c);
            if (h == null || h.isEmpty() || c == rankCol || c == sizeCol) continue;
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

            String score = HtmlTables.at(grid, r, scoreCol);
            String rank = classRank(cell(row, rankCol), cell(row, sizeCol));
            // 有些页面把带标签的排名附在分数后面。保留原有百分制分数用于统计。
            Matcher inline = INLINE_RANK.matcher(compact(score));
            if (inline.matches()) {
                score = inline.group(1);
                if (rank.isEmpty()) rank = classRank(inline.group(2), cell(row, sizeCol));
            }
            String rowTerm = termAt(row, mergedTermCol, yearCol, termCol);
            String term = GradeBook.termInGroup(rowTerm, groupTerm);
            out.add(new Grade(name, term,
                    HtmlTables.at(grid, r, creditCol),
                    score, HtmlTables.at(grid, r, gpaCol),
                    HtmlTables.at(grid, r, typeCol), rank));
            found = true;
        }
        return found;
    }

    private static String compact(String value) {
        return java.text.Normalizer.normalize(value, java.text.Normalizer.Form.NFKC)
                .replaceAll("\\s+", "");
    }

    private static String classRank(String value, String size) {
        if (value.isEmpty()) return "";
        Matcher rank = RANK_VALUE.matcher(compact(value));
        if (!rank.matches()) return "";
        int position = Integer.parseInt(rank.group(2));
        if (position == 0) return "";
        String total = rank.group(3);
        if (total == null && !size.isEmpty()) {
            Matcher count = SIZE_VALUE.matcher(compact(size));
            if (count.matches()) total = count.group(1);
        }
        String result = (rank.group(1) == null ? "" : "并列") + position;
        if (total == null) return result;
        int count = Integer.parseInt(total);
        return count < position ? "" : result + "/" + count;
    }

    // 排名汇总表中的名次和人数不能被无表头模式当作分数。
    private static boolean hasRankHeader(List<List<String>> grid) {
        for (int i = 0; i < Math.min(8, grid.size()); i++) {
            for (String h : grid.get(i)) {
                if (h != null && HtmlTables.containsAny(compact(h), "排名", "名次", "排位")) return true;
            }
        }
        return false;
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
        Map<List<String>, Grade> seen = new LinkedHashMap<>();
        for (Grade g : list) {
            List<String> key = Arrays.asList(g.name, GradeBook.normalize(g.term), g.score);
            Grade old = seen.get(key);
            if (old == null || (old.classRank.isEmpty() && !g.classRank.isEmpty())) seen.put(key, g);
        }
        list.clear();
        list.addAll(seen.values());
    }
}
