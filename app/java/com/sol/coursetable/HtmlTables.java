package com.sol.coursetable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 把注入 JS 取回的表格（rows + rowspan/colspan）还原成字符串矩阵，
 * 供课表、考试和成绩解析器共用。
 */
final class HtmlTables {

    private static final Pattern WHITESPACE = Pattern.compile("\\s+");
    private static final String[] NAME_KEYS = {"课程名称", "课程名", "科目名称", "科目", "课程"};
    private static final String[] NAME_EXCLUDE = {"编号", "性质", "类别", "代码", "学分"};

    interface RowScorer {
        int score(List<String> row);
    }

    interface CellFactory<T> {
        T create(String text, int row, int column, int rowSpan, int columnSpan);
    }

    private HtmlTables() {
    }

    static List<List<String>> matrix(JSONObject table) {
        return matrix(table, 60, 20, (text, row, column, rowSpan, columnSpan) -> text);
    }

    static <T> List<List<T>> matrix(JSONObject table, int maxRowSpan, int maxColumnSpan,
                                     CellFactory<T> factory) {
        List<List<T>> grid = new ArrayList<>();
        JSONArray rows = table == null ? null : table.optJSONArray("rows");
        if (rows == null) return grid;
        for (int r = 0; r < rows.length(); r++) grid.add(new ArrayList<>());

        for (int r = 0; r < rows.length(); r++) {
            JSONArray cells = rows.optJSONArray(r);
            if (cells == null) continue;
            List<T> row = grid.get(r);
            int c = 0;
            for (int i = 0; i < cells.length(); i++) {
                JSONObject o = cells.optJSONObject(i);
                if (o == null) continue;
                while (c < row.size() && row.get(c) != null) c++;

                String text = o.isNull("t") ? "" : norm(o.optString("t", ""));
                int rs = clamp(o.optInt("rs", 1), 1, maxRowSpan);
                int cs = clamp(o.optInt("cs", 1), 1, maxColumnSpan);
                T cell = factory.create(text, r, c, rs, cs);

                for (int dr = 0; dr < rs && r + dr < grid.size(); dr++) {
                    List<T> target = grid.get(r + dr);
                    while (target.size() < c + cs) target.add(null);
                    for (int dc = 0; dc < cs; dc++) {
                        if (target.get(c + dc) == null) target.set(c + dc, cell);
                    }
                }
                c += cs;
            }
        }
        return grid;
    }

    static String at(List<List<String>> grid, int r, int c) {
        String s = cellAt(grid, r, c);
        return s == null ? "" : s;
    }

    static <T> T cellAt(List<List<T>> grid, int r, int c) {
        if (grid == null || r < 0 || r >= grid.size() || c < 0) return null;
        List<T> row = grid.get(r);
        return row == null || c >= row.size() ? null : row.get(c);
    }

    /** 表头所在行：取前几行里得分最高的一行，没有匹配时返回 -1。 */
    static int bestHeaderRow(List<List<String>> grid, RowScorer scorer) {
        if (grid == null) return -1;
        int best = -1;
        int bestScore = 0;
        int limit = Math.min(grid.size(), 8);
        for (int r = 0; r < limit; r++) {
            List<String> row = grid.get(r);
            if (row == null) continue;
            int s = scorer.score(row);
            if (s > bestScore) {
                bestScore = s;
                best = r;
            }
        }
        return best;
    }

    static int courseNameColumn(List<String> header) {
        return columnOf(header, NAME_KEYS, NAME_EXCLUDE);
    }

    /** 按 keys 的先后顺序找第一列匹配的列；excludes 命中的表头不算。 */
    static int columnOf(List<String> header, String[] keys, String[] excludes) {
        if (header == null || keys == null) return -1;
        for (String key : keys) {
            if (key == null) continue;
            for (int c = 0; c < header.size(); c++) {
                String t = header.get(c);
                if (t == null || t.isEmpty()) continue;
                if (!t.contains(key)) continue;
                if (excludes != null && containsAny(t, excludes)) continue;
                return c;
            }
        }
        return -1;
    }

    static boolean containsAny(String s, String... keys) {
        if (s == null || s.isEmpty() || keys == null) return false;
        for (String key : keys) {
            if (key != null && s.contains(key)) return true;
        }
        return false;
    }

    static String norm(String s) {
        if (s == null) return "";
        String text = s.replace('\u00a0', ' ')
                .replace('（', '(')
                .replace('）', ')')
                .replace('，', ',')
                .replace('：', ':')
                .replace('　', ' ');
        return WHITESPACE.matcher(text).replaceAll(" ").trim();
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }
}
