package com.sol.coursetable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/** GradeBook 与 GradeHtmlParser 离线单测：只依赖 org.json，不访问网络。 */
public final class GradeBookTest {

    private static final String AUTUMN_26 = "2026\u20132027 秋季学期";
    private static final String SPRING_26 = "2026\u20132027 春季学期";
    private static final String SPRING_25 = "2025\u20132026 春季学期";
    private static final String AUTUMN_25 = "2025\u20132026 秋季学期";

    private static int passed;

    public static void main(String[] args) throws Exception {
        parsesCourseRanks();
        resolvesSemesterCodes();
        normalizesTermAliasesAndKeepsUnknown();
        derivesCurrentTermFromDate();
        assertEquals(AUTUMN_26, GradeBook.normalize("2026-2027-01"), "前导零");
        assertEquals(SPRING_26, GradeBook.normalize("202602"), "学年和学期代码");
        assertEquals(SPRING_26, GradeBook.normalize("学期：2026-2027(2)"), "带标签的学期");
        JSONArray rows = new JSONArray().put(row("课程名称", "学分", "成绩")).put(row("示例课", "2", "98"));
        JSONObject caption = table(rows).put("caption", "2026-2027学年秋季学期成绩单");
        List<Grade> fromCaption = GradeHtmlParser.parse(new JSONObject().put("tables", new JSONArray().put(caption)));
        assertEquals(AUTUMN_26, GradeBook.normalize(fromCaption.get(0).term), "表格标题");
        JSONArray split = new JSONArray().put(row("课程名称", "学年", "学期", "成绩"))
                .put(row("示例课", "2026", "春季", "88"));
        JSONObject page = new JSONObject().put("tables", new JSONArray().put(table(split)));
        assertEquals(SPRING_26, GradeBook.normalize(GradeHtmlParser.parse(page).get(0).term), "学年与春季分列");
        assertEquals(SPRING_26, GradeBook.normalize("2026-2"), "学年简写");
        Grade old = new Grade("旧学期", "2025-2026-2", "3", "80", "", "");
        Grade prior = new Grade("新课", "2026年秋", "1", "70", "", "");
        Grade corrected = new Grade("新课", "2026-2027-1", "1", "100", "", "");
        List<Grade> merged = GradeBook.merge(Arrays.asList(old, prior), Collections.singletonList(corrected));
        assertEquals(Arrays.asList(corrected, old), merged, "仅替换返回的学期");
        assertEquals(85.0, new GradeBook(merged, LocalDate.now()).overall.weighted, "累计按学分重新计算");
        assertEquals(merged, GradeBook.merge(merged, Collections.singletonList(corrected)), "重复同步不重复计入");
        ordersTermsAndComputesStats();
        handlesMissingCreditAndNoAverage();
        parsesSeparatedMergedAndGroupedTables();
        parsesLooseTableWithGroupAndSummary();
        keepsJsonRoundTripCompatible();
        System.out.println("GradeBookTest: " + passed + " 项断言全部通过");
    }

    private static List<Grade> parseGrades(JSONArray... tables) {
        JSONArray all = new JSONArray();
        for (JSONArray rows : tables) all.put(table(rows));
        return GradeHtmlParser.parse(new JSONObject().put("text", "成绩查询").put("tables", all));
    }

    private static void parsesCourseRanks() {
        JSONArray rows = new JSONArray().put(row("课程名称", "学期", "学分", "班级成绩排名", "成绩", "专业排名", "班级人数"))
                .put(row("示例甲", "1", "3", "第 3 名", "98", "30", "42人"))
                .put(row("示例乙", "1", "1", "并列第１名", "97", "7", ""))
                .put(row("示例丙", "2", "2", "２ ／ ３０", "良好", "9", ""))
                .put(row("示例丁", "2", "1", "待公布", "", "5", "52"));
        List<Grade> grades = parseGrades(rows);
        assertEquals(4, grades.size(), "班级排名解析数量");
        assertEquals("98", grades.get(0).score, "成绩排名不能代替成绩");
        LocalDate date = LocalDate.of(2026, 12, 25);
        List<Grade> saved = Grade.parse(Grade.toJson(GradeBook.resolveTerms(grades, empty(), date)));
        GradeBook book = new GradeBook(saved, date);
        assertEquals("班级排名 3/42", book.courses(AUTUMN_26).get(0).rankLabel(), "名次与人数分列，持久化后可展示");
        assertEquals("班级并列第 1 名", saved.get(1).rankLabel(), "并列名次");
        assertEquals("2/30", book.courses(SPRING_25).get(0).classRank, "学期分离、全角数字");
        assertEquals("", saved.get(3).rankLabel(), "未公布不显示");
        assertClose(97.75, book.overall.weighted, "排名不参与加权");
        assertClose(97.50, book.overall.average, "排名不参与平均");
        for (String invalid : Arrays.asList("", "-", "—", "0", "0/32", "37/36", "12%", "未排名", "无")) {
            JSONArray bad = new JSONArray().put(row("课程名称", "成绩", "班级排名")).put(row("示例", "85", invalid));
            assertEquals("", parseGrades(bad).get(0).rankLabel(), "忽略缺失或无效排名 " + invalid);
        }
        JSONArray doubleHeader = new JSONArray()
                .put(new JSONArray().put(cell("课程名称", 2, 1)).put(cell("成绩", 2, 1)).put(cell("排名", 1, 2)))
                .put(row("班级", "年级")).put(row("示例", "86", "3", "20"));
        assertEquals("班级第 3 名", parseGrades(doubleHeader).get(0).rankLabel(), "双层表头区分班级与年级");
        JSONArray inScore = new JSONArray().put(row("课程名称", "总评成绩")).put(row("示例", "86.5（班级排名：6/39）"));
        Grade inline = parseGrades(inScore).get(0);
        assertEquals("6/39", inline.classRank, "带标签的同格排名");
        assertClose(86.5, inline.scoreValue(), "同格排名保留原成绩");
        JSONArray ranks = new JSONArray().put(row("课程名称", "班级成绩名次", "班级人数"))
                .put(row("示例", "5", "42")).put(row("示例二", "8", "48"));
        assertEquals(0, parseGrades(ranks).size(), "只有排名不能当作成绩");
        JSONArray old = new JSONArray().put(row("课程名称", "成绩", "年级排名", "专业名次"))
                .put(row("示例", "85", "3", "1"));
        assertEquals("", parseGrades(old).get(0).classRank, "忽略年级和专业排名");
        JSONArray more = new JSONArray().put(row("课程名称", "成绩", "教学班名次"))
                .put(row("示例", "85", "第4名（共35人）"));
        List<Grade> merged = parseGrades(old, more);
        assertEquals(1, merged.size(), "同一门课不能重复统计");
        assertEquals("4/35", merged.get(0).classRank, "保留带名次的同一门课");
        assertEquals("", Grade.parse("[{\"name\":\"示例\",\"score\":\"85\"}]").get(0).rankLabel(), "旧缓存");
    }

    private static void resolvesSemesterCodes() throws Exception {
        LocalDate fall = LocalDate.of(2026, 12, 27);
        LocalDate nextFall = fall.plusYears(1);
        JSONArray rows = new JSONArray().put(row("课程名称", "学期", "学分", "成绩"))
                .put(row("示例课", "1", "2", "86"));
        JSONObject table = table(rows);
        JSONObject page = new JSONObject().put("tables", new JSONArray().put(table));
        List<Grade> raw = GradeHtmlParser.parse(page);
        GradeBook book = new GradeBook(Grade.parse(Grade.toJson(raw)), fall);
        assertEquals(Collections.singletonList(AUTUMN_26), book.terms, "不会额外显示代码 1");
        assertClose(86, book.stats(book.currentTerm).weighted, "第一学期计入本学期加权");
        assertClose(86, book.stats(book.currentTerm).average, "第一学期计入本学期平均");
        assertClose(2, book.overall.credits, "累计统计仅计一次");
        List<Grade> saved = Grade.parse(Grade.toJson(GradeBook.resolveTerms(raw, empty(), fall)));
        assertEquals("1", saved.get(0).sourceTerm, "保留原始学期代码");
        assertEquals(AUTUMN_26, saved.get(0).term, "缓存持久化学年");
        assertEquals(0, new GradeBook(saved, nextFall).stats(GradeBook.currentTerm(nextFall)).count, "旧课不漂移");
        List<Grade> repeated = GradeBook.resolveTerms(raw, saved, nextFall);
        assertEquals(AUTUMN_26, repeated.get(0).term, "跨年重读已知成绩");
        assertEquals(1, GradeBook.merge(saved, repeated).size(), "重读不重复");
        Grade full = new Grade("示例课", "2026-2027-1", "2", "86", "", "");
        assertEquals(1, new GradeBook(Arrays.asList(raw.get(0), full), fall).overall.count, "缓存两种写法只计一次");
        table.put("caption", "2025-2026学年第一学期成绩单");
        List<Grade> previous = GradeHtmlParser.parse(page);
        assertEquals(AUTUMN_25, GradeBook.normalize(previous.get(0).term), "标题日期优先于当前日期");
        assertEquals(1, GradeBook.merge(saved, previous).size(), "补充学年时修正推断值");
        table.put("caption", "2025-2026学年");
        assertEquals(AUTUMN_25, GradeBook.normalize(GradeHtmlParser.parse(page).get(0).term), "用表格学年补全学期");
        for (String code : Arrays.asList("01", "第一学期", "１", "秋季")) {
            Grade g = new Grade("秋季课", code, "1", "90", "", "");
            assertEquals(1, new GradeBook(Collections.singletonList(g), LocalDate.of(2027, 1, 1))
                    .stats(AUTUMN_26).count, "一月份所属秋季");
        }
        Grade spring = new Grade("春季课", "2", "1", "85", "", "");
        assertEquals(1, new GradeBook(Collections.singletonList(spring), fall).stats(SPRING_25).count,
                "仅有代码不推断到未来学期");
        assertEquals(1, new GradeBook(Collections.singletonList(spring), LocalDate.of(2027, 3, 1))
                .stats(SPRING_26).count, "春季当期识别");
    }

    private static void normalizesTermAliasesAndKeepsUnknown() {
        assertEquals(AUTUMN_26, GradeBook.normalize("2026-2027-1"), "学年-学期数字");
        assertEquals(AUTUMN_26, GradeBook.normalize("2026-2027学年第一学期"), "学年第一学期");
        assertEquals(AUTUMN_26, GradeBook.normalize("2026年秋"), "年秋");
        assertEquals(AUTUMN_26, GradeBook.normalize("2026秋"), "秋");
        assertEquals(AUTUMN_26, GradeBook.normalize("20261"), "五位数字秋季");
        assertEquals(SPRING_26, GradeBook.normalize("2026-2027-2"), "学年-第二学期");
        assertEquals(SPRING_26, GradeBook.normalize("2027春"), "春季年份归属上一学年");
        assertEquals(SPRING_26, GradeBook.normalize("2026-2027学年第二学期"), "学年第二学期");
        assertEquals(SPRING_26, GradeBook.normalize("2026\u20132027 春季学期"), "已是规范格式");
        assertEquals("2026-2027学年", GradeBook.normalize("2026-2027学年"), "仅学年保留原分组");
        assertEquals("2026", GradeBook.normalize("2026"), "仅年份保留原分组");
        assertEquals("", GradeBook.normalize(null), "null 归空");
    }

    private static void derivesCurrentTermFromDate() {
        assertEquals(AUTUMN_26, new GradeBook(empty(), LocalDate.of(2027, 1, 15)).currentTerm,
                "1 月仍属秋季学期");
        assertEquals(SPRING_26, new GradeBook(empty(), LocalDate.of(2027, 2, 1)).currentTerm,
                "2 月进入春季学期");
        assertEquals(SPRING_26, new GradeBook(empty(), LocalDate.of(2027, 7, 31)).currentTerm,
                "7 月仍属春季学期");
        assertEquals("2027\u20132028 秋季学期",
                new GradeBook(empty(), LocalDate.of(2027, 8, 1)).currentTerm,
                "8 月进入新学年秋季学期");

        GradeBook emptyBook = new GradeBook(empty(), LocalDate.of(2026, 10, 15));
        assertEquals(Collections.singletonList(AUTUMN_26), emptyBook.terms, "无数据保留本学期");
        assertEquals(0, emptyBook.courses(AUTUMN_26).size(), "本学期课程为空");
        assertNaN(emptyBook.stats(AUTUMN_26).average, "空学期普通平均为 NaN");
        assertNaN(emptyBook.stats(AUTUMN_26).weighted, "空学期加权均分为 NaN");
        assertEquals(0.0, emptyBook.stats(AUTUMN_26).credits, "空学期学分为 0");
        assertEquals(0, emptyBook.stats(AUTUMN_26).count, "空学期课程数为 0");
        assertNaN(emptyBook.overall.average, "空累计普通平均为 NaN");
        assertNaN(emptyBook.overall.weighted, "空累计加权均分为 NaN");
    }

    private static void ordersTermsAndComputesStats() {
        List<Grade> list = new ArrayList<>();
        list.add(new Grade("春季课", "2026-2027-2", "4", "100", "", ""));
        list.add(new Grade("A", "2026-2027-1", "2", "90", "", ""));
        list.add(new Grade("B", "2026-2027-1", "3", "60", "", ""));
        list.add(new Grade("C", "2026-2027-1", "1", "0", "", ""));
        list.add(new Grade("D", "2026-2027-1", "", "80", "", ""));
        list.add(new Grade("E", "2026-2027-1", "0", "70", "", ""));
        list.add(new Grade("F", "2026-2027-1", "4", "优秀", "", ""));
        list.add(new Grade("G", "2026-2027-1", "2", "NaN", "", ""));
        list.add(new Grade("H", "2026-2027-1", "2", "120", "", ""));
        list.add(new Grade("I", "2026-2027-1", "2", "-5", "", ""));
        list.add(new Grade("J", "2026-2027-1", "2", "55", "", ""));
        list.add(new Grade("K", "2026-2027-1", "2", "缓考", "", ""));
        list.add(new Grade("旧课", "2025-2026-1", "1", "50", "", ""));
        list.add(new Grade("仅学年课", "2026-2027学年", "2", "88", "", ""));
        list.add(new Grade("仅年份课", "2025", "1", "77", "", ""));

        GradeBook book = new GradeBook(list, LocalDate.of(2027, 4, 15));
        assertEquals(Arrays.asList(SPRING_26, AUTUMN_26, AUTUMN_25, "2026-2027学年", "2025"),
                book.terms, "学期新到旧，未知分组末尾");
        assertEquals(1, book.courses(SPRING_26).size(), "春季学期课程数");
        assertEquals(0, book.courses("不存在的学期").size(), "未知查询返回空列表");

        GradeBook.Stats term = book.stats("2026-2027-1");
        assertClose(59.166666666666664, term.average, "普通平均含零分与缺学分课程");
        assertClose(58.75, term.weighted, "加权均分只计正学分有效成绩");
        assertEquals(8.0, term.credits, "学分只累计有效成绩的正学分");
        assertEquals(6, term.count, "课程数只计有效数值成绩");

        GradeBook.Stats unknown = book.stats("2026-2027学年");
        assertEquals(1, unknown.count, "仅学年独立分组");
        assertClose(88.0, unknown.average, "仅学年成绩不并入本学期");
        assertEquals(1, book.courses(SPRING_26).get(0).scoreValue() == 100 ? 1 : 0, "成绩对象保留");

        assertClose(67.0, book.overall.average, "累计普通平均不平均各学期");
        assertClose(73.3125, book.overall.weighted, "累计加权均分直接合并全部课程");
        assertEquals(16.0, book.overall.credits, "累计学分");
        assertEquals(10, book.overall.count, "累计有效课程数");
    }

    private static void handlesMissingCreditAndNoAverage() {
        List<Grade> zeroCredit = Arrays.asList(
                new Grade("无学分", "2026-2027-1", "0", "90", "", ""),
                new Grade("文字成绩", "2026-2027-1", "3", "良好", "", ""));
        GradeBook.Stats s = new GradeBook(zeroCredit, LocalDate.of(2026, 10, 15)).stats(AUTUMN_26);
        assertClose(90.0, s.average, "零学分有效成绩计入普通平均");
        assertNaN(s.weighted, "无正学分时加权均分为 NaN");
        assertEquals(0.0, s.credits, "零学分不累计");
        assertEquals(1, s.count, "文字成绩不计入课程数");

        GradeBook.Stats none = new GradeBook(
                Collections.singletonList(new Grade("文字", "2026-2027-1", "3", "优秀", "", "")),
                LocalDate.of(2026, 10, 15)).stats(AUTUMN_26);
        assertNaN(none.average, "没有有效数值成绩时普通平均为 NaN");
        assertNaN(none.weighted, "没有有效数值成绩时加权均分为 NaN");
        assertEquals(0, none.count, "没有有效数值成绩时课程数为 0");
    }

    private static void parsesSeparatedMergedAndGroupedTables() throws Exception {
        JSONObject page = new JSONObject();
        page.put("text", "2026-2027学年 成绩查询");

        JSONArray tables = new JSONArray();

        JSONArray t1 = new JSONArray();
        t1.put(row("序号", "学年", "学期", "课程名称", "课程性质", "学分", "总评成绩", "绩点"));
        t1.put(row("1", "2026-2027", "1", "高等数学", "学位课", "2", "90", "3.0"));
        t1.put(row("2", "2026-2027", "第一学期", "线性代数", "学位课", "3", "85", "3.0"));
        t1.put(row("序号", "学年", "学期", "课程名称", "课程性质", "学分", "总评成绩", "绩点"));
        t1.put(row("合计", "", "", "", "", "5", "175", ""));
        t1.put(row("3", "2026-2027", "2", "概率论", "学位课", "2", "优秀", ""));
        t1.put(row("4", "2025-2026", "2", "随机过程", "选修", "2", "78", ""));
        tables.put(table(t1));

        JSONArray t2 = new JSONArray();
        t2.put(row("学年学期", "课程名称", "学分", "总评成绩"));
        t2.put(single("2026-2027学年第一学期", 1, 4));
        t2.put(row("", "数据结构", "3", "88"));
        t2.put(row("", "操作系统", "2", "76"));
        t2.put(row("学年学期", "课程名称", "学分", "总评成绩"));
        t2.put(single("2026-2027学年第二学期", 1, 4));
        t2.put(row("", "计算机网络", "2", "80"));
        t2.put(row("", "合计", "7", "244"));
        tables.put(table(t2));

        JSONArray t3 = new JSONArray();
        t3.put(row("学年学期", "课程名称", "学分", "成绩"));
        JSONArray spanned = new JSONArray();
        spanned.put(cell("2026-2027-1", 2, 1));
        spanned.put(cell("编译原理", 1, 1));
        spanned.put(cell("3", 1, 1));
        spanned.put(cell("77", 1, 1));
        t3.put(spanned);
        t3.put(row("数据库原理", "2", "66"));
        tables.put(table(t3));

        page.put("tables", tables);
        List<Grade> grades = GradeHtmlParser.parse(page);
        assertEquals(9, grades.size(), "汇总行、重复表头与分组行不算成绩");
        for (Grade g : grades) {
            if (g.name.contains("合计") || g.name.contains("课程名称") || g.name.contains("学年学期")) {
                throw new AssertionError("不应把表头或汇总行当作成绩: " + g.name);
            }
        }

        GradeBook book = new GradeBook(grades, LocalDate.of(2026, 10, 1));
        assertEquals(Arrays.asList(SPRING_26, AUTUMN_26, SPRING_25), book.terms, "解析结果按规范学期归并");
        assertEquals(6, book.courses(AUTUMN_26).size(), "秋季课程数（含分组行与跨行）");
        assertEquals(2, book.courses(SPRING_26).size(), "春季课程数");
        assertEquals(1, book.courses(SPRING_25).size(), "跨年春季课程数");
        assertClose(1214.0 / 15.0, book.stats(AUTUMN_26).weighted, "解析后秋季加权均分");
        assertClose(482.0 / 6.0, book.stats(AUTUMN_26).average, "解析后秋季普通平均");
        assertEquals(15.0, book.stats(AUTUMN_26).credits, "解析后秋季学分");
        assertEquals(6, book.stats(AUTUMN_26).count, "解析后秋季有效课程数");
        assertEquals(1, book.stats(SPRING_26).count, "文字成绩不计入统计");
        assertClose(80.0, book.stats(SPRING_26).weighted, "春季有效成绩统计");
    }

    private static void parsesLooseTableWithGroupAndSummary() throws Exception {
        JSONObject page = new JSONObject();
        page.put("text", "研究生成绩查询");
        JSONArray rows = new JSONArray();
        rows.put(row("2026-2027学年第一学期", "", ""));
        rows.put(row("数值分析", "2", "91"));
        rows.put(row("泛函分析", "2", "84"));
        rows.put(row("合计", "4", "175"));
        JSONArray tables = new JSONArray();
        tables.put(table(rows));
        page.put("tables", tables);

        List<Grade> grades = GradeHtmlParser.parse(page);
        assertEquals(2, grades.size(), "无表头宽松解析跳过分组行和汇总行");
        GradeBook book = new GradeBook(grades, LocalDate.of(2026, 10, 1));
        assertEquals(2, book.stats(AUTUMN_26).count, "宽松解析保留分组学期");
        assertClose(87.5, book.stats(AUTUMN_26).average, "宽松解析成绩正确");
    }

    private static void keepsJsonRoundTripCompatible() {
        List<Grade> original = Arrays.asList(
                new Grade("高等数学", "2026-2027-1", "2", "90", "3.0", "学位课"),
                new Grade("概率论", "2026-2027-2", "2", "优秀", "", "学位课"));
        List<Grade> parsed = Grade.parse(Grade.toJson(original));
        assertEquals(original.size(), parsed.size(), "JSON 往返数量一致");
        for (int i = 0; i < original.size(); i++) {
            Grade a = original.get(i);
            Grade b = parsed.get(i);
            assertEquals(a.name, b.name, "JSON 课程名");
            assertEquals(a.term, b.term, "JSON 学期");
            assertEquals(a.credit, b.credit, "JSON 学分");
            assertEquals(a.score, b.score, "JSON 成绩");
            assertEquals(a.gpa, b.gpa, "JSON 绩点");
            assertEquals(a.type, b.type, "JSON 类型");
        }
    }

    private static JSONObject table(JSONArray rows) {
        JSONObject table = new JSONObject();
        table.put("rows", rows);
        return table;
    }

    private static JSONArray row(String... values) {
        JSONArray cells = new JSONArray();
        for (String value : values) cells.put(cell(value, 1, 1));
        return cells;
    }

    private static JSONArray single(String text, int rs, int cs) {
        JSONArray cells = new JSONArray();
        cells.put(cell(text, rs, cs));
        return cells;
    }

    private static JSONObject cell(String text, int rs, int cs) {
        JSONObject o = new JSONObject();
        o.put("t", text);
        o.put("rs", rs);
        o.put("cs", cs);
        return o;
    }

    private static List<Grade> empty() {
        return Collections.emptyList();
    }

    private static void assertNaN(double actual, String label) {
        if (!Double.isNaN(actual)) {
            throw new AssertionError(label + ": 期望 NaN，实际 <" + actual + ">");
        }
        passed++;
    }

    private static void assertClose(double expected, double actual, String label) {
        if (!(Math.abs(expected - actual) < 1e-9)) {
            throw new AssertionError(label + ": 期望 <" + expected + ">，实际 <" + actual + ">");
        }
        passed++;
    }

    private static void assertEquals(Object expected, Object actual, String label) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError(label + ": 期望 <" + expected + ">，实际 <" + actual + ">");
        }
        passed++;
    }
}
