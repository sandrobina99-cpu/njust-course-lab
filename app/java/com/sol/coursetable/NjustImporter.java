package com.sol.coursetable;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.JsResult;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 在应用内打开研究生系统登录页：可自动填入学号、密码，验证码由用户输入。
 * 正常模式登录成功后交给后台服务（NjustSyncService）并关闭本页；
 * 手动模式登录后留在页面，用「读取本页」「选择页面」补读，不自动同步。
 */
final class NjustImporter {

    private static final int C_BG = 0xFF0A1131;
    private static final int C_BAR = 0xFF192B65;
    private static final int C_TEXT = 0xFFF2F6FA;
    private static final int C_SUB = 0xFFD7E4FF;
    private static final int C_ACCENT = 0xFF71EAFF;

    private static final String OFFICIAL_ORIGIN = "https://gsmis.njust.edu.cn";

    private final Activity activity;
    private final String username;
    private final String password;
    private final int defaultWeeks;
    private final boolean manualMode;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private Dialog dialog;
    private WebView web;
    private NjustSync sync;
    private TextView statusView;
    private TextView loginButton;
    private LinearLayout header;
    private LinearLayout manualBar;

    private boolean loggedIn;
    private boolean remember;
    private boolean enteredLogin;
    private TextView reload;
    private boolean fillDone;
    private boolean captchaError;
    private boolean loginPollScheduled;
    private boolean closing;
    private boolean finished;
    private int probeToken;

    private NjustImporter(Activity activity, String username, String password,
                          int defaultWeeks, boolean manualMode) {
        this.activity = activity;
        this.username = username == null ? "" : username;
        this.password = password == null ? "" : password;
        this.defaultWeeks = defaultWeeks <= 0 ? 20 : defaultWeeks;
        this.manualMode = manualMode;
    }

    static void login(Activity activity, String username, String password, int defaultWeeks,
                      boolean manual, boolean remember) {
        NjustImporter importer = new NjustImporter(activity, username, password, defaultWeeks, manual);
        importer.remember = remember;
        importer.show();
    }

    /** 手动补读入口：可用已有会话；没会话且传入了非空账号密码时自动填入，登录后留在页面手动读取。 */
    static void startManual(Activity activity, String username, String password, int defaultWeeks) {
        new NjustImporter(activity, username, password, defaultWeeks, true).show();
    }

    interface SessionCallback {
        void onResult(boolean loggedIn);
    }

    /** 用已保存的登录状态静默探一次：还登录着就返回 true，不用再输验证码。 */
    static void probeSession(Activity activity, SessionCallback callback) {
        new SessionProbe(activity, callback).start();
    }

    private static final class SessionProbe {
        private static final long TIMEOUT = 12 * 1000L;
        private static final int MAX_TRIES = 6;

        private final Activity activity;
        private final SessionCallback callback;
        private final Handler handler = new Handler(Looper.getMainLooper());
        private WebView web;
        private int token;
        private int tries;
        private boolean finished;

        SessionProbe(Activity activity, SessionCallback callback) {
            this.activity = activity;
            this.callback = callback;
        }

        void start() {
            web = new WebView(activity);
            NjustPages.configure(web);
            web.setWebViewClient(new WebViewClient() {
                @Override
                public void onPageFinished(WebView view, String url) {
                    if (finished) return;
                    final int t = ++token;
                    handler.postDelayed(() -> {
                        if (!finished && t == token) probe(url);
                    }, 600);
                }
            });
            handler.postDelayed(() -> finish(false), TIMEOUT);
            web.loadUrl(NjustPages.LOGIN_URL);
        }

        private void probe(String url) {
            if (finished || web == null) return;
            web.evaluateJavascript(NjustPages.PROBE_JS, value -> {
                if (finished || web == null) return;
                JSONObject page;
                try {
                    page = new JSONObject(value);
                } catch (Exception e) {
                    page = null;
                }
                if (page != null && page.optBoolean("login", false)) {
                    finish(false);
                    return;
                }
                if (page != null && NjustPages.looksLikeHome(page, url)) {
                    finish(true);
                    return;
                }
                if (++tries < MAX_TRIES) {
                    final int t = ++token;
                    handler.postDelayed(() -> {
                        if (!finished && t == token) probe(url);
                    }, 1200);
                } else {
                    finish(false);
                }
            });
        }

        private void finish(boolean loggedIn) {
            if (finished) return;
            finished = true;
            token++;
            handler.post(() -> {
                handler.removeCallbacksAndMessages(null);
                if (web != null) {
                    web.stopLoading();
                    web.setWebViewClient(null);
                    web.destroy();
                    web = null;
                }
                callback.onResult(loggedIn);
            });
        }
    }

    // ------------------------------------------------------------------ 界面

    private void show() {
        FrameLayout root = new FrameLayout(activity);
        root.setBackgroundColor(C_BG);

        LinearLayout column = new LinearLayout(activity);
        column.setOrientation(LinearLayout.VERTICAL);
        root.addView(column, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        header = new LinearLayout(activity);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setBackgroundColor(C_BAR);

        LinearLayout topBar = new LinearLayout(activity);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(10), dp(8), dp(8), dp(8));
        header.addView(topBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView close = textButton("关闭", false);
        close.setOnClickListener(v -> dismiss());
        topBar.addView(close);

        TextView title = new TextView(activity);
        title.setText("研究生系统");
        title.setTextSize(16f);
        title.setTextColor(C_TEXT);
        title.setGravity(Gravity.CENTER);
        title.setTypeface(android.graphics.Typeface.create("sans-serif-medium",
                android.graphics.Typeface.NORMAL));
        topBar.addView(title, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        reload = textButton("刷新", false);
        reload.setVisibility(View.GONE);
        reload.setOnClickListener(v -> {
            if (web != null && !finished) web.reload();
        });
        topBar.addView(reload);

        loginButton = textButton("登录", true);
        loginButton.setVisibility(View.GONE);
        loginButton.setOnClickListener(v -> {
            if (web == null || finished) return;
            web.evaluateJavascript(
                    "(function(){var b=document.getElementById('btLogin');if(b){b.click();return true;}return false;})()",
                    null);
        });
        topBar.addView(loginButton);

        statusView = new TextView(activity);
        statusView.setTextSize(12f);
        statusView.setTextColor(C_SUB);
        statusView.setPadding(dp(14), dp(2), dp(14), dp(8));
        statusView.setText("正在加载登录页…");
        header.addView(statusView);

        column.addView(header, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        web = new WebView(activity);
        NjustPages.configure(web);
        attachClients(web);
        sync = new NjustSync(web, handler, username, defaultWeeks, new NjustSync.Listener() {
            @Override
            public void onStatus(String text) {
                if (!finished && !closing) setStatus(text);
            }

            @Override
            public void onFinished(NjustSync.SyncResult result) {
            }
        });
        column.addView(web, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        manualBar = new LinearLayout(activity);
        manualBar.setOrientation(LinearLayout.HORIZONTAL);
        manualBar.setGravity(Gravity.CENTER_VERTICAL);
        manualBar.setBackgroundColor(C_BAR);
        manualBar.setPadding(dp(8), dp(6), dp(8), dp(10));
        manualBar.setVisibility(View.GONE);

        TextView readButton = textButton("读取本页", true);
        readButton.setOnClickListener(v -> readCurrentPage());
        manualBar.addView(readButton, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView pickButton = textButton("选择页面", false);
        pickButton.setOnClickListener(v -> showLinkPicker());
        manualBar.addView(pickButton, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        column.addView(manualBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override
            public WindowInsets onApplyWindowInsets(View v, WindowInsets insets) {
                int top;
                int bottom;
                if (Build.VERSION.SDK_INT >= 30) {
                    android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars());
                    top = bars.top;
                    bottom = bars.bottom;
                } else {
                    top = insets.getSystemWindowInsetTop();
                    bottom = insets.getSystemWindowInsetBottom();
                }
                header.setPadding(0, top, 0, 0);
                v.setPadding(0, 0, 0, bottom);
                return insets;
            }
        });

        dialog = new Dialog(activity, android.R.style.Theme_Material_NoActionBar);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(root);
        dialog.setCanceledOnTouchOutside(false);
        dialog.setOnDismissListener(d -> cleanup());
        dialog.show();

        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(C_BG));
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            window.setStatusBarColor(Color.TRANSPARENT);
            window.setNavigationBarColor(C_BG);
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            if (Build.VERSION.SDK_INT >= 30) {
                window.setDecorFitsSystemWindows(false);
                window.setStatusBarContrastEnforced(false);
                window.setNavigationBarContrastEnforced(false);
            }
            window.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
        root.requestApplyInsets();

        web.loadUrl(NjustPages.LOGIN_URL);
    }

    private void attachClients(WebView view) {
        view.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageStarted(WebView v, String url, Bitmap favicon) {
                if (finished || closing || v != web) return;
                probeToken++;
                reload.setVisibility(View.GONE);
                fillDone = false;
                captchaError = false;
                loginPollScheduled = false;
                if (url != null && url.contains("ReLogin")) {
                    loggedIn = false;
                    setManualVisible(false);
                }
                if (!loggedIn) setStatus("正在加载…");
            }

            @Override
            public void onPageFinished(WebView v, String url) {
                if (finished || v != web) return;
                loginPollScheduled = false;
                final int token = ++probeToken;
                handler.postDelayed(() -> {
                    if (!isAlive() || token != probeToken) return;
                    probe(url);
                }, 550);
            }

            @Override
            public void onReceivedError(WebView v, WebResourceRequest request,
                                        WebResourceError error) {
                if (finished || v != web) return;
                if (request != null && request.isForMainFrame()) {
                    reload.setVisibility(View.VISIBLE);
                    setStatus("加载失败，请检查网络后点“刷新”");
                }
            }
        });

        view.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onJsAlert(WebView v, String url, String message, final JsResult result) {
                if (finished || v != web) { result.cancel(); return true; }
                if (closing || activity.isFinishing() || activity.isDestroyed()) {
                    result.cancel();
                    return true;
                }
                new AlertDialog.Builder(activity, R.style.DarkDialog)
                        .setMessage(message)
                        .setPositiveButton("知道了", (d, w) -> {
                            if (!finished && web != null) result.confirm();
                        })
                        .setOnCancelListener(d -> {
                            if (!finished && web != null) result.cancel();
                        })
                        .show();
                return true;
            }
        });
    }

    // ------------------------------------------------------------------ 登录

    private boolean isAlive() {
        return !finished && !closing && web != null && dialog != null && dialog.isShowing()
                && !activity.isFinishing() && !activity.isDestroyed();
    }

    private boolean hasCredentials() {
        return !username.isEmpty() || !password.isEmpty();
    }

    private boolean hasBothCredentials() {
        return !username.isEmpty() && !password.isEmpty();
    }

    private void probe(String url) {
        if (!isAlive()) return;
        WebView view = web;
        final int token = probeToken;
        view.evaluateJavascript(NjustPages.PROBE_JS, value -> {
            if (!isAlive() || token != probeToken) return;
            try {
                if (value == null || value.equals("null") || value.isEmpty()) {
                    setStatus("等待页面加载…");
                    return;
                }
                JSONObject page = new JSONObject(value);
                String text = page.optString("text", "");

                if (page.optBoolean("login", false)) {
                    loggedIn = false;
                    enteredLogin = isOfficialOrigin(view.getUrl());
                    setLoginVisible(enteredLogin);
                    setManualVisible(false);
                    boolean error = looksLikeCaptchaError(text);
                    if (error && !captchaError) fillDone = false;
                    captchaError = error;
                    if (enteredLogin && !fillDone && hasCredentials()) fillLoginForm();
                    if (error) {
                        setStatus("验证码不正确，请重新输入 4 位验证码");
                    } else if (enteredLogin && hasBothCredentials()) {
                        setStatus("请核对账号，输入验证码后点“登录”");
                    } else {
                        setStatus("请填写账号、密码和验证码后点“登录”");
                    }
                    // 兼容 UpdatePanel 异步登录：页面不一定触发 onPageFinished，轮询探测
                    if (!loginPollScheduled) {
                        loginPollScheduled = true;
                        handler.postDelayed(() -> {
                            if (token != probeToken) return;
                            loginPollScheduled = false;
                            if (isAlive() && !loggedIn) probe(url);
                        }, 1600);
                    }
                    return;
                }

                if (loggedIn) return;

                if (NjustPages.looksLikeHome(page, view.getUrl())) {
                    onLoggedIn();
                } else {
                    reload.setVisibility(View.VISIBLE);
                    setStatus("等待登录完成…");
                }
            } catch (Exception e) {
                setStatus("等待页面加载…");
            }
        });
    }

    private void onLoggedIn() {
        if (loggedIn || finished || closing) return;
        loggedIn = true;
        fillDone = true;
        setLoginVisible(false);
        CookieManager.getInstance().flush();
        if (enteredLogin && hasBothCredentials()) {
            // 用户取消或验证失败时不写入本次输入。
            if (!new Prefs(activity).saveLogin(username, remember ? password : "")) {
                toast("设备无法加密保存密码，仅用于本次登录");
            }
            enteredLogin = false;
        }

        if (manualMode) {
            // 手动补读：留在本页，不启动也不重复触发后台同步
            setManualVisible(true);
            setStatus("已登录，可点「读取本页」或「选择页面」");
            return;
        }

        if (NjustSyncService.isRunning()) {
            closing = true;
            toast("后台正在同步");
            closeSoon();
            return;
        }
        try {
            NjustSyncService.start(activity, username, defaultWeeks);
        } catch (Exception e) {
            // 启动失败：留在页面，允许手动补读
            setManualVisible(true);
            setStatus("后台同步启动失败，可点「读取本页」手动读取");
            return;
        }
        closing = true;
        toast("登录成功，正在后台同步");
        closeSoon();
    }

    private void closeSoon() {
        handler.post(() -> {
            if (!finished) dismiss();
        });
    }

    private void fillLoginForm() {
        if (!isAlive()) return;
        final WebView view = web;
        if (view == null || !isOfficialOrigin(view.getUrl())) return;
        String user = username.isEmpty() ? "\"\"" : quote(username);
        String pass = password.isEmpty() ? "\"\"" : quote(password);
        String js = "(function(){"
                + "if(location.origin!=='" + OFFICIAL_ORIGIN + "')return false;"
                + "if(location.protocol!=='https:'||location.hostname!=='gsmis.njust.edu.cn'"
                + "||(location.port&&location.port!=='443'))return false;"
                + "var u=document.getElementById('UserName');"
                + "var p=document.getElementById('PassWord');"
                + "if(!u||!p||(u.value&&u.value!==" + user + "))return false;"
                + "function set(el,v){if(!el||!v||el.value)return false;"
                + "try{el.value=v;"
                + "el.dispatchEvent(new Event('input',{bubbles:true}));"
                + "el.dispatchEvent(new Event('change',{bubbles:true}));"
                + "}catch(e){}return true;}"
                + "set(u," + user + ");"
                + "set(p," + pass + ");"
                + "var c=document.getElementById('ValidateCode');"
                + "if(c&&u.value&&p.value&&!c.value&&document.activeElement===document.body)c.focus();"
                + "return true;})()";
        final int token = probeToken;
        view.evaluateJavascript(js, value -> {
            if (!isAlive() || token != probeToken) return;
            if ("true".equals(value)) fillDone = true;
        });
    }

    private static String quote(String text) {
        return JSONObject.quote(text);
    }

    private static boolean isOfficialOrigin(String url) {
        if (url == null) return false;
        try {
            Uri uri = Uri.parse(url);
            int port = uri.getPort();
            return "https".equalsIgnoreCase(uri.getScheme())
                    && "gsmis.njust.edu.cn".equalsIgnoreCase(uri.getHost())
                    && (port == -1 || port == 443);
        } catch (Exception e) {
            return false;
        }
    }

    // ------------------------------------------------------------------ 手动补读

    private void readCurrentPage() {
        if (!isAlive() || sync == null || !loggedIn) return;
        final NjustSync current = sync;
        setStatus("正在读取当前页面…");
        current.readCurrentPage(got -> {
            if (!isAlive() || sync == null) return;
            if (!got) {
                setStatus("这一页没有识别到课表、考试或成绩数据。");
                return;
            }
            String saved = SchoolStore.save(activity, current.result());
            broadcast(saved);
            setStatus("已保存：" + saved + "，可继续打开其他页面读取");
        });
    }

    private void showLinkPicker() {
        if (!isAlive() || sync == null || !loggedIn) return;
        final NjustSync current = sync;
        current.collectLinks(() -> {
            if (!isAlive() || sync == null) return;
            final List<NjustPages.Link> links = current.links();
            if (links.isEmpty()) {
                setStatus("没有找到可用菜单，请手动打开页面后点「读取本页」");
                return;
            }
            final List<NjustPages.Link> shown = new ArrayList<>(links);
            if (shown.size() > 60) shown.subList(60, shown.size()).clear();
            String[] items = new String[shown.size()];
            for (int i = 0; i < shown.size(); i++) items[i] = shown.get(i).text;

            new AlertDialog.Builder(activity, R.style.DarkDialog)
                    .setTitle("选择要读取的页面")
                    .setItems(items, (d, which) -> {
                        if (!isAlive() || sync == null) return;
                        final NjustPages.Link link = shown.get(which);
                        setStatus("正在打开「" + link.text + "」，加载好后点「读取本页」");
                        current.navigate(link, how -> {
                            if (!isAlive()) return;
                            if ("none".equals(how)) {
                                setStatus("没能打开「" + link.text + "」，请手动操作后点「读取本页」");
                            }
                        });
                    })
                    .setNegativeButton("取消", null)
                    .show();
        });
    }

    private void broadcast(String summary) {
        Intent intent = new Intent(NjustSyncService.ACTION_DONE)
                .setPackage(activity.getPackageName());
        intent.putExtra(NjustSyncService.EXTRA_SUMMARY, summary);
        activity.sendBroadcast(intent);
    }

    // ------------------------------------------------------------------ 杂项

    private static boolean looksLikeCaptchaError(String text) {
        if (text == null) return false;
        return text.contains("验证码") && (text.contains("错误") || text.contains("不正确")
                || text.contains("重新输入"));
    }

    private void setStatus(String text) {
        if (!finished && statusView != null) statusView.setText(text);
    }

    private void setLoginVisible(boolean visible) {
        if (loginButton != null) {
            loginButton.setVisibility(visible ? View.VISIBLE : View.GONE);
        }
    }

    private void setManualVisible(boolean visible) {
        if (manualBar != null) {
            manualBar.setVisibility(visible ? View.VISIBLE : View.GONE);
        }
    }

    private void toast(String text) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        Toast.makeText(activity, text, Toast.LENGTH_SHORT).show();
    }

    private void dismiss() {
        Dialog d = dialog;
        if (d != null && d.isShowing()) d.dismiss();
    }

    private void cleanup() {
        if (finished) return;
        finished = true;
        closing = true;
        probeToken++;
        handler.removeCallbacksAndMessages(null);
        if (sync != null) {
            NjustSync s = sync;
            sync = null;
            s.cancel();
        }
        WebView w = web;
        web = null;
        if (w != null) {
            if (w.getParent() instanceof ViewGroup) ((ViewGroup) w.getParent()).removeView(w);
            w.stopLoading();
            w.setWebViewClient(null);
            w.setWebChromeClient(null);
            w.destroy();
        }
        dialog = null;
    }

    private TextView textButton(String text, boolean accent) {
        TextView v = new TextView(activity);
        v.setText(text);
        v.setTextSize(14f);
        v.setTextColor(accent ? C_ACCENT : C_SUB);
        v.setTypeface(android.graphics.Typeface.create("sans-serif-medium",
                android.graphics.Typeface.NORMAL));
        v.setPadding(dp(12), dp(8), dp(12), dp(8));
        v.setMinHeight(dp(40));
        v.setGravity(Gravity.CENTER);
        v.setClickable(true);
        return v;
    }

    private int dp(float v) {
        return Math.round(android.util.TypedValue.applyDimension(
                android.util.TypedValue.COMPLEX_UNIT_DIP, v,
                activity.getResources().getDisplayMetrics()));
    }
}
