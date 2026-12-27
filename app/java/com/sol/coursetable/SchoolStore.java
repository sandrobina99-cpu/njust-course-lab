package com.sol.coursetable;

import android.content.Context;

import java.time.LocalDate;
import java.util.Collections;
import java.util.List;

/** 把同步结果直接写进本机设置，不需要再确认。 */
final class SchoolStore {

    private SchoolStore() {
    }

    /** 保存读到的数据，返回一句可以给用户看的摘要。 */
    static String save(Context context, NjustSync.SyncResult result) {
        Prefs prefs = new Prefs(context);
        StringBuilder sb = new StringBuilder();

        ScheduleJson.Data d = result.schedule;
        if (d != null && d.courses != null && !d.courses.isEmpty()) {
            if (d.title != null && !d.title.isEmpty()) prefs.setTitle(d.title);
            if (d.studentId != null && !d.studentId.isEmpty()) prefs.setStudentId(d.studentId);
            if (d.start != null) prefs.setStartEpochDay((int) d.start.toEpochDay());
            if (d.weeks > 0) prefs.setTotalWeeks(d.weeks);
            prefs.setSchedule(ScheduleJson.export(prefs, d.courses));
            ReminderScheduler.sync(context, prefs, ReminderScheduler.loadCourses(prefs));
            sb.append("课表 ").append(d.courses.size()).append(" 条");
        }
        if (!result.exams.isEmpty()) {
            prefs.setExams(Exam.toJson(result.exams));
            if (sb.length() > 0) sb.append("，");
            sb.append("考试 ").append(result.exams.size()).append(" 场");
        }
        if (!result.grades.isEmpty()) {
            List<Grade> history = prefs.gradesFor(result.account) ? prefs.loadGrades() : Collections.emptyList();
            List<Grade> updated = GradeBook.resolveTerms(result.grades, history, LocalDate.now());
            prefs.setGrades(Grade.toJson(GradeBook.merge(history, updated)), result.account);
            if (sb.length() > 0) sb.append("，");
            sb.append("成绩 ").append(result.grades.size()).append(" 门");
        }

        String page = !result.examPageText.isEmpty() ? result.examPageText : result.pageText;
        if (page != null && !page.isEmpty()) prefs.setLastSyncText(page);

        if (sb.length() > 0) prefs.markSynced();
        return sb.length() == 0 ? "没有读到数据" : sb.toString();
    }
}
