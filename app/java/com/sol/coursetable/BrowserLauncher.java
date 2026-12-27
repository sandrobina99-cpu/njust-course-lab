package com.sol.coursetable;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;

import java.util.ArrayList;
import java.util.List;

/** 先用普通 HTTPS 链接查询浏览器，避免发布链接被 GitHub 客户端或下载器截获。 */
final class BrowserLauncher {
    private BrowserLauncher() {}

    static boolean open(Activity activity, String url) {
        // 调用方只传公开发布页或经 ReleaseInfo 严格校验的 APK 地址。
        if (!UpdateClient.RELEASES.equals(url) && (url == null || !url.startsWith(
                "https://github.com/" + UpdateClient.REPO + "/releases/download/"))) return false;
        PackageManager pm = activity.getPackageManager();
        Intent probe = web("https://example.invalid/");
        try {
            String preferred = browser(pm.resolveActivity(probe, PackageManager.MATCH_DEFAULT_ONLY));
            if (preferred != null && launch(activity, web(url).setPackage(preferred))) return true;

            List<Intent> options = new ArrayList<>();
            java.util.Set<String> seen = new java.util.HashSet<>();
            for (ResolveInfo info : pm.queryIntentActivities(probe, PackageManager.MATCH_DEFAULT_ONLY)) {
                String pkg = browser(info);
                if (pkg != null && !pkg.equals(preferred) && seen.add(pkg)) options.add(web(url).setPackage(pkg));
            }
            if (options.isEmpty()) return false;
            Intent first = options.remove(0);
            if (options.isEmpty()) return launch(activity, first);
            return launch(activity, Intent.createChooser(first, "选择浏览器")
                    .putExtra(Intent.EXTRA_INITIAL_INTENTS, options.toArray(new Intent[0])));
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private static Intent web(String url) {
        return new Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE);
    }

    private static String browser(ResolveInfo info) {
        ActivityInfo ai = info == null ? null : info.activityInfo;
        if (ai == null || !ai.enabled || !ai.exported || "android".equals(ai.packageName)
                || (ai.applicationInfo != null && !ai.applicationInfo.enabled)
                || (ai.name != null && ai.name.endsWith("ResolverActivity"))) return null;
        return ai.packageName;
    }

    private static boolean launch(Activity activity, Intent intent) {
        try {
            activity.startActivity(intent);
            return true;
        } catch (RuntimeException unavailable) {
            return false;
        }
    }
}
