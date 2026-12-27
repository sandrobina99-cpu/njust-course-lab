package com.sol.coursetable;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 按学期归并成绩并计算加权均分、普通均分与累计统计。 */
public final class GradeBook {

    private static final String EN_DASH = "\u2013";
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");
    private static final Pattern RANGE_TERM = Pattern.compile(
            "^(\\d{4})\\s*[-/]\\s*(\\d{4})\\s*(?:学年度?)?\\s*(?:[-/]\\s*)?(.*)$");
    private static final Pattern COMPACT_TERM = Pattern.compile("^(\\d{4})0?([12])$");
    private static final Pattern SINGLE_TERM = Pattern.compile(
            "^(\\d{4})\\s*(?:年\\s*)?(?:[-/]\\s*)?"
                    + "(第?(?:一|0?1)(?:学期)?|第?(?:二|0?2)(?:学期)?|上(?:学期)?|下(?:学期)?"
                    + "|秋(?:季)?(?:学期)?|春(?:季)?(?:学期)?)$");

    public final String currentTerm;
    public final List<String> terms;
    public final Stats overall;

    private final Map<String, List<Grade>> byTerm;
    private final Map<String, Stats> statsByTerm;

    public GradeBook(List<Grade> grades, LocalDate today) {
        LocalDate date = today == null ? LocalDate.now() : today;
        currentTerm = currentTerm(date);

        Map<String, List<Grade>> groups = new LinkedHashMap<>();
        groups.put(currentTerm, new ArrayList<>());
        if (grades != null) {
            for (Grade g : grades) {
                if (g == null) continue;
                String key = normalize(g.term);
                List<Grade> list = groups.get(key);
                if (list == null) {
                    list = new ArrayList<>();
                    groups.put(key, list);
                }
                list.add(g);
            }
        }

        List<String> keys = new ArrayList<>(groups.keySet());
        Map<String, Integer> order = new HashMap<>();
        for (int i = 0; i < keys.size(); i++) order.put(keys.get(i), i);
        keys.sort((a, b) -> compareTerms(a, b, order));
        terms = Collections.unmodifiableList(keys);

        Map<String, List<Grade>> frozen = new HashMap<>();
        Map<String, Stats> stats = new HashMap<>();
        List<Grade> all = new ArrayList<>();
        for (String key : keys) {
            List<Grade> list = groups.get(key);
            frozen.put(key, Collections.unmodifiableList(new ArrayList<>(list)));
            stats.put(key, compute(list));
            all.addAll(list);
        }
        byTerm = frozen;
        statsByTerm = stats;
        overall = compute(all);
    }

    /** 学校可能只返回选定学期。按学期替换快照，避免重复计入已更正的成绩。 */
    static List<Grade> merge(List<Grade> previous, List<Grade> incoming) {
        java.util.Set<String> refreshed = new java.util.HashSet<>();
        for (Grade g : incoming) refreshed.add(normalize(g.term));
        List<Grade> combined = new ArrayList<>(incoming);
        for (Grade g : previous) {
            String key = normalize(g.term);
            if (refreshed.contains(key)) continue;
            // 旧版只存学年，补读到完整的学期后避免将同一门课计入两次。
            if (!isKnownTerm(key) && incoming.stream().anyMatch(n -> n.name.equals(g.name))) continue;
            combined.add(g);
        }
        return combined;
    }

    public List<Grade> courses(String term) {
        if (term == null) return Collections.emptyList();
        List<Grade> list = byTerm.get(normalize(term));
        return list == null ? Collections.emptyList() : list;
    }

    public Stats stats(String term) {
        if (term == null) return Stats.EMPTY;
        Stats s = statsByTerm.get(normalize(term));
        return s == null ? Stats.EMPTY : s;
    }

    public static String normalize(String raw) {
        Term term = parseTerm(raw);
        return term == null ? clean(raw) : term.canonical();
    }

    static boolean isKnownTerm(String raw) {
        return parseTerm(raw) != null;
    }

    static String currentTerm(LocalDate today) {
        int month = today.getMonthValue();
        int year = today.getYear();
        if (month >= 2 && month <= 7) {
            return new Term(year - 1, true).canonical();
        }
        return new Term(month == 1 ? year - 1 : year, false).canonical();
    }

    private static int compareTerms(String a, String b, Map<String, Integer> order) {
        Term ta = parseTerm(a);
        Term tb = parseTerm(b);
        if (ta != null && tb != null) {
            int c = Integer.compare(tb.rank(), ta.rank());
            return c != 0 ? c : Integer.compare(order.get(a), order.get(b));
        }
        if (ta != null) return -1;
        if (tb != null) return 1;
        return Integer.compare(order.get(a), order.get(b));
    }

    private static Stats compute(List<Grade> list) {
        double sum = 0;
        double weightedSum = 0;
        double creditSum = 0;
        int count = 0;
        for (Grade g : list) {
            if (g == null) continue;
            double score = g.scoreValue();
            if (!Double.isFinite(score) || score < 0 || score > 100) continue;
            count++;
            sum += score;
            double credit = g.creditValue();
            if (Double.isFinite(credit) && credit > 0) {
                creditSum += credit;
                weightedSum += score * credit;
            }
        }
        double average = count > 0 ? sum / count : Double.NaN;
        double weighted = creditSum > 0 ? weightedSum / creditSum : Double.NaN;
        return new Stats(weighted, average, creditSum, count);
    }

    private static Term parseTerm(String raw) {
        String s = clean(raw);
        if (s.isEmpty() || s.length() > 80) return null;
        String d = normalizeDashes(s).replaceFirst("^(?:学年学期|开课学期|学期)[:：] *", "")
                .replaceFirst(" *(?:课程)?成绩(?:查询|单|表)?$", "").trim();

        Matcher m = RANGE_TERM.matcher(d);
        if (m.matches()) {
            int start = Integer.parseInt(m.group(1));
            int end = Integer.parseInt(m.group(2));
            if (end != start + 1) return null;
            Boolean spring = seasonOf(m.group(3));
            return spring == null ? null : new Term(start, spring);
        }

        m = COMPACT_TERM.matcher(d);
        if (m.matches()) {
            int year = Integer.parseInt(m.group(1));
            return new Term(year, "2".equals(m.group(2)));
        }

        m = SINGLE_TERM.matcher(d);
        if (m.matches()) {
            int year = Integer.parseInt(m.group(1));
            Boolean spring = seasonOf(m.group(2));
            if (spring == null) return null;
            // “2027春”使用自然年，“2026-2”是 2026 学年的第二学期。
            return new Term(spring && m.group(2).startsWith("春") ? year - 1 : year, spring);
        }
        return null;
    }

    private static Boolean seasonOf(String raw) {
        if (raw == null) return null;
        String t = WHITESPACE.matcher(raw).replaceAll("");
        if ((t.startsWith("(") && t.endsWith(")")) || (t.startsWith("（") && t.endsWith("）"))) {
            t = t.substring(1, t.length() - 1);
        }
        if (t.isEmpty()) return null;
        if (t.matches("^(?:第?(?:一|0?1)(?:学期)?|上(?:学期)?|秋(?:季)?(?:学期)?)$")) {
            return Boolean.FALSE;
        }
        if (t.matches("^(?:第?(?:二|0?2)(?:学期)?|下(?:学期)?|春(?:季)?(?:学期)?)$")) {
            return Boolean.TRUE;
        }
        return null;
    }

    private static String normalizeDashes(String s) {
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\u2013' || c == '\u2014' || c == '\u2012' || c == '\u2212'
                    || c == '\uFF0D' || c == '\uFF5E' || c == '~' || c == '至') {
                b.append('-');
            } else {
                b.append(c);
            }
        }
        return b.toString();
    }

    private static String clean(String raw) {
        if (raw == null) return "";
        String s = raw.replace('\u00a0', ' ').replace('\u3000', ' ');
        return WHITESPACE.matcher(s).replaceAll(" ").trim();
    }

    private static final class Term {
        final int start;
        final boolean spring;

        Term(int start, boolean spring) {
            this.start = start;
            this.spring = spring;
        }

        int rank() {
            return start * 2 + (spring ? 1 : 0);
        }

        String canonical() {
            return start + EN_DASH + (start + 1) + (spring ? " 春季学期" : " 秋季学期");
        }
    }

    public static final class Stats {
        static final Stats EMPTY = new Stats(Double.NaN, Double.NaN, 0, 0);

        public final double weighted;
        public final double average;
        public final double credits;
        public final int count;

        public Stats(double weighted, double average, double credits, int count) {
            this.weighted = weighted;
            this.average = average;
            this.credits = credits;
            this.count = count;
        }
    }
}
