package com.sol.coursetable;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** 闹钟触发时弹出上课提醒，并重新登记后面的课。 */
public class ReminderReceiver extends BroadcastReceiver {

    static final String CHANNEL_ID = "class_reminder";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (!ReminderScheduler.ACTION_REMIND.equals(intent.getAction())) return;

        String name = intent.getStringExtra(ReminderScheduler.EXTRA_NAME);
        if (name != null) {
            notify(context,
                    intent.getStringExtra(ReminderScheduler.EXTRA_TIME),
                    name,
                    intent.getStringExtra(ReminderScheduler.EXTRA_ROOM),
                    intent.getStringExtra(ReminderScheduler.EXTRA_PERIOD));
        }

        Prefs prefs = new Prefs(context);
        ReminderScheduler.sync(context, prefs, ReminderScheduler.loadCourses(prefs));
    }

    private void notify(Context context, String time, String name, String room, String period) {
        NotificationManager nm = (NotificationManager)
                context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;

        NotificationChannel channel = new NotificationChannel(CHANNEL_ID, "上课提醒",
                NotificationManager.IMPORTANCE_HIGH);
        channel.setDescription("上课前提醒");
        nm.createNotificationChannel(channel);

        StringBuilder detail = new StringBuilder(name);
        if (room != null && !room.isEmpty()) detail.append(" · ").append(room);
        if (period != null && !period.isEmpty()) detail.append(" · ").append(period);

        Intent open = new Intent(context, MainActivity.class);
        PendingIntent contentIntent = PendingIntent.getActivity(context, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification notification = new Notification.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notify)
                .setContentTitle(time == null ? "即将上课" : "即将上课 · " + time)
                .setContentText(detail.toString())
                .setContentIntent(contentIntent)
                .setAutoCancel(true)
                .build();

        nm.notify((int) System.currentTimeMillis(), notification);
    }
}
