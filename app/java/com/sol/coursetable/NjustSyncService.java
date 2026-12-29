package com.sol.coursetable;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.webkit.CookieManager;
import android.webkit.WebView;
import android.webkit.WebChromeClient;
import android.webkit.JsResult;
import android.widget.Toast;

/**
 * 登录之后在后台读取课表、考试安排和成绩，读完直接写进本机并发通知。
 * 页面只在学校系统和本机之间访问，不经过任何第三方服务器。
 */
public class NjustSyncService extends Service {

    static final String ACTION_DONE = "com.sol.coursetable.SYNC_DONE";
    static final String EXTRA_SUMMARY = "summary";

    private static final String CHANNEL_PROGRESS = "school_sync";
    private static final String CHANNEL_DONE = "school_sync_done";
    private static final int NOTIF_PROGRESS = 4101;
    private static final int NOTIF_DONE = 4102;

    private static final long OVERALL_TIMEOUT = 4 * 60 * 1000L;

    private static volatile boolean running;

    // 仅在同一进程的主线程交接当前页面。Intent 中不传页面、Cookie 和密码。
    private static final class Transfer implements Runnable {
        final WebView page;
        final String user;
        final int weeks;
        final String rememberAfterLogin;
        final Handler expiry = new Handler(Looper.getMainLooper());

        Transfer(WebView page, String user, int weeks, String rememberAfterLogin) {
            this.page = page;
            this.user = user;
            this.weeks = weeks;
            this.rememberAfterLogin = rememberAfterLogin;
        }

        @Override public void run() {
            if (pending != this) return;
            pending = null;
            page.stopLoading();
            page.destroy();
        }
    }

    private static Transfer pending;
    private String rememberAfterLogin;

    static void takeOver(Context context, String username, int weeks, WebView page, String remember) {
        if (isRunning()) throw new IllegalStateException("已有同步任务");
        Transfer transfer = new Transfer(page, username, weeks, remember);
        pending = transfer;
        try {
            if (context.startForegroundService(new Intent(context, NjustSyncService.class)) == null) {
                throw new IllegalStateException("无法启动后台同步");
            }
            transfer.expiry.postDelayed(transfer, 15000);
        } catch (RuntimeException error) {
            pending = null;
            throw error;
        }
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private WebView web;
    private NjustSync sync;
    private boolean started;
    private boolean reading;
    private boolean finished;
    private LoginWatcher watcher;

    static boolean isRunning() {
        return running || pending != null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (started) return START_NOT_STICKY;
        started = true;
        running = true;

        ensureChannels();
        startForeground(NOTIF_PROGRESS, progressNotification("正在连接研究生系统…"));
        handler.postDelayed(() -> fail("同步超时，请重新打开「同步研究生系统」"), OVERALL_TIMEOUT);

        Transfer transfer = pending;
        if (transfer == null) {
            fail("登录页面已失效，请重新同步");
            return START_NOT_STICKY;
        }
        pending = null;
        transfer.expiry.removeCallbacks(transfer);
        web = transfer.page;
        String user = transfer.user;
        int weeks = transfer.weeks;
        rememberAfterLogin = transfer.rememberAfterLogin;
        update("正在后台检测登录状态…");
        web.setWebChromeClient(new WebChromeClient() {
            @Override public boolean onJsAlert(WebView view, String url, String message, JsResult result) {
                result.confirm();
                if (!reading && message != null && message.contains("验证码")) {
                    fail("验证码未通过，请重新打开同步页面");
                }
                return true;
            }
        });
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
        watcher = NjustPages.watchLogin(web, false, 30000L, state -> {
            if (finished || reading || web == null) return;
            if (state == NjustLogin.State.HOME) {
                reading = true;
                CookieManager.getInstance().flush();
                if (rememberAfterLogin != null) {
                    if (!new Prefs(this).saveLogin(user, rememberAfterLogin)) {
                        Toast.makeText(this, "设备无法加密保存密码，仅用于本次登录", Toast.LENGTH_SHORT).show();
                    }
                    rememberAfterLogin = null;
                }
                update("已登录，正在读取系统菜单…");
                sync.start();
            } else if (state == NjustLogin.State.FORM || state == NjustLogin.State.CAPTCHA_ERROR) {
                fail(state == NjustLogin.State.CAPTCHA_ERROR ? "验证码未通过，请重新登录"
                        : "登录尚未完成或已失效，请重新打开「同步研究生系统」");
            } else {
                fail("无法识别系统首页，请检查网络或使用「手动补读」");
            }
        });
        watcher.continueInBackground();
        return START_NOT_STICKY;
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
        finished = true;
        rememberAfterLogin = null;
        if (watcher != null) watcher.stop();
        handler.removeCallbacksAndMessages(null);
        if (sync != null) sync.cancel();
        if (web != null) {
            web.stopLoading();
            web.setWebViewClient(null);
            web.setWebChromeClient(null);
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
