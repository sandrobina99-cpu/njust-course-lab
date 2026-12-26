package com.sol.coursetable;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONObject;

/**
 * 登录之后在后台读取课表、考试安排和成绩，读完直接写进本机并发通知。
 * 页面只在学校系统和本机之间访问，不经过任何第三方服务器。
 */
public class NjustSyncService extends Service {

    static final String ACTION_DONE = "com.sol.coursetable.SYNC_DONE";
    static final String EXTRA_SUMMARY = "summary";

    private static final String EXTRA_USER = "user";
    private static final String EXTRA_WEEKS = "weeks";

    private static final String CHANNEL_PROGRESS = "school_sync";
    private static final String CHANNEL_DONE = "school_sync_done";
    private static final int NOTIF_PROGRESS = 4101;
    private static final int NOTIF_DONE = 4102;

    private static final long OVERALL_TIMEOUT = 4 * 60 * 1000L;
    private static final int MAX_PROBES = 20;

    private static volatile boolean running;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private WebView web;
    private NjustSync sync;
    private boolean started;
    private boolean reading;
    private boolean finished;
    private int probes;

    static void start(Context context, String username, int weeks) {
        Intent intent = new Intent(context, NjustSyncService.class);
        intent.putExtra(EXTRA_USER, username);
        intent.putExtra(EXTRA_WEEKS, weeks);
        if (Build.VERSION.SDK_INT >= 26) {
            context.startForegroundService(intent);
        } else {
            context.startService(intent);
        }
    }

    static boolean isRunning() {
        return running;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (started) return START_NOT_STICKY;
        started = true;
        running = true;

        ensureChannels();
        startForeground(NOTIF_PROGRESS, progressNotification("正在连接研究生系统…"));
        handler.postDelayed(() -> fail("同步超时，请重新打开「同步研究生系统」"), OVERALL_TIMEOUT);

        String user = intent == null ? "" : intent.getStringExtra(EXTRA_USER);
        int weeks = intent == null ? 20 : intent.getIntExtra(EXTRA_WEEKS, 20);

        web = new WebView(getApplicationContext());
        NjustPages.configure(web);
        sync = new NjustSync(web, handler, user, weeks, new NjustSync.Listener() {
            @Override
            public void onStatus(String text) {
                update(text);
            }

            @Override
            public void onFinished(NjustSync.SyncResult result) {
                done(result);
            }
        });
        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                if (finished) return;
                handler.postDelayed(() -> probe(url), 550);
            }
        });
        web.loadUrl(NjustPages.LOGIN_URL);

        return START_NOT_STICKY;
    }

    private void probe(String url) {
        if (finished || reading || web == null || sync == null) return;
        web.evaluateJavascript(NjustPages.PROBE_JS, value -> {
            if (finished || reading || web == null) return;
            JSONObject page;
            try {
                page = new JSONObject(value);
            } catch (Exception e) {
                page = null;
            }
            if (page != null && page.optBoolean("login", false)) {
                fail("登录状态已失效，请重新打开「同步研究生系统」");
                return;
            }
            if (page != null && NjustPages.looksLikeHome(page, url)) {
                reading = true;
                sync.start();
                return;
            }
            if (++probes < MAX_PROBES) {
                handler.postDelayed(() -> probe(url), 1500);
            } else {
                fail("没能进入系统首页，请重新打开「同步研究生系统」");
            }
        });
    }

    private void done(NjustSync.SyncResult result) {
        if (finished) return;
        finished = true;
        handler.removeCallbacksAndMessages(null);

        String saved = SchoolStore.save(this, result);
        String summary = "课表：" + result.scheduleNote
                + "；考试：" + result.examNote
                + "；成绩：" + result.gradeNote;

        Intent intent = new Intent(ACTION_DONE).setPackage(getPackageName());
        intent.putExtra(EXTRA_SUMMARY, saved);
        sendBroadcast(intent);

        notifyDone(saved + "\n" + summary);
        stopForeground(true);
        stopSelf();
    }

    private void fail(String message) {
        if (finished) return;
        finished = true;
        handler.removeCallbacksAndMessages(null);
        sendBroadcast(new Intent(ACTION_DONE).setPackage(getPackageName())
                .putExtra(EXTRA_SUMMARY, message));
        notifyDone(message);
        stopForeground(true);
        stopSelf();
    }

    @Override
    public void onDestroy() {
        running = false;
        handler.removeCallbacksAndMessages(null);
        if (sync != null) sync.cancel();
        if (web != null) {
            web.stopLoading();
            web.setWebViewClient(null);
            web.destroy();
            web = null;
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    // ------------------------------------------------------------------ 通知

    private void ensureChannels() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) return;
        NotificationChannel progress = new NotificationChannel(CHANNEL_PROGRESS, "后台同步",
                NotificationManager.IMPORTANCE_LOW);
        progress.setDescription("登录后后台读取课表、考试安排和成绩");
        nm.createNotificationChannel(progress);
        NotificationChannel done = new NotificationChannel(CHANNEL_DONE, "同步结果",
                NotificationManager.IMPORTANCE_DEFAULT);
        done.setDescription("同步完成或失败时提醒");
        nm.createNotificationChannel(done);
    }

    private PendingIntent openApp() {
        Intent open = new Intent(this, MainActivity.class);
        return PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private Notification progressNotification(String text) {
        return new Notification.Builder(this, CHANNEL_PROGRESS)
                .setSmallIcon(R.drawable.ic_notify)
                .setContentTitle("正在同步研究生系统")
                .setContentText(text)
                .setOngoing(true)
                .setContentIntent(openApp())
                .build();
    }

    private void update(String text) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) nm.notify(NOTIF_PROGRESS, progressNotification(text));
    }

    private void notifyDone(String text) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) return;
        Notification notification = new Notification.Builder(this, CHANNEL_DONE)
                .setSmallIcon(R.drawable.ic_notify)
                .setContentTitle("研究生系统同步")
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setAutoCancel(true)
                .setContentIntent(openApp())
                .build();
        nm.notify(NOTIF_DONE, notification);
    }
}
