package com.sol.coursetable;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

/**
 * 上课提醒的闹钟登记：每次课表或设置变化后重新排一遍未来 7 天的课。
 */
public final class ReminderScheduler {

    static final String ACTION_REMIND = "com.sol.coursetable.REMIND";
    static final String EXTRA_NAME = "name";
    static final String EXTRA_ROOM = "room";
    static final String EXTRA_TIME = "time";
    static final String EXTRA_PERIOD = "period";

    private static final int DAYS_AHEAD = 7;

    private ReminderScheduler() {
    }

    public static void sync(Context context, Prefs prefs, List<Course> courses) {
        AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;

        cancelAll(context, am, prefs);

        if (!prefs.remindEnabled() || courses == null || courses.isEmpty()) return;

        int lead = Math.max(0, prefs.remindLead());
        long now = System.currentTimeMillis();
        LocalDate today = LocalDate.now();
        StringBuilder codes = new StringBuilder();
        int seq = 0;

        for (int i = 0; i < DAYS_AHEAD; i++) {
            LocalDate date = today.plusDays(i);
            int week = weekOf(date, prefs);
            if (week < 1 || week > prefs.totalWeeks()) continue;
            int dayOfWeek = date.getDayOfWeek().getValue();

            for (Course c : courses) {
                if (c.day != dayOfWeek || !c.inWeek(week)) continue;

                LocalDateTime at = date.atStartOfDay()
                        .plusMinutes((long) TimetableGrid.periodStartMinutes(c.start) - lead);
                long trigger = at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
                if (trigger <= now) continue;

                int code = (int) ((date.toEpochDay() * 131L + seq++) & 0x7FFFFFFF);
                Intent intent = new Intent(context, ReminderReceiver.class)
                        .setAction(ACTION_REMIND)
                        .putExtra(EXTRA_NAME, c.name)
                        .putExtra(EXTRA_ROOM, c.room)
                        .putExtra(EXTRA_TIME, TimetableGrid.PERIOD_TIME[c.start - 1])
                        .putExtra(EXTRA_PERIOD, c.periodText());
                PendingIntent pi = PendingIntent.getBroadcast(context, code, intent,
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
                schedule(am, trigger, pi);

                if (codes.length() > 0) codes.append(',');
                codes.append(code);
            }
        }

        prefs.setRemindCodes(codes.toString());
    }

    /** 广播里没有 Activity 可以拿课表，从本地存储重新读一遍。 */
    static List<Course> loadCourses(Prefs prefs) {
        String json = prefs.schedule();
        if (json != null) {
            try {
                return ScheduleJson.parse(json).courses;
            } catch (Exception ignored) {
                // 数据损坏时退回内置课表，和 App 启动时的行为一致
            }
        }
        return CourseData.create();
    }

    private static void schedule(AlarmManager am, long trigger, PendingIntent pi) {
        if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) {
            am.setWindow(AlarmManager.RTC_WAKEUP, trigger, 5 * 60_000L, pi);
        } else {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger, pi);
        }
    }

    private static void cancelAll(Context context, AlarmManager am, Prefs prefs) {
        String saved = prefs.remindCodes();
        if (saved == null || saved.isEmpty()) return;

        for (String s : saved.split(",")) {
            if (s.isEmpty()) continue;
            try {
                int code = Integer.parseInt(s);
                Intent intent = new Intent(context, ReminderReceiver.class)
                        .setAction(ACTION_REMIND);
                PendingIntent pi = PendingIntent.getBroadcast(context, code, intent,
                        PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_IMMUTABLE);
                if (pi != null) {
                    am.cancel(pi);
                    pi.cancel();
                }
            } catch (NumberFormatException ignored) {
            }
        }
        prefs.setRemindCodes(null);
    }

    private static int weekOf(LocalDate date, Prefs prefs) {
        long days = date.toEpochDay() - prefs.startEpochDay();
        return (int) Math.floor(days / 7.0) + 1;
    }
}
