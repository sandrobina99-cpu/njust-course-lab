package com.sol.coursetable;

import android.os.Handler;
import android.webkit.WebView;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 登录之后的读取流程：按菜单入口依次读课表、考试安排和成绩。
 * 跑在后台服务里，也可以被登录页拿来手动补读当前页面。
 */
final class NjustSync {

    static final class SyncResult {
        final String account;
        SyncResult(String account) { this.account = account; }
        ScheduleJson.Data schedule;
        final List<Exam> exams = new ArrayList<>();
        final List<Grade> grades = new ArrayList<>();
        String scheduleNote = "未读取";
        String examNote = "未读取";
        String gradeNote = "未读取";
        String pageText = "";
        String examPageText = "";
    }

    interface Listener {
        void onStatus(String text);

        void onFinished(SyncResult result);
    }

    interface ReadListener {
        void onRead(boolean gotData);
    }

    private final WebView web;
    private final Handler handler;
    private final String username;
    private final int defaultWeeks;
    private final Listener listener;

    private SyncResult result;
    private final List<NjustPages.Link> links = new ArrayList<>();
    private List<NjustPages.Link> candidates = new ArrayList<>();
    private int task;
    private int candidateIndex;
    private boolean running;
    private boolean cancelled;
    private String lastPageText = "";

    NjustSync(WebView web, Handler handler, String username, int defaultWeeks, Listener listener) {
        this.web = web;
        this.handler = handler;
        this.username = username == null ? "" : username;
        this.result = new SyncResult(this.username);
        this.defaultWeeks = defaultWeeks <= 0 ? 20 : defaultWeeks;
        this.listener = listener;
    }

    SyncResult result() {
        return result;
    }

    List<NjustPages.Link> links() {
        return links;
    }

    void cancel() {
        cancelled = true;
        handler.removeCallbacksAndMessages(null);
    }

    void collectLinks(Runnable after) {
        NjustPages.collectLinks(web, links, after);
    }

    void navigate(NjustPages.Link link, NjustPages.NavListener navListener) {
        NjustPages.navigate(web, link, navListener);
    }

    /** 自动读取：先收集菜单链接，再依次处理三个任务。 */
    void start() {
        if (running || cancelled) return;
        running = true;
        collectMenu(0);
    }

    // 菜单已就绪就直接读取，首页框架比菜单先出现，慢速加载时最多重试约 12 秒。
    private void collectMenu(int attempt) {
        collectLinks(() -> {
            if (cancelled) return;
            boolean schedule = false, exam = false, grade = false;
            for (NjustPages.Link link : links) {
                schedule |= link.text.contains("课表");
                exam |= link.text.contains("考试");
                grade |= link.text.contains("成绩");
            }
            if (attempt < 30 && !(schedule && exam && grade)) {
                handler.postDelayed(() -> collectMenu(attempt + 1), 400);
                return;
            }
            task = NjustPages.TASK_SCHEDULE;
            nextTask();
        });
    }

    private void nextTask() {
        if (cancelled) return;
        if (task > NjustPages.TASK_GRADE) {
            running = false;
            listener.onFinished(result);
            return;
        }
        candidates = NjustPages.candidatesFor(task, links);
        candidateIndex = 0;
        if (candidates.isEmpty()) {
            noteTask(task, "菜单里没找到入口");
            task++;
            nextTask();
            return;
        }
        tryCandidate();
    }

    private void tryCandidate() {
        if (cancelled) return;
        if (candidateIndex >= candidates.size()) {
            noteTask(task, "没有读到数据");
            task++;
            nextTask();
            return;
        }
        final NjustPages.Link link = candidates.get(candidateIndex++);
        listener.onStatus(NjustPages.TASK_LABEL[task] + "：正在打开「"
                + NjustPages.displayOf(link) + "」…");
        navigate(link, how -> {
            if (cancelled) return;
            if ("none".equals(how)) {
                tryCandidate();
                return;
            }
            handler.postDelayed(() -> extractFor(task, 1), 800);
        });
    }

    private void extractFor(final int t, final int attempt) {
        if (cancelled) return;
        web.evaluateJavascript(NjustPages.EXTRACT_JS, value -> {
            if (cancelled) return;
            JSONObject page;
            try {
                page = new JSONObject(value);
            } catch (Exception e) {
                page = null;
            }
            // 点击菜单后旧框架可能仍在，不能用上一项的表格填入当前任务。
            int target = page == null ? -1 : page.optInt("target", -1);
            if (page == null || page.optBoolean("loading") || (target >= 0 && target != t)
                    || page.optJSONArray("tables") == null || page.optJSONArray("tables").length() == 0) {
                retryOrNext(t, attempt);
                return;
            }
            lastPageText = page.optString("text", "");
            if (store(t, page)) {
                task++;
                nextTask();
                return;
            }
            retryOrNext(t, attempt);
        });
    }

    private void retryOrNext(int t, int attempt) {
        if (attempt < 16) {
            handler.postDelayed(() -> extractFor(t, attempt + 1), 750);
        } else {
            tryCandidate();
        }
    }

    /** 解析当前页并写入结果；读到数据时返回 true。 */
    private boolean store(int t, JSONObject page) {
        if (t == NjustPages.TASK_SCHEDULE) {
            ScheduleJson.Data data = ScheduleHtmlParser.parse(page, username, defaultWeeks);
            if (data.courses == null || data.courses.isEmpty()) return false;
            result.schedule = data;
            result.scheduleNote = "已读取 " + data.courses.size() + " 条";
            return true;
        }
        if (t == NjustPages.TASK_EXAM) {
            List<Exam> exams = ExamHtmlParser.parse(page);
            if (exams.isEmpty()) return false;
            result.exams.clear();
            result.exams.addAll(exams);
            result.examNote = "已读取 " + exams.size() + " 场";
            result.pageText = lastPageText;
            result.examPageText = lastPageText;
            return true;
        }
        List<Grade> grades = GradeHtmlParser.parse(page);
        if (grades.isEmpty()) return false;
        result.grades.clear();
        result.grades.addAll(grades);
        result.gradeNote = "已读取 " + grades.size() + " 门";
        result.pageText = lastPageText;
        return true;
    }

    private void noteTask(int t, String note) {
        if (t == NjustPages.TASK_SCHEDULE) result.scheduleNote = note;
        else if (t == NjustPages.TASK_EXAM) result.examNote = note;
        else result.gradeNote = note;
    }

    /** 手动读取当前页面，把识别到的数据并入结果。 */
    void readCurrentPage(final ReadListener readListener) {
        if (cancelled) return;
        web.evaluateJavascript(NjustPages.EXTRACT_JS, value -> {
            if (cancelled) return;
            JSONObject page;
            try {
                page = new JSONObject(value);
            } catch (Exception e) {
                readListener.onRead(false);
                return;
            }
            readListener.onRead(readPage(page));
        });
    }

    /** 每次手动补读只保存本页，避免重写上一页的课表、考试或成绩。 */
    boolean readPage(JSONObject page) {
        result = new SyncResult(username);
        lastPageText = page.optString("text", "");
        result.pageText = lastPageText;

        List<Exam> exams = ExamHtmlParser.parse(page);
        List<Grade> grades = GradeHtmlParser.parse(page);
        ScheduleJson.Data data = ScheduleHtmlParser.parse(page, username, defaultWeeks);
        boolean gotSchedule = data.courses != null && !data.courses.isEmpty();
        if (gotSchedule) {
            result.schedule = data;
            result.scheduleNote = "已读取 " + data.courses.size() + " 条";
        }
        if (!exams.isEmpty()) {
            result.exams.clear();
            result.exams.addAll(exams);
            result.examNote = "已读取 " + exams.size() + " 场";
            result.examPageText = lastPageText;
        }
        if (!grades.isEmpty()) {
            result.grades.clear();
            result.grades.addAll(grades);
            result.gradeNote = "已读取 " + grades.size() + " 门";
        }
        return gotSchedule || !exams.isEmpty() || !grades.isEmpty();
    }

    String summary() {
        return "课表：" + result.scheduleNote
                + "；考试：" + result.examNote
                + "；成绩：" + result.gradeNote;
    }
}
