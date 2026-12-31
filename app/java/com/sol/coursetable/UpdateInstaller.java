package com.sol.coursetable;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.os.Build;
import android.widget.Toast;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.util.Arrays;

/** 仅向系统安装器提交经过校验的本应用升级包。 */
public final class UpdateInstaller extends BroadcastReceiver {
    @SuppressWarnings("deprecation")
    private static long version(PackageInfo info) {
        return Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
    }

    @SuppressWarnings("deprecation")
    static int prepare(Context context, File apk, ReleaseInfo release)
            throws IOException, PackageManager.NameNotFoundException {
        PackageManager pm = context.getPackageManager();
        String name = context.getPackageName();
        PackageInfo current = pm.getPackageInfo(name, PackageManager.GET_SIGNATURES);
        PackageInfo next = pm.getPackageArchiveInfo(apk.getPath(), PackageManager.GET_SIGNATURES);
        if (next == null || !name.equals(next.packageName) || !release.versionName.equals(next.versionName)
                || version(next) != release.versionCode || version(next) <= version(current)
                || current.signatures == null || current.signatures.length == 0
                || !Arrays.equals(next.signatures, current.signatures)) {
            throw new SecurityException("Invalid update");
        }

        PackageInstaller installer = pm.getPackageInstaller();
        PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(
                PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(name);
        params.setSize(apk.length());
        if (Build.VERSION.SDK_INT >= 31) {
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED);
        }
        int id = installer.createSession(params);
        try (PackageInstaller.Session session = installer.openSession(id);
             OutputStream out = session.openWrite("base.apk", 0, apk.length())) {
            Files.copy(apk.toPath(), out);
            session.fsync(out);
            return id;
        } catch (IOException | RuntimeException e) {
            abandon(context, id);
            throw e;
        }
    }

    static void commit(Context context, int id) throws IOException {
        // 系统通过此显式 PendingIntent 填入确认安装界面和最终状态。
        Intent result = new Intent(context, UpdateInstaller.class);
        int flags = Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0;
        PendingIntent callback = PendingIntent.getBroadcast(context, id, result, flags);
        try (PackageInstaller.Session session = context.getPackageManager().getPackageInstaller().openSession(id)) {
            session.commit(callback.getIntentSender());
        }
    }

    static void abandon(Context context, int id) {
        if (id < 0) return;
        try {
            context.getPackageManager().getPackageInstaller().abandonSession(id);
        } catch (RuntimeException ignored) {
            // 系统可能已经移除本次会话。
        }
    }

    // 异常退出留下的下载文件只存放在专属缓存目录。
    static File directory(Context context) {
        return new File(context.getCacheDir(), "updates");
    }

    static void cleanCache(Context context) {
        File[] files = directory(context).listFiles();
        if (files == null) return;
        for (File f : files) {
            if (f.getName().startsWith("update-") && f.getName().endsWith(".apk")) f.delete();
        }
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onReceive(Context context, Intent result) {
        int status = result.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        if (status == PackageInstaller.STATUS_SUCCESS) return;
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirm = result.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirm != null) {
                try {
                    context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    return;
                } catch (RuntimeException ignored) {
                    // 安装器不可用时清理未完成的会话。
                }
            }
            abandon(context, result.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1));
        }
        String message = status == PackageInstaller.STATUS_FAILURE_ABORTED ? "已取消安装"
                : status == PackageInstaller.STATUS_FAILURE_STORAGE ? "空间不足，请清理后重试"
                : status == PackageInstaller.STATUS_FAILURE_BLOCKED ? "系统已阻止安装，请检查安装权限"
                : "安装未完成，请稍后重新检查更新";
        Toast.makeText(context, message, Toast.LENGTH_LONG).show();
    }
}
