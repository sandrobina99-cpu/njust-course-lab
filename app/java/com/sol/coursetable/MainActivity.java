package com.sol.coursetable;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.app.Dialog;
import android.app.ProgressDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.NumberPicker;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class MainActivity extends Activity {

    private static final int REQ_PICK = 41;
    private static final int REQ_AI_IMAGE = 42;
    private static final int REQ_NOTIFY = 43;
    private static final int REQ_INSTALL_PERMISSION = 44;

    private ReleaseInfo awaitingPermission;
    private ApkDownload download;
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

    private static final int C_TEXT = 0xFFFFFFFF;
    private static final int C_SUB = 0xFFE9F2FF;
    private static final int C_ACCENT = 0xFFB3F7FF;
    private static final int C_DIM = 0xFFE0EBFF;

    private Prefs prefs;
    private ImageView bgView;
    private View photoShade;
    private LinearLayout content;
    private FrameLayout pageHost;
    private PageTransition transition;
    private ScrollView overview;
    private LinearLayout gradeDetail;
    private String selectedTerm;
    private GradeBook book;
    private List<Grade> indexedGrades;
    private LinearLayout pageTable, pageApps, pageProfile;
    private LiquidNav nav;
    private GlassBackdrop glass;
    private LinearLayout appsList, profileList;
    private TimetableGrid grid;
    private TextView titleView, weekView, weekBadge, filterChip;
    private final ImageView[] navIcons = new ImageView[3];
    private final TextView[] navLabels = new TextView[3];

    private List<Course> courses = CourseData.create();
    private List<Exam> exams = new ArrayList<>();
    private List<Grade> grades = new ArrayList<>();
    private int page = 1;
    private int week = 1;
    private int lastAutoWeek = 0;
    private boolean syncReceiverRegistered;
    private boolean njustProbing;
    private int expandedGroup;
    private PackageInfo installed;
    private boolean checkingUpdate;
    private TextView updateAction;
    private long lastSync;
    private boolean resumed;
    private boolean deferredLogin;
    private boolean deferredManual;
    private final Runnable refreshAgenda = new Runnable() {
        @Override public void run() {
            if (resumed && page == 0) {
                rebuildAppsPage();
                appsList.postDelayed(this, 60000);
            }
        }
    };
    private Bitmap bgSource;
    private String bgSourceKey;

    // ------------------------------------------------------------------ 生命周期

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        try {
            installed = getPackageManager().getPackageInfo(getPackageName(), 0);
        } catch (PackageManager.NameNotFoundException e) {
            throw new IllegalStateException(e);
        }
        UpdateInstaller.cleanCache(this);
        if (savedInstanceState != null) {
            awaitingPermission = (ReleaseInfo) savedInstanceState.getSerializable("updatePermission");
        }
        prefs = new Prefs(this);
        prefs.migrateLogin();
        lastSync = prefs.lastSync();
        setupWindow();
        loadSchedule();
        loadSchoolData();
        buildUi();

        week = currentWeek();
        lastAutoWeek = week;

        grid.setCourses(courses);
        grid.setSemester(prefs.totalWeeks(), prefs.startEpochDay());
        grid.setToday(LocalDate.now().getDayOfWeek().getValue(), currentWeek());
        grid.setShowNonCurrent(prefs.showNonCurrent());

        updateHeader();
        applyBackground();
        selectPage(1);
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        if (download != null) download.deliver();
        if (lastSync != prefs.lastSync()) refreshFromPrefs(null);
        if (deferredLogin) {
            deferredLogin = false;
            showNjustSync(deferredManual);
        }
        int now = currentWeek();
        if (week == lastAutoWeek) week = now;
        lastAutoWeek = now;
        if (grid != null) {
            grid.setSemester(prefs.totalWeeks(), prefs.startEpochDay());
            grid.setToday(LocalDate.now().getDayOfWeek().getValue(), now);
            updateHeader();
        }
        if (page == 0) refreshAgenda.run();
        if (page == 2) rebuildProfilePage();
        syncReminders();
        if (!syncReceiverRegistered) {
            IntentFilter filter = new IntentFilter(NjustSyncService.ACTION_DONE);
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(syncReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
            } else {
                registerReceiver(syncReceiver, filter);
            }
            syncReceiverRegistered = true;
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        transition.finish();
        nav.finishMotion();
        resumed = false;
        appsList.removeCallbacks(refreshAgenda);
        if (syncReceiverRegistered) {
            unregisterReceiver(syncReceiver);
            syncReceiverRegistered = false;
        }
    }

    @Override protected void onDestroy() {
        if (download != null) download.cancel();
        super.onDestroy();
    }

    private void syncReminders() {
        ReminderScheduler.sync(this, prefs, courses);
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (page == 0 && gradeDetail.getVisibility() == View.VISIBLE) {
            closeGradesPage();
        } else if (page != 1) {
            selectPage(1);
        } else if (filterChip.getVisibility() == View.VISIBLE) {
            applyFilter(null, null);
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_INSTALL_PERMISSION) {
            ReleaseInfo release = awaitingPermission;
            awaitingPermission = null;
            if (release != null && getPackageManager().canRequestPackageInstalls()) {
                requestDownload(release);
            } else {
                toast("未获得安装权限，已取消更新");
            }
            return;
        }
        if (requestCode == REQ_PICK && resultCode == RESULT_OK && data != null && data.getData() != null) {
            Uri uri = data.getData();
            try {
                getContentResolver().takePersistableUriPermission(
                        uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Exception ignored) {
            }
            Bitmap bmp = decodeUri(uri, 2400);
            if (bmp == null) {
                toast("图片读取失败，换一张试试");
                return;
            }
            String sourcePath = saveSourceImage(bmp);
            if (sourcePath != null) prefs.setBgSourcePath(sourcePath);
            openCropper(bmp);
        }

        if (requestCode == REQ_AI_IMAGE && resultCode == RESULT_OK && data != null && data.getData() != null) {
            Bitmap bmp = decodeUri(data.getData(), 1600);
            if (bmp == null) {
                toast("图片读取失败，换一张试试");
                return;
            }
            startAiRecognition(bmp);
        }
    }

    /** 首次进入时加载课表 JSON，没有则写入内置课表。 */
    private void loadSchedule() {
        String json = prefs.schedule();
        if (json != null) {
            try {
                applyData(ScheduleJson.parse(json), false);
                return;
            } catch (Exception ignored) {
                // 数据损坏时退回内置课表
            }
        }
        courses = CourseData.create();
        try {
            prefs.setSchedule(ScheduleJson.export(prefs, courses));
        } catch (Exception ignored) {
        }
    }

    /** 读取上次同步下来的考试安排和成绩。 */
    private void loadSchoolData() {
        exams = Exam.parse(prefs.exams());
        grades = prefs.loadGrades();
    }

    private void applyData(ScheduleJson.Data d, boolean persist) {
        courses = d.courses;
        // 已落盘的课表只加载课程，避免旧 JSON 恢复已编辑的学期、学号。
        if (persist) {
            if (d.title != null && !d.title.isEmpty()) prefs.setTitle(d.title);
            if (d.studentId != null && !d.studentId.isEmpty()) prefs.setStudentId(d.studentId);
            if (d.start != null) prefs.setStartEpochDay((int) d.start.toEpochDay());
            if (d.weeks > 0) prefs.setTotalWeeks(d.weeks);
            try {
                prefs.setSchedule(ScheduleJson.export(prefs, courses));
            } catch (Exception ignored) {
            }
        }
        if (grid != null) {
            grid.setCourses(courses);
            grid.setSemester(prefs.totalWeeks(), prefs.startEpochDay());
            if (week == lastAutoWeek) week = currentWeek();
            week = Math.max(1, Math.min(prefs.totalWeeks(), week));
            grid.setToday(LocalDate.now().getDayOfWeek().getValue(), currentWeek());
            updateHeader();
            lastAutoWeek = currentWeek();
        }
        if (page == 0) rebuildAppsPage();
        if (page == 2) rebuildProfilePage();
        applyFilter(null, null);
        if (persist) syncReminders();
    }

    // ------------------------------------------------------------------ 窗口与骨架

    @SuppressWarnings("deprecation")
    private void setupWindow() {
        Window w = getWindow();
        w.setBackgroundDrawable(new ColorDrawable(getColor(R.color.bg)));
        w.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        w.setStatusBarColor(Color.TRANSPARENT);
        w.setNavigationBarColor(0x33000000);
        if (Build.VERSION.SDK_INT >= 29) {
            w.setStatusBarContrastEnforced(false);
            w.setNavigationBarContrastEnforced(false);
        }
        if (Build.VERSION.SDK_INT >= 30) {
            w.setDecorFitsSystemWindows(false);
        }
        w.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }

    private void buildUi() {
        FrameLayout root = new FrameLayout(this);

        bgView = new ImageView(this);
        bgView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        glass = new GlassBackdrop(bgView);
        root.addView(bgView, new FrameLayout.LayoutParams(MATCH, MATCH));

        photoShade = new View(this);
        photoShade.setBackgroundColor(0xA6070D26);
        root.addView(photoShade, new FrameLayout.LayoutParams(MATCH, MATCH));

        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        root.addView(content, new FrameLayout.LayoutParams(MATCH, MATCH));

        pageHost = new FrameLayout(this) {
            @Override public boolean onInterceptTouchEvent(android.view.MotionEvent e) {
                return transition.isRunning() || super.onInterceptTouchEvent(e);
            }
            @Override public boolean onTouchEvent(android.view.MotionEvent e) {
                return transition.isRunning() || super.onTouchEvent(e);
            }
        };
        content.addView(pageHost, new LinearLayout.LayoutParams(MATCH, 0, 1f));

        pageTable = buildTablePage();
        pageApps = buildAppsPage();
        pageProfile = buildProfilePage();
        pageHost.addView(pageApps, new FrameLayout.LayoutParams(MATCH, MATCH));
        pageHost.addView(pageTable, new FrameLayout.LayoutParams(MATCH, MATCH));
        pageHost.addView(pageProfile, new FrameLayout.LayoutParams(MATCH, MATCH));
        transition = new PageTransition(pageHost);

        nav = buildNav();
        LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(MATCH, dp(56));
        np.leftMargin = np.rightMargin = dp(10);
        np.topMargin = dp(8);
        np.bottomMargin = dp(7);
        content.addView(nav, np);

        setContentView(root);
        applyInsets(root);
        root.requestApplyInsets();
    }

    private void applyInsets(View root) {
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
                content.setPadding(dp(7), top, dp(7), bottom);
                return insets;
            }
        });
    }

    // ------------------------------------------------------------------ 课表页

    private LinearLayout buildTablePage() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);

        col.addView(buildHeaderCard(), new LinearLayout.LayoutParams(MATCH, dp(55)));

        grid = new TimetableGrid(this);
        grid.setBackground(glass.surface(grid, GlassSurface.TABLE, 19));
        grid.setListener(new TimetableGrid.Listener() {
            @Override
            public void onCourseClick(Course course) {
                showCourse(course);
            }

            @Override
            public void onWeekChanged(int newWeek) {
                week = newWeek;
                updateHeader();
            }
        });
        col.addView(grid, new LinearLayout.LayoutParams(MATCH, 0, 1f));
        return col;
    }

    private LinearLayout buildHeaderCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(7), 0, 0, 0);
        LinearLayout weekBox = new LinearLayout(this);
        weekBox.setGravity(Gravity.CENTER_VERTICAL);
        weekBox.setBackground(ripple(12));
        weekBox.setOnClickListener(v -> showWeekPicker());
        weekView = pageTitle("");
        weekView.setTextSize(21);
        weekView.setPadding(dp(2), 0, 0, 0);
        weekView.setSingleLine();
        weekBox.addView(weekView);
        ImageView arrow = new ImageView(this);
        arrow.setImageResource(R.drawable.ic_chevron);
        arrow.setColorFilter(C_TEXT);
        weekBox.addView(arrow, new LinearLayout.LayoutParams(dp(20), dp(20)));
        card.addView(weekBox, new LinearLayout.LayoutParams(WRAP, dp(48)));

        FrameLayout middle = new FrameLayout(this);
        card.addView(middle, new LinearLayout.LayoutParams(0, MATCH, 1f));
        titleView = new TextView(this);
        titleView.setPadding(dp(7), 0, 0, 0);
        titleView.setTextColor(C_SUB);
        titleView.setTextSize(12);
        titleView.setGravity(Gravity.CENTER_VERTICAL);
        titleView.setSingleLine();
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        middle.addView(titleView, new FrameLayout.LayoutParams(MATCH, MATCH));

        filterChip = textButton("", true);
        filterChip.setSingleLine();
        filterChip.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        filterChip.setTextSize(12);
        filterChip.setBackground(surface(0xD40E2554, 0xD0272763, 16));
        filterChip.setPadding(dp(9), dp(8), dp(9), dp(8));
        filterChip.setVisibility(View.GONE);
        filterChip.setOnClickListener(v -> applyFilter(null, null));
        middle.addView(filterChip, new FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER));

        weekBadge = textButton("回本周", true);
        weekBadge.setTextSize(12);
        weekBadge.setTextColor(C_TEXT);
        weekBadge.setPadding(dp(6), 0, dp(6), 0);
        weekBadge.setGravity(Gravity.CENTER);
        weekBadge.setOnClickListener(v -> goToday());
        card.addView(weekBadge, new LinearLayout.LayoutParams(WRAP, dp(48)));

        ImageView search = new ImageView(this);
        search.setImageResource(R.drawable.ic_search);
        search.setContentDescription("搜索课程");
        search.setForeground(ripple(24));
        search.setBackground(new android.graphics.drawable.InsetDrawable(
                glass.surface(search, GlassSurface.CARD, 20), dp(5)));
        search.setPadding(dp(13), dp(13), dp(13), dp(13));
        search.setOnClickListener(v -> showSearchDialog());
        card.addView(search, new LinearLayout.LayoutParams(dp(48), dp(48)));
        return card;
    }

    private void updateHeader() {
        if (titleView == null) return;
        titleView.setText(prefs.title());
        weekView.setText("第 " + week + " 周");
        weekBadge.setVisibility(week == currentWeek() ? View.GONE : View.VISIBLE);
        grid.setWeek(week);
    }

    private int currentWeek() {
        long days = LocalDate.now().toEpochDay() - prefs.startEpochDay();
        int w = (int) Math.floor(days / 7.0) + 1;
        return Math.max(1, Math.min(prefs.totalWeeks(), w));
    }

    /** 某一天属于第几教学周，不做边界裁剪 */
    private int weekOfDate(LocalDate d) {
        long days = d.toEpochDay() - prefs.startEpochDay();
        return (int) Math.floor(days / 7.0) + 1;
    }

    private void goToday() {
        week = currentWeek();
        updateHeader();
        if (grid != null) grid.scrollToTop();
    }

    private void showWeekPicker() {
        int total = prefs.totalWeeks();
        LocalDate start = LocalDate.ofEpochDay(prefs.startEpochDay());
        int current = currentWeek();
        final String[] items = new String[total];
        for (int i = 0; i < total; i++) {
            LocalDate monday = start.plusDays(i * 7L);
            items[i] = String.format(Locale.US, "第 %d 周    %s - %s%s",
                    i + 1, md(monday), md(monday.plusDays(6)), (i + 1 == current) ? "   · 本周" : "");
        }
        new AlertDialog.Builder(this, R.style.DarkDialog)
                .setTitle("选择周次")
                .setSingleChoiceItems(items, week - 1, (d, which) -> {
                    week = which + 1;
                    updateHeader();
                    d.dismiss();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void showCourse(Course c) {
        final Dialog dlg = new Dialog(this, R.style.DarkDialog);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout sheet = new LinearLayout(this);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setBackground(getDrawable(R.drawable.dialog_bg));
        sheet.setPadding(dp(20), dp(12), dp(20), dp(18));

        View handle = new View(this);
        GradientDrawable handleBg = new GradientDrawable();
        handleBg.setColor(0x40FFFFFF);
        handleBg.setCornerRadius(dp(3));
        handle.setBackground(handleBg);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(dp(40), dp(5));
        hlp.gravity = Gravity.CENTER_HORIZONTAL;
        hlp.bottomMargin = dp(16);
        sheet.addView(handle, hlp);

        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);

        View bar = new View(this);
        GradientDrawable barBg = new GradientDrawable();
        barBg.setColor(TimetableGrid.courseTint(c.color));
        barBg.setCornerRadius(dp(3));
        bar.setBackground(barBg);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(6), dp(40));
        blp.rightMargin = dp(12);
        titleRow.addView(bar, blp);

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);

        TextView name = new TextView(this);
        name.setText(c.name);
        name.setTextSize(19f);
        name.setTextColor(C_TEXT);
        name.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        titleCol.addView(name);

        String sub = joinText(c.clazz, c.teacher);
        if (!sub.isEmpty()) {
            TextView subView = new TextView(this);
            subView.setText(sub);
            subView.setTextSize(12.5f);
            subView.setTextColor(C_SUB);
            subView.setPadding(0, dp(3), 0, 0);
            titleCol.addView(subView);
        }
        titleRow.addView(titleCol, new LinearLayout.LayoutParams(0, WRAP, 1f));
        sheet.addView(titleRow);

        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(MATCH, WRAP);
        rowLp.topMargin = dp(14);
        sheet.addView(infoRow("地点", c.room.isEmpty() ? "未填写" : c.room), rowLp);
        sheet.addView(infoRow("时间", c.dayText() + "  " + TimetableGrid.PERIOD_TIME[c.start - 1]
                + " - " + TimetableGrid.periodEndTime(c.end)), rowLp);
        sheet.addView(infoRow("节次", "第 " + c.start + (c.end == c.start ? "" : "-" + c.end) + " 节"), rowLp);
        sheet.addView(infoRow("周次", c.weeksText()), rowLp);

        TextView close = textButton("关闭", true);
        close.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(MATCH, WRAP);
        clp.topMargin = dp(18);
        sheet.addView(close, clp);
        close.setOnClickListener(v -> dlg.dismiss());

        ScrollView detail = new ScrollView(this);
        detail.setPadding(dp(8), 0, dp(8), dp(8));
        detail.addView(sheet, new FrameLayout.LayoutParams(MATCH, WRAP));
        dlg.setContentView(detail);
        dlg.setCanceledOnTouchOutside(true);
        dlg.show();

        if (android.animation.ValueAnimator.areAnimatorsEnabled()) {
            sheet.setTranslationY(dp(20));
            sheet.animate().translationY(0).setDuration(190)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
        }
        Window win = dlg.getWindow();
        if (win != null) {
            win.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            win.setGravity(Gravity.BOTTOM);
            win.setLayout(MATCH, WRAP);
        }
    }

    private View infoRow(String label, String value) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        TextView l = new TextView(this);
        l.setText(label);
        l.setTextSize(12.5f);
        l.setTextColor(C_DIM);
        row.addView(l, new LinearLayout.LayoutParams(dp(48), WRAP));

        TextView v = new TextView(this);
        v.setText(value);
        v.setTextSize(14f);
        v.setTextColor(C_TEXT);
        row.addView(v, new LinearLayout.LayoutParams(0, WRAP, 1f));
        return row;
    }

    private static String joinText(String a, String b) {
        boolean hasA = a != null && !a.isEmpty();
        boolean hasB = b != null && !b.isEmpty();
        if (hasA && hasB) return a + " · " + b;
        return hasA ? a : (hasB ? b : "");
    }

    // ------------------------------------------------------------------ 搜索与筛选

    private void showSearchDialog() {
        final EditText et = aiEditText("", false, "课程名 / 教师 / 地点");
        et.setInputType(android.text.InputType.TYPE_CLASS_TEXT);
        final LinearLayout results = new LinearLayout(this);
        results.setOrientation(LinearLayout.VERTICAL);

        ScrollView sc = new ScrollView(this);
        sc.addView(results, new FrameLayout.LayoutParams(MATCH, WRAP));

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(4), dp(20), 0);
        box.addView(et);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(MATCH, dp(280));
        slp.topMargin = dp(10);
        box.addView(sc, slp);

        final AlertDialog dlg = new AlertDialog.Builder(this, R.style.DarkDialog)
                .setTitle("搜索课程")
                .setView(box)
                .setNegativeButton("关闭", null)
                .create();

        et.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                fillSearchResults(results, s.toString().trim(), dlg);
            }
        });

        dlg.show();
        fillSearchResults(results, "", dlg);
    }

    private void fillSearchResults(LinearLayout container, String query, final AlertDialog dlg) {
        container.removeAllViews();
        String q = query.toLowerCase(Locale.US);

        Map<String, List<Course>> groups = new LinkedHashMap<>();
        for (Course c : courses) {
            if (!q.isEmpty() && !matchesQuery(c, q)) continue;
            String key = TimetableGrid.keyOf(c);
            List<Course> group = groups.get(key);
            if (group == null) {
                group = new ArrayList<>();
                groups.put(key, group);
            }
            group.add(c);
        }

        if (groups.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("没有匹配的课程");
            empty.setTextSize(13f);
            empty.setTextColor(C_SUB);
            empty.setPadding(dp(4), dp(14), dp(4), dp(14));
            container.addView(empty);
            return;
        }

        for (Map.Entry<String, List<Course>> entry : groups.entrySet()) {
            final List<Course> group = entry.getValue();
            final Course first = group.get(0);

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(4), dp(10), dp(4), dp(10));
            row.setBackground(ripple(dp(0)));
            row.setOnClickListener(v -> {
                applyFilter(entry.getKey(), first.name);
                dlg.dismiss();
            });

            View bar = new View(this);
            GradientDrawable barBg = new GradientDrawable();
            barBg.setColor(TimetableGrid.courseTint(first.color));
            barBg.setCornerRadius(dp(2));
            bar.setBackground(barBg);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(4), dp(32));
            blp.rightMargin = dp(12);
            row.addView(bar, blp);

            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            row.addView(col, new LinearLayout.LayoutParams(0, WRAP, 1f));

            TextView name = new TextView(this);
            name.setText(first.name);
            name.setTextSize(14.5f);
            name.setTextColor(C_TEXT);
            name.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            col.addView(name);

            StringBuilder sub = new StringBuilder();
            sub.append(joinText(first.teacher, first.room));
            if (sub.length() > 0) sub.append(" · ");
            if (group.size() > 1) {
                sub.append("共 ").append(group.size()).append(" 段课");
            } else {
                sub.append(first.dayText()).append(" 第")
                        .append(first.start)
                        .append(first.end == first.start ? "" : "-" + first.end)
                        .append("节");
            }
            TextView subView = new TextView(this);
            subView.setText(sub.toString());
            subView.setTextSize(11.5f);
            subView.setTextColor(C_SUB);
            subView.setPadding(0, dp(3), 0, 0);
            col.addView(subView);

            container.addView(row, new LinearLayout.LayoutParams(MATCH, WRAP));
        }
    }

    private static boolean matchesQuery(Course c, String q) {
        return c.name.toLowerCase(Locale.US).contains(q)
                || c.teacher.toLowerCase(Locale.US).contains(q)
                || c.room.toLowerCase(Locale.US).contains(q)
                || c.clazz.toLowerCase(Locale.US).contains(q);
    }

    private void applyFilter(String key, String label) {
        if (grid != null) grid.setHighlight(key);
        if (filterChip == null) return;
        if (key == null) {
            titleView.setVisibility(View.VISIBLE);
            filterChip.setVisibility(View.GONE);
            return;
        }
        titleView.setVisibility(View.GONE);
        filterChip.setText(label + "  ×");
        filterChip.setContentDescription("取消筛选 " + label);
        filterChip.setVisibility(View.VISIBLE);
        if (!hasCourseInWeek(key, week)) {
            int target = firstWeekWith(key);
            if (target > 0) {
                week = target;
                updateHeader();
            }
        }
    }

    private boolean hasCourseInWeek(String key, int w) {
        for (Course c : courses) {
            if (TimetableGrid.keyOf(c).equals(key) && c.inWeek(w)) return true;
        }
        return false;
    }

    private int firstWeekWith(String key) {
        for (int w = 1; w <= prefs.totalWeeks(); w++) {
            if (hasCourseInWeek(key, w)) return w;
        }
        return 0;
    }

    // ------------------------------------------------------------------ 应用页

    private LinearLayout buildAppsPage() {
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        sv.setVerticalScrollBarEnabled(false);
        sv.setOnScrollChangeListener((v, x, y, oldX, oldY) -> GlassBackdrop.repaint(v));
        sv.setClipToPadding(false);
        appsList = new LinearLayout(this);
        appsList.setOrientation(LinearLayout.VERTICAL);
        appsList.setPadding(dp(4), dp(10), dp(4), dp(22));
        sv.addView(appsList, new FrameLayout.LayoutParams(MATCH, WRAP));
        LinearLayout wrap = new LinearLayout(this);
        overview = sv;
        wrap.addView(overview, new LinearLayout.LayoutParams(MATCH, MATCH));
        gradeDetail = new LinearLayout(this);
        gradeDetail.setOrientation(LinearLayout.VERTICAL);
        gradeDetail.setPadding(dp(4), dp(10), dp(4), 0);
        gradeDetail.setVisibility(View.GONE);
        wrap.addView(gradeDetail, new LinearLayout.LayoutParams(MATCH, MATCH));
        return wrap;
    }

    private void rebuildAppsPage() {
        if (appsList == null) return;
        appsList.removeAllViews();
        appsList.addView(pageTitle("概览"));
        appsList.addView(nextClassCard(), cardLp());

        LocalDate today = LocalDate.now();
        int curWeek = currentWeek();
        List<Course> todays = new ArrayList<>();
        for (Course c : courses) {
            if (c.day == today.getDayOfWeek().getValue() && c.inWeek(curWeek)) todays.add(c);
        }
        todays.sort((a, b) -> Integer.compare(a.start, b.start));

        LinearLayout todayCard = card();
        todayCard.addView(cardHeader("今天 · " + today.getMonthValue() + "月"
                + today.getDayOfMonth() + "日 " + weekday(today)));

        if (todays.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("今天没有课程");
            empty.setTextSize(13f);
            empty.setTextColor(C_SUB);
            empty.setPadding(dp(16), dp(6), dp(16), dp(18));
            todayCard.addView(empty);
        } else {
            for (Course c : todays) todayCard.addView(courseRow(c));
        }
        appsList.addView(todayCard, cardLp());

        int count = 0;
        Set<String> names = new HashSet<>();
        for (Course c : courses) {
            if (c.inWeek(curWeek)) {
                count++;
                names.add(c.name);
            }
        }

        LinearLayout statCard = card();
        statCard.addView(cardHeader("本周概览 · 第 " + curWeek + " 周"));
        LinearLayout statRow = new LinearLayout(this);
        statRow.setOrientation(LinearLayout.HORIZONTAL);
        statRow.setPadding(dp(16), dp(4), dp(16), dp(18));
        statRow.addView(statBlock(String.valueOf(count), "节课"), new LinearLayout.LayoutParams(0, WRAP, 1f));
        statRow.addView(statBlock(String.valueOf(names.size()), "门课程"), new LinearLayout.LayoutParams(0, WRAP, 1f));
        statRow.addView(statBlock(String.valueOf(prefs.totalWeeks()), "教学周"), new LinearLayout.LayoutParams(0, WRAP, 1f));
        statCard.addView(statRow);
        if (indexedGrades != grades || book == null || !book.currentTerm.equals(GradeBook.currentTerm(today))) {
            GradeBook next = new GradeBook(grades, today);
            if (book == null || !next.currentTerm.equals(book.currentTerm) || !next.terms.contains(selectedTerm)) {
                selectedTerm = next.currentTerm;
            }
            book = next;
            indexedGrades = grades;
            if (gradeDetail.getVisibility() == View.VISIBLE) renderGrades();
        }
        appsList.addView(examCard(), cardLp());
        appsList.addView(gradeCard(), cardLp());
        appsList.addView(statCard, cardLp());
    }

    private View nextClassCard() {
        LocalDateTime now = LocalDateTime.now();
        Course next = null;
        LocalDate nextDate = null;
        LocalDateTime nextStart = null;

        for (int i = 0; i < 7 && next == null; i++) {
            LocalDate date = now.toLocalDate().plusDays(i);
            int w = weekOfDate(date);
            if (w < 1 || w > prefs.totalWeeks()) continue;
            int dow = date.getDayOfWeek().getValue();
            for (Course c : courses) {
                if (c.day != dow || !c.inWeek(w)) continue;
                LocalDateTime start = date.atStartOfDay()
                        .plusMinutes(TimetableGrid.periodStartMinutes(c.start));
                if (!start.isAfter(now)) continue;
                if (next == null || c.start < next.start) {
                    next = c;
                    nextDate = date;
                    nextStart = start;
                }
            }
        }

        LinearLayout card = glassCard(GlassSurface.FEATURE);
        card.addView(cardHeader("下一节课"));

        if (next == null) {
            TextView empty = new TextView(this);
            empty.setText("接下来一周都没有课");
            empty.setTextSize(13f);
            empty.setTextColor(C_SUB);
            empty.setPadding(dp(16), dp(6), dp(16), dp(18));
            card.addView(empty);
            return card;
        }

        TextView name = new TextView(this);
        final Course upcoming = next;
        card.setForeground(ripple(22));
        card.setOnClickListener(v -> showCourse(upcoming));
        name.setText(next.name);
        name.setTextSize(21f);
        name.setTextColor(C_TEXT);
        name.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        name.setPadding(dp(16), dp(2), dp(16), 0);
        card.addView(name);

        TextView sub = new TextView(this);
        StringBuilder subText = new StringBuilder();
        appendPart(subText, weekday(nextDate) + " " + TimetableGrid.PERIOD_TIME[next.start - 1]);
        appendPart(subText, next.room);
        appendPart(subText, "第" + next.start
                + (next.end == next.start ? "" : "-" + next.end) + "节");
        sub.setText(subText.toString());
        sub.setTextSize(12f);
        sub.setTextColor(C_SUB);
        sub.setPadding(dp(16), dp(4), dp(16), 0);
        card.addView(sub);

        TextView countdown = new TextView(this);
        countdown.setText(countdownText(Duration.between(now, nextStart).toMinutes()));
        countdown.setTextSize(13f);
        countdown.setTextColor(C_TEXT);
        countdown.setBackground(new GlassSurface(dpf(1), GlassSurface.NAV, 16));
        countdown.setPadding(dp(11), dp(5), dp(11), dp(5));
        LinearLayout.LayoutParams when = new LinearLayout.LayoutParams(WRAP, WRAP);
        when.setMargins(dp(15), dp(12), dp(15), dp(16));
        card.addView(countdown, when);

        return card;
    }

    private static String countdownText(long minutes) {
        if (minutes < 1) return "就要上课了";
        if (minutes < 60) return "还有 " + minutes + " 分钟";
        long hours = minutes / 60;
        long rest = minutes % 60;
        if (hours >= 24) return "还有 " + (hours / 24) + " 天 " + (hours % 24) + " 小时";
        return rest == 0 ? "还有 " + hours + " 小时" : "还有 " + hours + " 小时 " + rest + " 分";
    }

    private View courseRow(Course c) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(10), dp(16), dp(10));

        View bar = new View(this);
        GradientDrawable barBg = new GradientDrawable();
        barBg.setColor(TimetableGrid.courseTint(c.color));
        barBg.setCornerRadius(dp(2));
        bar.setBackground(barBg);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(4), dp(34));
        blp.rightMargin = dp(12);
        row.addView(bar, blp);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        row.addView(col, new LinearLayout.LayoutParams(0, WRAP, 1f));

        TextView name = new TextView(this);
        name.setText(c.name);
        name.setTextSize(14f);
        name.setTextColor(C_TEXT);
        name.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        col.addView(name);

        TextView sub = new TextView(this);
        row.setOnClickListener(v -> showCourse(c));
        sub.setText(TimetableGrid.PERIOD_TIME[c.start - 1] + (c.room.isEmpty() ? "" : " · " + c.room) + " · 第"
                + c.start + (c.end == c.start ? "" : "-" + c.end) + "节");
        sub.setTextSize(11.5f);
        sub.setTextColor(C_SUB);
        sub.setPadding(0, dp(3), 0, 0);
        col.addView(sub);
        return row;
    }

    private View statBlock(String value, String label) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView v = new TextView(this);
        v.setText(value);
        v.setTextSize(22f);
        v.setTextColor(C_TEXT);
        v.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        col.addView(v);
        TextView l = new TextView(this);
        l.setText(label);
        l.setTextSize(11f);
        l.setTextColor(C_SUB);
        l.setPadding(0, dp(2), 0, 0);
        col.addView(l);
        return col;
    }

    // ------------------------------------------------------------------ 考试 / 成绩

    private View examCard() {
        LinearLayout card = card();
        card.addView(cardHeader("考试安排   ›"));
        card.setOnClickListener(v -> showExamsDialog());

        if (exams.isEmpty()) {
            card.addView(emptyLine("暂无考试安排"));
            return card;
        }

        List<Exam> sorted = sortedExams();
        LocalDate today = LocalDate.now();
        List<Exam> upcoming = new ArrayList<>();
        for (Exam e : sorted) {
            if (e.date != null && !e.date.isBefore(today)) upcoming.add(e);
        }

        List<Exam> shown = upcoming.isEmpty() ? sorted : upcoming;
        boolean truncated = shown.size() > 5;
        if (truncated) shown = new ArrayList<>(shown.subList(0, 5));

        for (Exam e : shown) card.addView(examRow(e));
        if (truncated || shown.size() < sorted.size()) {
            card.addView(moreRow("查看全部 " + sorted.size() + " 场", v -> showExamsDialog()));
        }
        return card;
    }

    private View gradeCard() {
        LinearLayout card = card();
        card.addView(cardHeader("成绩   ›"));
        card.setOnClickListener(v -> showGradesPage());
        LinearLayout row = new LinearLayout(this);
        row.setPadding(dp(16), dp(4), dp(8), dp(14));
        addMetric(row, book.stats(book.currentTerm).weighted, "本学期加权");
        addMetric(row, book.overall.weighted, "总加权平均学分绩");
        addMetric(row, book.overall.average, "总平均分");
        card.addView(row);
        int count = book.courses(book.currentTerm).size();
        String hint = grades.isEmpty() ? "同步研究生系统后查看成绩"
                : count == 0 ? "本学期暂无成绩，查看其他学期  ›" : "本学期 " + count + " 门课，查看明细  ›";
        card.addView(moreRow(hint, v -> showGradesPage()));
        return card;
    }

    private void addMetric(LinearLayout row, double number, String label) {
        String value = Double.isFinite(number) ? String.format(Locale.ROOT, "%.2f", number) : "—";
        row.addView(statBlock(value, label), new LinearLayout.LayoutParams(0, WRAP, 1f));
    }

    private List<Exam> sortedExams() {
        List<Exam> list = new ArrayList<>(exams);
        list.sort((a, b) -> {
            if (a.date == null && b.date == null) return a.name.compareTo(b.name);
            if (a.date == null) return 1;
            if (b.date == null) return -1;
            int c = a.date.compareTo(b.date);
            return c != 0 ? c : a.name.compareTo(b.name);
        });
        return list;
    }

    private View examRow(Exam e) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(10), dp(16), dp(10));

        View bar = new View(this);
        GradientDrawable barBg = new GradientDrawable();
        barBg.setColor(0xFFFF887C);
        barBg.setCornerRadius(dp(2));
        bar.setBackground(barBg);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(4), dp(34));
        blp.rightMargin = dp(12);
        row.addView(bar, blp);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        row.addView(col, new LinearLayout.LayoutParams(0, WRAP, 1f));

        TextView name = new TextView(this);
        name.setText(e.name);
        name.setTextSize(14f);
        name.setTextColor(C_TEXT);
        name.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        col.addView(name);

        StringBuilder sub = new StringBuilder();
        appendPart(sub, e.time);
        appendPart(sub, e.room);
        appendPart(sub, e.seat.isEmpty() ? "" : "座位 " + e.seat);
        appendPart(sub, e.mode);
        if (sub.length() > 0) {
            TextView subView = new TextView(this);
            subView.setText(sub.toString());
            subView.setTextSize(11.5f);
            subView.setTextColor(C_SUB);
            subView.setPadding(0, dp(3), 0, 0);
            col.addView(subView);
        }

        String countdown = examCountdown(e.date);
        if (!countdown.isEmpty()) {
            TextView right = new TextView(this);
            right.setText(countdown);
            right.setTextSize(12f);
            right.setTextColor(C_ACCENT);
            row.addView(right);
        }
        return row;
    }

    private View gradeRow(Grade g) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(10), dp(16), dp(10));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        row.addView(col, new LinearLayout.LayoutParams(0, WRAP, 1f));

        TextView name = new TextView(this);
        name.setText(g.name);
        name.setTextSize(14f);
        name.setTextColor(C_TEXT);
        name.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        col.addView(name);

        StringBuilder sub = new StringBuilder();
        appendPart(sub, g.type);
        appendPart(sub, g.credit.isEmpty() ? "" : g.credit + " 学分");
        if (sub.length() > 0) {
            TextView subView = new TextView(this);
            subView.setText(sub.toString());
            subView.setTextSize(11.5f);
            subView.setTextColor(C_SUB);
            subView.setPadding(0, dp(3), 0, 0);
            col.addView(subView);
        }

        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);
        right.setGravity(Gravity.END);
        row.addView(right);

        TextView score = new TextView(this);
        score.setText(g.score.isEmpty() ? "—" : g.score);
        score.setTextSize(15f);
        score.setTextColor(C_TEXT);
        score.setGravity(Gravity.END);
        score.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        right.addView(score);

        if (!g.classRank.isEmpty()) {
            TextView rank = new TextView(this);
            rank.setText(g.rankLabel());
            rank.setTextColor(C_ACCENT);
            rank.setTextSize(11.5f);
            rank.setPadding(dp(8), dp(3), 0, 0);
            right.addView(rank);
        }
        if (!g.gpa.isEmpty()) {
            TextView gpa = new TextView(this);
            gpa.setText("绩点 " + g.gpa);
            gpa.setTextSize(11f);
            gpa.setTextColor(C_SUB);
            gpa.setGravity(Gravity.END);
            right.addView(gpa);
        }
        return row;
    }

    private void showExamsDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(4), dp(4), dp(4), dp(8));
        if (exams.isEmpty()) {
            box.addView(emptyLine("还没有考试安排。"));
        } else {
            for (Exam e : sortedExams()) box.addView(examRow(e));
        }

        ScrollView sv = new ScrollView(this);
        sv.addView(box, new FrameLayout.LayoutParams(MATCH, WRAP));

        final AlertDialog dlg = new AlertDialog.Builder(this, R.style.DarkDialog)
                .setTitle("考试安排")
                .setView(sv)
                .setPositiveButton("关闭", null)
                .setNeutralButton("清空", null)
                .create();
        dlg.setOnShowListener(x -> dlg.getButton(AlertDialog.BUTTON_NEUTRAL)
                .setOnClickListener(v -> {
                    exams = new ArrayList<>();
                    prefs.setExams(null);
                    if (page == 0) rebuildAppsPage();
                    rebuildProfilePage();
                    toast("已清空考试安排");
                    dlg.dismiss();
                }));
        dlg.show();
    }

    private void closeGradesPage() {
        gradeDetail.animate().cancel();
        gradeDetail.setAlpha(1);
        gradeDetail.setTranslationY(0);
        gradeDetail.setVisibility(View.GONE);
        overview.setVisibility(View.VISIBLE);
    }

    private void showGradesPage() {
        selectedTerm = book.currentTerm;
        renderGrades();
        overview.setVisibility(View.GONE);
        gradeDetail.setVisibility(View.VISIBLE);
        if (android.animation.ValueAnimator.areAnimatorsEnabled()) {
            gradeDetail.setAlpha(.4f);
            gradeDetail.setTranslationY(dp(10));
            gradeDetail.animate().translationY(0).alpha(1).setDuration(230).start();
        }
    }

    private void renderGrades() {
        gradeDetail.removeAllViews();
        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = textButton("‹  概览", false);
        back.setOnClickListener(v -> closeGradesPage());
        header.addView(back);
        TextView title = pageTitle("成绩");
        title.setGravity(Gravity.CENTER);
        header.addView(title, new LinearLayout.LayoutParams(0, WRAP, 1f));
        TextView info = textButton("说明", true);
        info.setOnClickListener(v -> gradeInfo());
        header.addView(info);
        gradeDetail.addView(header);

        LinearLayout total = glassCard(GlassSurface.FEATURE);
        total.addView(cardHeader("全部学期"));
        LinearLayout totals = new LinearLayout(this);
        totals.setPadding(dp(16), dp(4), dp(16), dp(18));
        addMetric(totals, book.overall.weighted, "总加权平均学分绩");
        addMetric(totals, book.overall.average, "总平均分");
        total.addView(totals);
        gradeDetail.addView(total, cardLp());

        boolean canSwitch = book.terms.size() > 1;
        TextView selector = textButton(termLabel(selectedTerm) + (canSwitch ? "   ▾" : ""), false);
        selector.setTextSize(16f);
        selector.setMinHeight(dp(48));
        selector.setGravity(Gravity.CENTER_VERTICAL);
        if (canSwitch) selector.setOnClickListener(v -> chooseTerm());
        else {
            selector.setClickable(false);
            selector.setBackground(null);
        }
        gradeDetail.addView(selector, cardLp());

        ScrollView scroll = new ScrollView(this);
        scroll.setOnScrollChangeListener((v, x, y, oldX, oldY) -> GlassBackdrop.repaint(v));
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(0, 0, 0, dp(14));
        scroll.addView(list, new FrameLayout.LayoutParams(MATCH, WRAP));
        gradeDetail.addView(scroll, new LinearLayout.LayoutParams(MATCH, 0, 1f));

        GradeBook.Stats stats = book.stats(selectedTerm);
        LinearLayout term = card();
        LinearLayout metrics = new LinearLayout(this);
        metrics.setPadding(dp(16), dp(16), dp(8), dp(16));
        addMetric(metrics, stats.weighted, "加权平均学分绩");
        addMetric(metrics, stats.average, "平均分");
        metrics.addView(statBlock(oneDecimal(stats.credits), "计入加权的学分"),
                new LinearLayout.LayoutParams(0, WRAP, 1f));
        term.addView(metrics);
        list.addView(term);

        LinearLayout rows = card();
        List<Grade> items = book.courses(selectedTerm);
        rows.addView(cardHeader("课程明细  ·  " + items.size() + " 门"));
        if (items.isEmpty()) {
            rows.addView(emptyLine(grades.isEmpty() ? "到设置同步研究生系统后，成绩会显示在这里。"
                    : "本学期暂无成绩，点击上方学期可查看其他记录。"));
        }
        for (Grade g : items) rows.addView(gradeRow(g));
        rows.setPadding(0, 0, 0, dp(6));
        list.addView(rows, cardLp());
    }

    private String termLabel(String term) {
        if (term.isEmpty()) return "未标明学期";
        if (term.matches("[0-9]{1,2}")) return "第 " + term + " 学期（学年未标明）";
        return term.equals(book.currentTerm) ? term + "  ·  本学期" : term;
    }

    private void chooseTerm() {
        GradeBook snapshot = book;
        String[] labels = new String[snapshot.terms.size()];
        for (int i = 0; i < labels.length; i++) labels[i] = termLabel(snapshot.terms.get(i));
        new AlertDialog.Builder(this, R.style.DarkDialog).setTitle("选择学期")
                .setSingleChoiceItems(labels, snapshot.terms.indexOf(selectedTerm), (dialog, i) -> {
                    dialog.dismiss();
                    String term = snapshot.terms.get(i);
                    if (book.terms.contains(term) && !term.equals(selectedTerm)) {
                        selectedTerm = term;
                        renderGrades();
                    }
                }).show();
    }

    private void gradeInfo() {
        AlertDialog.Builder info = new AlertDialog.Builder(this, R.style.DarkDialog)
                .setTitle("成绩统计")
                .setMessage("加权平均学分绩 = 各门成绩与学分乘积之和 ÷ 对应学分之和。只计入有正学分的百分制成绩。\n\n"
                        + "平均分按百分制成绩直接求平均，包含 0 分。优秀、合格等文字成绩仅展示。累计统计按所有课程计算。\n\n"
                        + "班级排名来自学校公布的单科成绩。斜线后的数字是班级人数。学校未提供排名时不显示，排名不参与均分计算。\n\n"
                        + "2 至 7 月默认春季学期，8 月至次年 1 月默认秋季学期。只有学期代码时，1 对应秋季，2 对应春季，按最近已开始的对应学期归类。其余未标明学期的成绩单列。")
                .setPositiveButton("知道了", null);
        if (!grades.isEmpty()) info.setNeutralButton("清空成绩", (d, w) ->
                new AlertDialog.Builder(this, R.style.DarkDialog).setTitle("清空所有学期的成绩？")
                        .setMessage("只删除本机成绩，不影响学校记录。")
                        .setNegativeButton("取消", null)
                        .setPositiveButton("清空", (confirm, which) -> {
                            grades = new ArrayList<>();
                            prefs.setGrades(null, "");
                            rebuildAppsPage();
                        }).show());
        info.show();
    }

    private TextView emptyLine(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(13f);
        t.setTextColor(C_SUB);
        t.setPadding(dp(16), dp(6), dp(16), dp(18));
        return t;
    }

    private View moreRow(String text, View.OnClickListener click) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(12.5f);
        t.setTextColor(C_ACCENT);
        t.setPadding(dp(16), dp(10), dp(16), dp(16));
        t.setOnClickListener(click);
        return t;
    }

    private static void appendPart(StringBuilder sb, String part) {
        if (part == null || part.isEmpty()) return;
        if (sb.length() > 0) sb.append(" · ");
        sb.append(part);
    }

    private static String examCountdown(LocalDate date) {
        if (date == null) return "";
        long days = date.toEpochDay() - LocalDate.now().toEpochDay();
        if (days < 0) return "已结束";
        if (days == 0) return "今天";
        if (days == 1) return "明天";
        return "还有 " + days + " 天";
    }

    private static String oneDecimal(double v) {
        return String.format(Locale.CHINA, "%.1f", v);
    }

    // ------------------------------------------------------------------ 设置页

    private LinearLayout buildProfilePage() {
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        sv.setVerticalScrollBarEnabled(false);
        sv.setOnScrollChangeListener((v, x, y, oldX, oldY) -> GlassBackdrop.repaint(v));
        sv.setClipToPadding(false);
        profileList = new LinearLayout(this);
        profileList.setOrientation(LinearLayout.VERTICAL);
        profileList.setPadding(dp(4), dp(10), dp(4), dp(22));
        sv.addView(profileList, new FrameLayout.LayoutParams(MATCH, WRAP));
        LinearLayout wrap = new LinearLayout(this);
        wrap.addView(sv, new LinearLayout.LayoutParams(MATCH, MATCH));
        return wrap;
    }

    private void rebuildProfilePage() {
        if (profileList == null) return;
        profileList.removeAllViews();
        profileList.addView(pageTitle("设置"));

        LinearLayout syncCard = glassCard(GlassSurface.FEATURE);
        LinearLayout sync = new LinearLayout(this);
        sync.setBackground(ripple(22));
        sync.setOnClickListener(v -> showNjustSync(false));
        sync.setOrientation(LinearLayout.HORIZONTAL);
        sync.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout prompt = new LinearLayout(this);
        prompt.setOrientation(LinearLayout.VERTICAL);
        TextView action = pageTitle("同步研究生系统");
        action.setTextSize(17);
        action.setPadding(dp(17), dp(17), dp(4), dp(1));
        prompt.addView(action);
        TextView caption = emptyLine("自动读取课表、考试安排和成绩");
        caption.setPadding(dp(17), dp(4), 0, dp(17));
        prompt.addView(caption);
        sync.addView(prompt, new LinearLayout.LayoutParams(0, WRAP, 1f));
        ImageView refresh = new ImageView(this);
        refresh.setImageResource(R.drawable.ic_sync);
        refresh.setBackground(new GlassSurface(dpf(1), GlassSurface.NAV, 22));
        refresh.setPadding(dp(9), dp(9), dp(9), dp(9));
        LinearLayout.LayoutParams refreshLp = new LinearLayout.LayoutParams(dp(42), dp(42));
        refreshLp.rightMargin = dp(16);
        sync.addView(refresh, refreshLp);
        addSettingRow(syncCard, sync);

        LinearLayout portal = new LinearLayout(this);
        portal.setGravity(Gravity.CENTER_VERTICAL);
        portal.setPadding(dp(17), 0, dp(6), dp(2));
        TextView domain = new TextView(this);
        domain.setText(Uri.parse(NjustPages.LOGIN_URL).getHost());
        domain.setTextColor(C_SUB);
        domain.setTextSize(13f);
        portal.addView(domain, new LinearLayout.LayoutParams(0, WRAP, 1f));
        TextView copy = textButton("复制网址", true);
        copy.setMinHeight(dp(48));
        copy.setGravity(Gravity.CENTER);
        copy.setOnClickListener(v -> {
            if (!copyToClipboard(NjustPages.LOGIN_URL)) toast("无法访问剪贴板");
            else if (Build.VERSION.SDK_INT < 33) toast("已复制研究生系统网址");
        });
        portal.addView(copy);
        addSettingRow(syncCard, portal);
        profileList.addView(syncCard, cardLp());

        LinearLayout settings = card();
        addSettingRow(settings, toggleRow("显示非本周课程", prefs.showNonCurrent(), on -> {
            prefs.setShowNonCurrent(on);
            grid.setShowNonCurrent(on);
        }));
        addSettingRow(settings, toggleRow("上课提醒", prefs.remindEnabled(), on -> {
            prefs.setRemindEnabled(on);
            if (on && !hasNotificationPermission()) requestNotificationPermission();
            syncReminders();
        }));
        if (prefs.remindEnabled()) {
            addSettingRow(settings, settingRow("提前时间", prefs.remindLead() + " 分钟",
                    v -> showLeadPicker()));
        }
        profileList.addView(settings, cardLp());
        LinearLayout groups = card();
        group(groups, 1, "学期与学号", prefs.totalWeeks() + " 周");
        group(groups, 2, "课表背景", prefs.hasCustomBackground() ? "自定义" : "默认");
        group(groups, 3, "同步与数据管理", null);
        profileList.addView(groups, cardLp());
        LinearLayout about = new LinearLayout(this);
        about.setGravity(Gravity.CENTER_VERTICAL);
        about.setPadding(dp(14), dp(4), dp(6), dp(4));
        ImageView icon = new ImageView(this);
        icon.setImageResource(R.mipmap.ic_launcher);
        about.addView(icon, new LinearLayout.LayoutParams(dp(38), dp(38)));
        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setPadding(dp(10), 0, dp(4), 0);
        TextView name = new TextView(this);
        name.setText(R.string.app_name);
        name.setTextColor(C_TEXT);
        name.setTextSize(14);
        info.addView(name);
        TextView version = new TextView(this);
        version.setText("v" + installed.versionName);
        version.setTextColor(C_DIM);
        version.setTextSize(12);
        info.addView(version);
        about.addView(info, new LinearLayout.LayoutParams(0, WRAP, 1f));
        updateAction = textButton(checkingUpdate ? "检查中…" : "检查更新", true);
        updateAction.setTextSize(13);
        updateAction.setTextColor(C_TEXT);
        updateAction.setMinHeight(dp(48));
        updateAction.setForeground(ripple(24));
        updateAction.setBackground(new android.graphics.drawable.InsetDrawable(
                glass.surface(updateAction, GlassSurface.CARD, 20), 0, dp(5), 0, dp(5)));
        updateAction.setPadding(dp(16), 0, dp(16), 0);
        updateAction.setGravity(Gravity.CENTER);
        updateAction.setEnabled(!checkingUpdate);
        updateAction.setOnClickListener(v -> checkForUpdates());
        about.addView(updateAction);
        profileList.addView(about, cardLp());
    }

    private void checkForUpdates() {
        if (download != null || awaitingPermission != null) {
            toast("正在下载安装包，请稍候");
            return;
        }
        if (checkingUpdate) return;
        checkingUpdate = true;
        updateAction.setEnabled(false);
        updateAction.setText("检查中…");
        new Thread(() -> {
            try {
                ReleaseInfo release = UpdateClient.latest();
                runOnUiThread(() -> showUpdateResult(release, null));
            } catch (org.json.JSONException e) {
                runOnUiThread(() -> showUpdateResult(null, "更新信息不完整，请稍后重试。"));
            } catch (java.net.ProtocolException e) {
                runOnUiThread(() -> showUpdateResult(null, e.getMessage()));
            } catch (java.io.IOException | RuntimeException e) {
                runOnUiThread(() -> showUpdateResult(null,
                        "暂时无法连接 GitHub，请检查网络或稍后重试。"));
            }
        }, "check-update").start();
    }

    @SuppressWarnings("deprecation")
    private void showUpdateResult(ReleaseInfo release, String error) {
        checkingUpdate = false;
        if (isFinishing() || isDestroyed()) return;
        updateAction.setEnabled(true);
        updateAction.setText("检查更新");
        if (!resumed || page != 2) return;
        AlertDialog.Builder dialog = new AlertDialog.Builder(this, R.style.DarkDialog);
        long current = Build.VERSION.SDK_INT >= 28 ? installed.getLongVersionCode() : installed.versionCode;
        if (release == null) {
            dialog.setTitle("检查更新失败").setMessage(error)
                    .setPositiveButton("重试", (d, w) -> checkForUpdates())
                    .setNegativeButton("取消", null);
        } else if (release.versionCode > current) {
            String detail = "当前版本 v" + installed.versionName;
            if (!release.notes.isEmpty()) detail += "\n\n" + release.notes;
            if (!getPackageManager().canRequestPackageInstalls()) {
                detail += "\n\n首次更新请允许本应用安装软件，返回后将自动下载。";
            }
            dialog.setTitle("发现新版本 v" + release.versionName)
                    .setMessage(detail)
                    .setPositiveButton("下载更新", (d, w) -> requestDownload(release))
                    .setNegativeButton("稍后", null);
        } else {
            dialog.setTitle("已是最新版本").setMessage(getString(R.string.app_name) + "  v" + installed.versionName)
                    .setPositiveButton("好", null)
                    .setNeutralButton("更新记录", (d, w) -> openRelease(UpdateClient.RELEASES));
        }
        dialog.show();
    }

    private void openRelease(String url) {
        if (!BrowserLauncher.open(this, url)) {
            copyToClipboard(url);
            toast("无法打开浏览器，已复制链接");
        }
    }

    private void requestDownload(ReleaseInfo release) {
        if (download != null || awaitingPermission != null) return;
        if (getPackageManager().canRequestPackageInstalls()) {
            download = new ApkDownload(release);
            download.start();
            return;
        }
        awaitingPermission = release;
        try {
            startActivityForResult(new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + getPackageName())), REQ_INSTALL_PERMISSION);
        } catch (RuntimeException unavailable) {
            awaitingPermission = null;
            toast("请在系统设置中允许南理课研所安装应用后重试");
        }
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (awaitingPermission != null) out.putSerializable("updatePermission", awaitingPermission);
    }

    private final class ApkDownload implements UpdateClient.Progress {
        private final ReleaseInfo release;
        private final AlertDialog dialog;
        private final android.widget.ProgressBar bar;
        private final TextView status;
        private final Thread worker;
        private int session = -1;
        private long lastProgress;
        private long completedAt;
        private volatile File partial;
        private volatile boolean cancelled;
        private boolean finished;
        private String error;

        ApkDownload(ReleaseInfo release) {
            this.release = release;
            LinearLayout content = new LinearLayout(MainActivity.this);
            content.setOrientation(LinearLayout.VERTICAL);
            content.setPadding(dp(24), dp(16), dp(24), 0);
            bar = new android.widget.ProgressBar(MainActivity.this, null, android.R.attr.progressBarStyleHorizontal);
            bar.setIndeterminate(true);
            bar.setProgressTintList(ColorStateList.valueOf(C_ACCENT));
            bar.setIndeterminateTintList(ColorStateList.valueOf(C_ACCENT));
            content.addView(bar, new LinearLayout.LayoutParams(MATCH, dp(10)));
            status = new TextView(MainActivity.this);
            status.setTextColor(C_SUB);
            status.setTextSize(13f);
            status.setText("正在连接 GitHub…");
            status.setPadding(0, dp(10), 0, dp(6));
            content.addView(status);
            dialog = new AlertDialog.Builder(MainActivity.this, R.style.DarkDialog)
                    .setTitle("下载更新  v" + release.versionName).setView(content)
                    .setNegativeButton("取消下载", (d, w) -> cancel())
                    .setOnCancelListener(d -> cancel()).create();
            dialog.setCanceledOnTouchOutside(false);
            worker = new Thread(this::run, "download-update");
        }

        void start() {
            dialog.show();
            worker.start();
        }

        void cancel() {
            cancelled = true;
            worker.interrupt();
            File file = partial;
            if (file != null) file.delete();
            dialog.dismiss();
            if (download == this) download = null;
            UpdateInstaller.abandon(MainActivity.this, session);
        }

        private String size(long bytes) {
            return android.text.format.Formatter.formatShortFileSize(MainActivity.this, bytes);
        }

        @Override public void onBytes(int received, long total) throws java.io.IOException {
            if (cancelled) throw new java.io.InterruptedIOException();
            long now = android.os.SystemClock.elapsedRealtime();
            if (received != 0 && received != total && now - lastProgress < 80) return;
            lastProgress = now;
            runOnUiThread(() -> {
                if (cancelled) return;
                if (total > 0) {
                    int percent = (int) (received * 100L / total);
                    bar.setIndeterminate(false);
                    bar.setProgress(percent);
                    status.setText(percent + "%    " + size(received) + " / " + size(total));
                } else {
                    status.setText("已下载 " + size(received));
                }
            });
        }

        private void run() {
            File file = null;
            int id = -1;
            String failure = null;
            try {
                File dir = UpdateInstaller.directory(MainActivity.this);
                if (!dir.isDirectory() && !dir.mkdirs()) throw new java.io.IOException();
                file = File.createTempFile("update-", ".apk", dir);
                partial = file;
                if (cancelled) return;
                UpdateClient.download(release, file, this);
                if (cancelled) return;
                long bytes = file.length();
                runOnUiThread(() -> {
                    if (cancelled) return;
                    completedAt = android.os.SystemClock.elapsedRealtime();
                    bar.setIndeterminate(false);
                    bar.setProgress(100);
                    status.setText("100%    " + size(bytes) + "  ·  正在校验…");
                });
                id = UpdateInstaller.prepare(MainActivity.this, file, release);
            } catch (java.net.SocketTimeoutException timeout) {
                failure = "连接 GitHub 超时，请检查网络后重试。";
            } catch (SecurityException invalid) {
                failure = "安装包校验未通过或系统未允许安装。";
            } catch (Exception e) {
                failure = "更新未完成，请检查网络和可用空间后重试。";
            } finally {
                // 系统安装器已经接收副本，或本次下载已中止。
                if (file != null) file.delete();
                partial = null;
            }
            final int prepared = id;
            final String message = failure;
            runOnUiThread(() -> {
                if (cancelled || isFinishing() || isDestroyed()) {
                    UpdateInstaller.abandon(MainActivity.this, prepared);
                    return;
                }
                session = prepared;
                error = message;
                // 小包可能瞬间完成，让用户能看到最终大小和校验状态。
                long delay = Math.max(0, completedAt + 420 - android.os.SystemClock.elapsedRealtime());
                bar.postDelayed(() -> {
                    finished = true;
                    deliver();
                }, delay);
            });
        }

        void deliver() {
            if (!finished || !resumed || cancelled) return;
            download = null;
            dialog.dismiss();
            if (error == null) {
                try {
                    UpdateInstaller.commit(MainActivity.this, session);
                    return;
                } catch (java.io.IOException | RuntimeException e) {
                    UpdateInstaller.abandon(MainActivity.this, session);
                    error = "未能打开系统安装界面，请检查安装权限。";
                }
            }
            new AlertDialog.Builder(MainActivity.this, R.style.DarkDialog)
                    .setTitle("更新失败").setMessage(error)
                    .setPositiveButton("重试", (d, w) -> requestDownload(release))
                    .setNegativeButton("关闭", null).show();
        }
    }

    private void group(LinearLayout parent, int id, String title, String value) {
        boolean open = expandedGroup == id;
        addSettingRow(parent, settingRow(title, open ? "收起" : value, v -> {
            expandedGroup = open ? 0 : id;
            android.transition.AutoTransition transition = new android.transition.AutoTransition();
            transition.setOrdering(android.transition.TransitionSet.ORDERING_TOGETHER);
            transition.setDuration(170);
            android.transition.TransitionManager.beginDelayedTransition(profileList, transition);
            rebuildProfilePage();
        }));
        if (!open) return;
        LinearLayout rows = new LinearLayout(this);
        rows.setOrientation(LinearLayout.VERTICAL);
        rows.setBackgroundColor(0x24000000);
        rows.setPadding(dp(10), 0, 0, 0);
        if (id == 1) semesterRows(rows);
        if (id == 2) backgroundRows(rows);
        if (id == 3) dataRows(rows);
        parent.addView(rows, new LinearLayout.LayoutParams(MATCH, WRAP));
    }

    private void semesterRows(LinearLayout settings) {
        addSettingRow(settings, settingRow("学期名称", prefs.title(),
                v -> askText("学期名称", prefs.title(), value -> {
                    if (!value.isEmpty()) prefs.setTitle(value);
                    updateHeader();
                    rebuildProfilePage();
                })));
        addSettingRow(settings, settingRow("学号", prefs.studentId(),
                v -> askText("学号", prefs.studentId(), value -> {
                    prefs.setStudentId(value);
                    updateHeader();
                    if (page == 0) rebuildAppsPage();
                    rebuildProfilePage();
                })));
        addSettingRow(settings, settingRow("开学第一周周一",
                LocalDate.ofEpochDay(prefs.startEpochDay()).toString(),
                v -> pickStartDate()));
        addSettingRow(settings, settingRow("教学周数", prefs.totalWeeks() + " 周",
                v -> askWeeks()));
    }

    private void backgroundRows(LinearLayout settings) {
        addSettingRow(settings, settingRow("选择背景图片",
                prefs.hasCustomBackground() ? "更换" : "从相册选择",
                v -> pickImage()));
        if (prefs.hasCustomBackground()) {
            addSettingRow(settings, settingRow("调整显示区域", "重新裁剪", v -> recrop()));
            addSettingRow(settings, settingRow("恢复默认背景", null, v -> {
                prefs.setBgPath(null);
                prefs.setBgUri(null);
                prefs.setBgSourcePath(null);
                bgSource = null;
                bgSourceKey = null;
                applyBackground();
                rebuildProfilePage();
            }));
        }
        addSettingRow(settings, seekRow());
        if (!prefs.hasCustomBackground()) return;
        addSettingRow(settings, toggleRow("背景模糊", prefs.blur(), on -> {
            prefs.setBlur(on);
            applyBackground();
        }));
        if (prefs.blur()) addSettingRow(settings, blurSeekRow());
    }

    private void showScheduleTools() {
        boolean configured = !prefs.aiKey().isEmpty();
        String[] options = configured
                ? new String[]{"导入或导出 JSON", "从图片导入", "AI 识别设置"}
                : new String[]{"导入或导出 JSON", "从图片导入"};
        new AlertDialog.Builder(this, R.style.DarkDialog)
                .setTitle("课表数据")
                .setItems(options, (dialog, which) -> {
                    if (which == 0) showScheduleDialog();
                    else if (which == 1 && configured) pickScheduleImage();
                    else showAiSettings(which == 1);
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void dataRows(LinearLayout settings) {
        addSettingRow(settings, settingRow("手动补读", "打开学校网页", v -> showNjustSync(true)));
        addSettingRow(settings, settingRow("课表数据", "导入 / 导出", v -> showScheduleTools()));
        addSettingRow(settings, settingRow("清除登录信息", null, v -> forgetLogin()));
        addSettingRow(settings, settingRow("复制同步页面内容", "含个人信息", v -> {
            String text = prefs.lastSyncText();
            if (text.isEmpty()) {
                toast("还没有同步过");
                return;
            }
            copyToClipboard(text);
            toast("页面内容已复制");
        }));
        addSettingRow(settings, settingRow("恢复示例课表", "5 条记录", v -> confirmResetSchedule()));
    }

    private void forgetLogin() {
        if (njustProbing || NjustSyncService.isRunning()) {
            toast("请等同步结束后再试");
            return;
        }
        new AlertDialog.Builder(this, R.style.DarkDialog)
                .setTitle("清除登录信息")
                .setMessage("清除保存的登录账号、密码和网页会话。保留已导入的课表、考试和成绩。")
                .setNegativeButton("取消", null)
                .setPositiveButton("清除", (dialog, which) -> {
                    prefs.saveLogin("", "");
                    prefs.setLastSyncText(null);
                    njustProbing = true;
                    android.webkit.CookieManager cookies = android.webkit.CookieManager.getInstance();
                    android.webkit.WebStorage.getInstance().deleteOrigin("https://gsmis.njust.edu.cn");
                    cookies.removeAllCookies(done -> {
                        cookies.flush();
                        njustProbing = false;
                        if (!isDestroyed() && !isFinishing()) rebuildProfilePage();
                    });
                }).show();
    }

    private View seekRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(dp(16), dp(12), dp(16), dp(4));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(top);

        TextView title = new TextView(this);
        title.setText("背景不透明度");
        title.setTextSize(14.5f);
        title.setTextColor(C_TEXT);
        top.addView(title, new LinearLayout.LayoutParams(0, WRAP, 1f));

        final TextView value = new TextView(this);
        value.setText(prefs.bgAlpha() + "%");
        value.setTextSize(12f);
        value.setTextColor(C_ACCENT);
        top.addView(value);

        SeekBar bar = new SeekBar(this);
        bar.setMax(100);
        bar.setMin(10);
        bar.setProgress(prefs.bgAlpha());
        bar.setPadding(0, dp(6), 0, 0);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                value.setText(progress + "%");
                prefs.setBgAlpha(progress);
                bgView.setAlpha(progress / 100f);
                GlassBackdrop.repaint(content);
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });
        row.addView(bar, new LinearLayout.LayoutParams(MATCH, WRAP));
        return row;
    }

    private interface ToggleListener {
        void onToggle(boolean checked);
    }

    private View toggleRow(String title, boolean checked, final ToggleListener listener) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(10), dp(16), dp(10));

        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(14.5f);
        t.setTextColor(C_TEXT);
        row.addView(t, new LinearLayout.LayoutParams(0, WRAP, 1f));

        Switch sw = new Switch(this);
        sw.setThumbTintList(ColorStateList.valueOf(Color.WHITE));
        sw.setTrackTintList(new ColorStateList(
                new int[][]{{android.R.attr.state_checked}, {}}, new int[]{0xFF22CFAD, 0x60CEDAFF}));
        sw.setChecked(checked);
        sw.setOnCheckedChangeListener((buttonView, isChecked) -> {
            listener.onToggle(isChecked);
            if (page == 2) sw.post(this::rebuildProfilePage);
        });
        row.setMinimumHeight(dp(50));
        row.setOnClickListener(v -> sw.toggle());
        row.addView(sw);
        return row;
    }

    private void showLeadPicker() {
        final int[] options = {10, 20, 30, 60};
        final String[] items = {"提前 10 分钟", "提前 20 分钟", "提前 30 分钟", "提前 60 分钟"};
        int checked = 0;
        for (int i = 0; i < options.length; i++) {
            if (options[i] == prefs.remindLead()) checked = i;
        }
        new AlertDialog.Builder(this, R.style.DarkDialog)
                .setTitle("提前时间")
                .setSingleChoiceItems(items, checked, (d, which) -> {
                    prefs.setRemindLead(options[which]);
                    syncReminders();
                    rebuildProfilePage();
                    d.dismiss();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private boolean hasNotificationPermission() {
        return Build.VERSION.SDK_INT < 33
                || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                == PackageManager.PERMISSION_GRANTED;
    }

    private void requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIFY);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQ_NOTIFY) return;
        if (grantResults.length == 0 || grantResults[0] != PackageManager.PERMISSION_GRANTED) {
            prefs.setRemindEnabled(false);
            syncReminders();
            toast("没有通知权限，上课提醒已关闭");
            if (page == 2) rebuildProfilePage();
        }
    }

    private View blurSeekRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(dp(16), dp(12), dp(16), dp(4));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(top);

        TextView title = new TextView(this);
        title.setText("模糊程度");
        title.setTextSize(14.5f);
        title.setTextColor(C_TEXT);
        top.addView(title, new LinearLayout.LayoutParams(0, WRAP, 1f));

        final TextView value = new TextView(this);
        value.setText(blurLabel(prefs.blurAmount()));
        value.setTextSize(12f);
        value.setTextColor(C_ACCENT);
        top.addView(value);

        SeekBar bar = new SeekBar(this);
        bar.setMax(100);
        bar.setProgress(prefs.blurAmount());
        bar.setPadding(0, dp(6), 0, 0);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                value.setText(blurLabel(progress));
                prefs.setBlurAmount(progress);
                if (Build.VERSION.SDK_INT >= 31) applyBlur();
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                applyBlur();
            }
        });
        row.addView(bar, new LinearLayout.LayoutParams(MATCH, WRAP));
        return row;
    }

    private static String blurLabel(int amount) {
        if (amount < 15) return "轻微";
        if (amount < 40) return "柔和";
        if (amount < 70) return "明显";
        return "很强";
    }

    private View settingRow(String title, String value, View.OnClickListener click) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(13), dp(16), dp(13));
        row.setBackground(ripple(dp(0)));

        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(14.5f);
        t.setTextColor(C_TEXT);
        row.addView(t, new LinearLayout.LayoutParams(0, WRAP, 1f));

        if (value != null) {
            TextView v = new TextView(this);
            v.setText(value);
            v.setMaxWidth(getResources().getDisplayMetrics().widthPixels / 2 - dp(28));
            v.setTextSize(12f);
            v.setTextColor(C_SUB);
            v.setSingleLine(true);
            v.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(WRAP, WRAP);
            vlp.leftMargin = dp(10);
            row.addView(v, vlp);
        }

        TextView arrow = new TextView(this);
        arrow.setText("›");
        arrow.setTextSize(18f);
        arrow.setTextColor(C_DIM);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(WRAP, WRAP);
        alp.leftMargin = dp(6);
        row.addView(arrow, alp);

        if (click != null) {
            row.setClickable(true);
            row.setOnClickListener(click);
        } else {
            arrow.setVisibility(View.GONE);
        }
        return row;
    }

    private void addSettingRow(LinearLayout card, View row) {
        if (card.getChildCount() > 0) {
            View divider = new View(this);
            divider.setBackgroundColor(0x20FFFFFF);
            card.addView(divider, new LinearLayout.LayoutParams(MATCH, 1));
        }
        card.addView(row, new LinearLayout.LayoutParams(MATCH, WRAP));
    }

    // ------------------------------------------------------------------ 设置动作

    private void pickImage() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("image/*");
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try {
            startActivityForResult(i, REQ_PICK);
        } catch (Exception e) {
            toast("没有找到可用的图片选择器");
        }
    }

    private void pickStartDate() {
        LocalDate d = LocalDate.ofEpochDay(prefs.startEpochDay());
        DatePickerDialog dp = new DatePickerDialog(this,
                android.R.style.Theme_DeviceDefault_Dialog_Alert,
                (view, year, month, day) -> {
                    prefs.setStartEpochDay((int) LocalDate.of(year, month + 1, day).toEpochDay());
                    refreshSemester();
                    rebuildProfilePage();
                },
                d.getYear(), d.getMonthValue() - 1, d.getDayOfMonth());
        dp.setTitle("选择开学第一周的周一");
        dp.show();
    }

    private void askWeeks() {
        NumberPicker picker = new NumberPicker(dialogContext());
        picker.setMinValue(1);
        picker.setMaxValue(30);
        picker.setValue(prefs.totalWeeks());
        picker.setWrapSelectorWheel(false);

        FrameLayout wrap = new FrameLayout(this);
        wrap.setPadding(dp(20), dp(10), dp(20), 0);
        wrap.addView(picker, new FrameLayout.LayoutParams(MATCH, WRAP));

        new AlertDialog.Builder(this, R.style.DarkDialog)
                .setTitle("教学周数")
                .setView(wrap)
                .setPositiveButton("保存", (d, w) -> {
                    prefs.setTotalWeeks(picker.getValue());
                    refreshSemester();
                    rebuildProfilePage();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void askText(String title, String initial, TextConsumer consumer) {
        EditText et = new EditText(dialogContext());
        et.setText(initial);
        et.setSingleLine(true);
        et.setTextColor(C_TEXT);
        et.setHintTextColor(C_DIM);
        et.setSelection(et.getText().length());

        FrameLayout wrap = new FrameLayout(this);
        wrap.setPadding(dp(20), dp(6), dp(20), 0);
        wrap.addView(et, new FrameLayout.LayoutParams(MATCH, WRAP));

        new AlertDialog.Builder(this, R.style.DarkDialog)
                .setTitle(title)
                .setView(wrap)
                .setPositiveButton("保存", (d, w) -> consumer.accept(et.getText().toString().trim()))
                .setNegativeButton("取消", null)
                .show();
    }

    private void showScheduleDialog() {
        String json;
        try {
            json = ScheduleJson.export(prefs, courses);
        } catch (Exception e) {
            json = prefs.schedule();
        }
        showScheduleDialog(json, "课表数据",
                "可复制、编辑或粘贴课表 JSON。保存后将替换当前课表。");
    }

    private void showScheduleDialog(String initialJson, String dialogTitle, String hintText) {
        final EditText et = new EditText(this);
        et.setText(initialJson);
        et.setTextSize(11f);
        et.setTypeface(Typeface.MONOSPACE);
        et.setTextColor(C_TEXT);
        et.setHintTextColor(C_DIM);
        et.setGravity(Gravity.TOP | Gravity.START);
        et.setPadding(dp(12), dp(10), dp(12), dp(10));
        et.setBackground(roundedDrawable(0x26FFFFFF, 12));
        et.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);

        ScrollView sc = new ScrollView(this);
        sc.addView(et, new FrameLayout.LayoutParams(MATCH, WRAP));

        TextView hint = new TextView(this);
        hint.setText(hintText);
        hint.setTextSize(11.5f);
        hint.setTextColor(C_SUB);
        hint.setLineSpacing(dp(2), 1f);

        TextView paste = textButton("从剪贴板粘贴", true);
        paste.setGravity(Gravity.CENTER);
        paste.setOnClickListener(v -> {
            CharSequence text = clipboardText();
            if (text == null || text.length() == 0) {
                toast("剪贴板里没有文本");
                return;
            }
            et.setText(text);
            et.setSelection(et.getText().length());
        });

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), 0, dp(16), 0);
        box.addView(hint);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(MATCH,
                Math.max(dp(180), Math.round(getResources().getDisplayMetrics().heightPixels * 0.38f)));
        slp.topMargin = dp(8);
        box.addView(sc, slp);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(MATCH, WRAP);
        plp.topMargin = dp(6);
        box.addView(paste, plp);

        final AlertDialog dlg = new AlertDialog.Builder(this, R.style.DarkDialog)
                .setTitle(dialogTitle)
                .setView(box)
                .setPositiveButton("保存并应用", null)
                .setNeutralButton("复制", null)
                .setNegativeButton("取消", null)
                .create();

        dlg.setOnShowListener(x -> {
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                try {
                    ScheduleJson.Data d = ScheduleJson.parse(et.getText().toString());
                    applyData(d, true);
                    toast("课表已更新");
                    dlg.dismiss();
                } catch (Exception e) {
                    String msg = e.getMessage();
                    toast("格式有误：" + (msg == null ? "解析失败" : msg));
                }
            });
            dlg.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
                copyToClipboard(et.getText().toString());
                toast("已复制到剪贴板");
            });
        });
        dlg.show();
    }

    private void showNjustSync(boolean manual) {
        if (NjustSyncService.isRunning() || njustProbing) {
            toast("正在同步，请稍候");
            return;
        }
        // 新安装没有可复用的本机账号，无需加载两次登录页。
        if (prefs.njustId().isEmpty()) {
            showNjustCredentials(manual);
            return;
        }
        njustProbing = true;
        toast("正在检查登录状态…");
        NjustImporter.probeSession(this, verifiedPage -> {
            njustProbing = false;
            if (isFinishing() || isDestroyed()) return false;
            if (!resumed) {
                deferredLogin = true;
                deferredManual = manual;
                return false;
            }
            if (verifiedPage == null) {
                String password = prefs.njustPass();
                if (password.isEmpty()) showNjustCredentials(manual);
                else NjustImporter.login(this, prefs.njustId(), password, prefs.totalWeeks(), manual, true);
            } else if (manual) {
                NjustImporter.startManual(this, prefs.njustId(), "", prefs.totalWeeks());
            } else {
                try {
                    NjustSyncService.takeOver(this, prefs.njustId(), prefs.totalWeeks(), verifiedPage, null);
                    toast("正在后台同步");
                    return true;
                } catch (RuntimeException unavailable) {
                    toast("无法启动后台同步，请使用手动补读");
                }
            }
            return false;
        });
    }

    private void showNjustCredentials(boolean manual) {
        final EditText idEt = aiEditText(prefs.njustId(), false, "研究生学号");
        final EditText passEt = aiEditText("", true, "研究生系统密码");

        final CheckBox remember = new CheckBox(this);
        remember.setText("在此设备上记住密码");
        remember.setTextSize(11.5f);
        remember.setTextColor(C_SUB);
        remember.setChecked(false);

        TextView tip = new TextView(this);
        tip.setText(manual ? "在学校网页验证后，打开需要补读的页面。" : "在学校网页输入验证码，登录后自动同步。");
        tip.setTextSize(12f);
        tip.setTextColor(C_SUB);
        tip.setLineSpacing(dp(2), 1f);
        tip.setPadding(dp(2), dp(8), dp(2), 0);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(4), dp(20), 0);
        idEt.setContentDescription("研究生学号");
        passEt.setContentDescription("研究生系统密码");
        box.addView(idEt, new LinearLayout.LayoutParams(MATCH, dp(46)));
        LinearLayout.LayoutParams passLp = new LinearLayout.LayoutParams(MATCH, dp(46));
        passLp.topMargin = dp(10);
        passLp.bottomMargin = dp(5);
        box.addView(passEt, passLp);
        box.addView(remember);
        box.addView(tip);

        final AlertDialog dlg = new AlertDialog.Builder(this, R.style.DarkDialog)
                .setTitle(manual ? "手动补读" : "研究生系统")
                .setView(box)
                .setPositiveButton("继续", null)
                .setNegativeButton("取消", null)
                .create();
        dlg.setOnShowListener(x -> dlg.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    String sid = idEt.getText().toString().trim();
                    String pwd = passEt.getText().toString();
                    if (sid.isEmpty()) {
                        toast("请输入研究生学号");
                        return;
                    }
                    if (pwd.isEmpty()) {
                        toast("请输入研究生系统密码");
                        return;
                    }
                    dlg.dismiss();
                    NjustImporter.login(this, sid, pwd, prefs.totalWeeks(), manual, remember.isChecked());
                }));
        idEt.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_NEXT);
        passEt.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        passEt.setOnEditorActionListener((v, action, event) -> {
            if (action != android.view.inputmethod.EditorInfo.IME_ACTION_DONE) return false;
            return dlg.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        });
        dlg.show();
        if (idEt.length() > 0) passEt.requestFocus();
    }

    private final BroadcastReceiver syncReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            refreshFromPrefs(intent.getStringExtra(NjustSyncService.EXTRA_SUMMARY));
        }
    };

    /** 后台同步写完本机数据后，重新读取并刷新界面。 */
    private void refreshFromPrefs(String summary) {
        if (summary != null && !summary.isEmpty()) toast(summary);
        if (lastSync == prefs.lastSync()) return;
        lastSync = prefs.lastSync();
        loadSchoolData();
        String json = prefs.schedule();
        if (json != null) {
            try {
                applyData(ScheduleJson.parse(json), false);
            } catch (Exception ignored) {
            }
        }
        if (json == null && page == 0) rebuildAppsPage();
    }

    private void confirmResetSchedule() {
        new AlertDialog.Builder(this, R.style.DarkDialog)
                .setTitle("恢复示例课表")
                .setMessage("将用 5 条示例课程替换当前课表，确定恢复吗？")
                .setPositiveButton("恢复", (d, w) -> {
                    courses = CourseData.create();
                    try {
                        prefs.setSchedule(ScheduleJson.export(prefs, courses));
                    } catch (Exception ignored) {
                    }
                    if (grid != null) {
                        grid.setCourses(courses);
                        applyFilter(null, null);
                        grid.setSemester(prefs.totalWeeks(), prefs.startEpochDay());
                        grid.setToday(LocalDate.now().getDayOfWeek().getValue(), currentWeek());
                    }
                    updateHeader();
                    if (page == 0) rebuildAppsPage();
                    rebuildProfilePage();
                    syncReminders();
                    toast("已恢复示例课表");
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private static final String MANUAL_AI_PROMPT =
            "你是一个课程表识别助手。请把我接下来发给你的课程表图片转换成严格的 JSON，只输出 JSON，不要解释，不要 Markdown 代码块。\n"
                    + "\n"
                    + "JSON 格式：\n"
                    + "{\n"
                    + "  \"title\": \"学期名称（图片里有就填，没有就省略这个字段）\",\n"
                    + "  \"studentId\": \"学号（图片里有才填，没有就省略）\",\n"
                    + "  \"start\": \"YYYY-MM-DD（只有图片明确写了开学第一周周一时才填，否则省略）\",\n"
                    + "  \"weeks\": 20,\n"
                    + "  \"courses\": [\n"
                    + "    {\n"
                    + "      \"name\": \"课程名\",\n"
                    + "      \"class\": \"班级\",\n"
                    + "      \"teacher\": \"教师\",\n"
                    + "      \"room\": \"地点\",\n"
                    + "      \"day\": 1,\n"
                    + "      \"start\": 1,\n"
                    + "      \"end\": 3,\n"
                    + "      \"color\": \"#6C5CE7\",\n"
                    + "      \"weeks\": [[4, 6], [8, 13]]\n"
                    + "    }\n"
                    + "  ]\n"
                    + "}\n"
                    + "\n"
                    + "规则：\n"
                    + "1. day：1=周一，2=周二，…，7=周日。\n"
                    + "2. start/end：课程占用的节次，最小 1，最大 13；跨节课程 end 大于 start。\n"
                    + "   合并单元格必须取它覆盖的第一行和最后一行：例如从第 11 行到第 13 行，写 start=11、end=13，不要写成 12-13。判断结束行要看课程格子底边，不要只看文字所在的两行；例如格子从第 8 行延伸到第 10 行，就是 8-10 三节。\n"
                    + "3. weeks：教学周次，每项写成 [起始周, 结束周]；单周写 [4,4]；不连续的周次拆成多项，例如 [[4,6],[8,13]]。\n"
                    + "4. 同一门课在不同星期或不同节次，必须拆成多条课程；同一格有多门课也要拆开。\n"
                    + "5. name 只写课程名，不要带班级、教师、地点；class、teacher、room 分别填写；没有就留空字符串。\n"
                    + "6. 周次、星期、节次必须来自图片，不要猜测；图片缺少周次信息时统一用 [[1,20]]。\n"
                    + "7. color 从 [\"#6C5CE7\",\"#2F7A63\",\"#3B6FA8\",\"#B45F8C\",\"#C08A3E\"] 中选择。\n"
                    + "8. weeks 字段表示教学周数；不确定就填 20。\n"
                    + "9. 图片里的课程名如果是中文，请保留中文，不要翻译。\n"
                    + "10. 只输出一个 JSON 对象，不要输出任何其他文字。";

    private static final String[][] AI_PRESETS = {
            {"OpenAI", "https://api.openai.com/v1", "gpt-4.1-mini"},
            {"阿里云百炼", "https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen-vl-max"},
            {"智谱 AI", "https://open.bigmodel.cn/api/paas/v4", "glm-4v-flash"},
            {"硅基流动", "https://api.siliconflow.cn/v1", "Qwen/Qwen2.5-VL-72B-Instruct"},
            {"OpenRouter", "https://openrouter.ai/api/v1", "google/gemini-3.8-flash"},
            {"Cloudflare Workers AI", "https://api.cloudflare.com/client/v4/accounts/YOUR_ACCOUNT_ID/ai/v1",
                    "@cf/qwen/qwen3.8-27b"},
            {"自定义", "", ""},
    };

    private void showAiSettings(final boolean pickAfterSave) {
        final EditText baseEt = aiEditText(prefs.aiBaseUrl(), false, "接口地址，如 https://api.openai.com/v1");
        final EditText modelEt = aiEditText(prefs.aiModel(), false, "模型名，需要支持图片输入");
        final EditText keyEt = aiEditText(prefs.aiKey(), true, "API Key，只保存在本机");
        String cfAccount = prefs.aiCfAccount();
        if (cfAccount.isEmpty()) {
            String parsed = cloudflareAccountFromBase(prefs.aiBaseUrl());
            if (!parsed.equals("YOUR_ACCOUNT_ID")) cfAccount = parsed;
        }
        final EditText accountEt = aiEditText(cfAccount, false,
                "Cloudflare Account ID（32 位），仅 Cloudflare 需要");

        final TextView provider = new TextView(this);
        provider.setText("服务商  " + guessPresetName());
        provider.setTextSize(12.5f);
        provider.setTextColor(C_ACCENT);
        provider.setPadding(dp(2), dp(2), dp(2), dp(10));
        provider.setOnClickListener(v -> showPresetPicker(provider, baseEt, accountEt, modelEt));

        TextView tip = new TextView(this);
        tip.setText("支持 OpenAI 兼容的视觉接口；Cloudflare 选「Cloudflare Workers AI」，填 Account ID + API Token。\n"
                + "Account ID 在 Cloudflare 控制台的 Workers AI 页面右侧；Token 在 My Profile → API Tokens 创建，需 Workers AI 权限。\n"
                + "不知道模型名时，先填 Key，再点「获取模型列表」勾选。图片只发送给你填写的服务商，密钥只保存在本机。");
        tip.setTextSize(12f);
        tip.setTextColor(C_SUB);
        tip.setLineSpacing(dp(2), 1f);
        tip.setPadding(dp(2), dp(10), dp(2), 0);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(4), dp(20), 0);
        box.addView(provider);
        box.addView(fieldLabel("接口地址"));
        box.addView(baseEt);
        box.addView(fieldLabel("Cloudflare Account ID（仅 Cloudflare 需要）"));
        box.addView(accountEt);

        LinearLayout modelHeader = new LinearLayout(this);
        modelHeader.setOrientation(LinearLayout.HORIZONTAL);
        modelHeader.setGravity(Gravity.CENTER_VERTICAL);
        modelHeader.addView(fieldLabel("模型"), new LinearLayout.LayoutParams(0, WRAP, 1f));
        TextView fetch = textButton("获取模型列表", true);
        fetch.setTextSize(11.5f);
        fetch.setPadding(dp(8), dp(4), dp(8), dp(4));
        fetch.setOnClickListener(v -> fetchAiModels(baseEt, accountEt, keyEt, modelEt));
        modelHeader.addView(fetch);
        box.addView(modelHeader);
        box.addView(modelEt);

        box.addView(fieldLabel("API Key"));
        box.addView(keyEt);
        box.addView(tip);

        TextView manual = textButton("没有 API Key？复制提示词到其他 AI", true);
        manual.setGravity(Gravity.CENTER);
        manual.setPadding(0, dp(12), 0, dp(2));
        manual.setOnClickListener(v -> showManualPromptDialog());
        box.addView(manual);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(box, new FrameLayout.LayoutParams(MATCH, WRAP));

        final AlertDialog dlg = new AlertDialog.Builder(this, R.style.DarkDialog)
                .setTitle("AI 识别设置")
                .setView(scroll)
                .setPositiveButton("保存", null)
                .setNeutralButton("保存并选图", null)
                .setNegativeButton("取消", null)
                .create();

        dlg.setOnShowListener(x -> {
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                if (saveAiConfig(baseEt, accountEt, modelEt, keyEt)) dlg.dismiss();
            });
            dlg.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
                if (saveAiConfig(baseEt, accountEt, modelEt, keyEt)) {
                    dlg.dismiss();
                    pickScheduleImage();
                }
            });
        });
        dlg.show();
        if (pickAfterSave) {
            toast("填写服务商和 API Key 后，点「保存并选图」");
        }
    }

    private void showManualPromptDialog() {
        new AlertDialog.Builder(this, R.style.DarkDialog)
                .setTitle("不用 API 也能识图")
                .setMessage("把提示词和课表图片发给任意 AI（ChatGPT、豆包、通义等），让它返回 JSON，再粘贴回 App。\n\n"
                        + "1. 点「复制提示词」\n"
                        + "2. 在别的 AI 里发送课表图片，并粘贴提示词\n"
                        + "3. 复制它返回的 JSON\n"
                        + "4. 回到「课表数据」，选「导入或导出 JSON」，粘贴后保存并应用")
                .setPositiveButton("复制提示词", (d, w) -> {
                    copyToClipboard(MANUAL_AI_PROMPT);
                    toast("提示词已复制，去发给其他 AI 吧");
                })
                .setNeutralButton("复制并去粘贴", (d, w) -> {
                    copyToClipboard(MANUAL_AI_PROMPT);
                    toast("提示词已复制，识别完把 JSON 粘贴进来");
                    showScheduleDialog();
                })
                .setNegativeButton("关闭", null)
                .show();
    }

    private void showPresetPicker(final TextView provider, final EditText baseEt,
                                  final EditText accountEt, final EditText modelEt) {
        final String[] names = new String[AI_PRESETS.length];
        for (int i = 0; i < AI_PRESETS.length; i++) names[i] = AI_PRESETS[i][0];
        new AlertDialog.Builder(this, R.style.DarkDialog)
                .setTitle("选择服务商")
                .setItems(names, (d, which) -> {
                    provider.setText("服务商  " + names[which]);
                    if (which < AI_PRESETS.length - 1) {
                        String base = AI_PRESETS[which][1];
                        if (names[which].contains("Cloudflare")) {
                            String account = accountEt.getText().toString().trim();
                            base = cloudflareBase(account.isEmpty() ? "YOUR_ACCOUNT_ID" : account);
                        }
                        baseEt.setText(base);
                        modelEt.setText(AI_PRESETS[which][2]);
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private static String cloudflareBase(String account) {
        return "https://api.cloudflare.com/client/v4/accounts/" + account + "/ai/v1";
    }

    private static boolean isCloudflareBase(String base) {
        return base.contains("api.cloudflare.com/client/v4/accounts");
    }

    private static String cloudflareAccountFromBase(String base) {
        int i = base.indexOf("/accounts/");
        if (i < 0) return "";
        int start = i + "/accounts/".length();
        int end = base.indexOf('/', start);
        if (end <= start) return "";
        return base.substring(start, end);
    }

    private void fetchAiModels(final EditText baseEt, final EditText accountEt,
                              final EditText keyEt, final EditText modelEt) {
        String base = baseEt.getText().toString().trim();
        while (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        if (!base.startsWith("http://") && !base.startsWith("https://")) {
            toast("先把接口地址填成 http:// 或 https:// 开头");
            return;
        }
        if (base.contains("user/tokens/verify")) {
            toast("这是验证 Token 的地址，不是模型接口。请选「Cloudflare Workers AI」，填 Account ID 和 API Token");
            return;
        }

        final String key = keyEt.getText().toString().trim();
        final boolean cloudflare = isCloudflareBase(base);
        String accountText = accountEt.getText().toString().trim();
        if (cloudflare && accountText.isEmpty()) accountText = cloudflareAccountFromBase(base);
        final String account = accountText;

        if (cloudflare) {
            if (account.isEmpty() || account.equals("YOUR_ACCOUNT_ID")) {
                toast("请先填写 Cloudflare Account ID（32 位账户 ID）");
                return;
            }
            accountEt.setText(account);
            baseEt.setText(cloudflareBase(account));
        }

        final ProgressDialog progress = new ProgressDialog(this, android.R.style.Theme_Material_Dialog);
        progress.setMessage(cloudflare ? "正在向 Cloudflare 获取视觉模型列表…" : "正在向服务商获取模型列表…");
        progress.setCancelable(false);
        progress.show();

        AiScheduleImporter.ModelsCallback callback = new AiScheduleImporter.ModelsCallback() {
            @Override
            public void onSuccess(List<AiScheduleImporter.Model> models) {
                if (isFinishing() || isDestroyed()) return;
                progress.dismiss();
                showModelPicker(models, modelEt);
            }

            @Override
            public void onError(String message) {
                if (isFinishing() || isDestroyed()) return;
                progress.dismiss();
                new AlertDialog.Builder(MainActivity.this, R.style.DarkDialog)
                        .setTitle("获取模型列表失败")
                        .setMessage(message)
                        .setPositiveButton("知道了", null)
                        .show();
            }
        };

        if (cloudflare) {
            AiScheduleImporter.listCloudflareModels(account, key, callback);
        } else {
            AiScheduleImporter.listModels(base, key, callback);
        }
    }

    private static final String CLOUDFLARE_RECOMMENDED = "@cf/qwen/qwen3.8-27b";

    private void showModelPicker(List<AiScheduleImporter.Model> raw, final EditText modelEt) {
        List<AiScheduleImporter.Model> filtered = new ArrayList<>();
        for (AiScheduleImporter.Model m : raw) {
            if (m.textOutput && !looksNonChatModel(m.id)) filtered.add(m);
        }
        if (filtered.isEmpty()) filtered.addAll(raw);

        filtered.sort((a, b) -> {
            boolean ra = a.id.equals(CLOUDFLARE_RECOMMENDED);
            boolean rb = b.id.equals(CLOUDFLARE_RECOMMENDED);
            if (ra != rb) return ra ? -1 : 1;
            boolean va = isVisionModel(a);
            boolean vb = isVisionModel(b);
            if (va != vb) return va ? -1 : 1;
            return a.id.compareToIgnoreCase(b.id);
        });

        int max = Math.min(filtered.size(), 400);
        final String[] items = new String[max];
        int visionCount = 0;
        for (int i = 0; i < max; i++) {
            AiScheduleImporter.Model m = filtered.get(i);
            boolean vision = isVisionModel(m);
            if (vision) visionCount++;
            String prefix = m.id.equals(CLOUDFLARE_RECOMMENDED) ? "★ 推荐 · " : (vision ? "★ " : "");
            items[i] = prefix + m.id;
        }

        String title = "选择模型" + (visionCount > 0 ? "（★ 可能支持图片）" : "（未标注图片能力）");
        new AlertDialog.Builder(this, R.style.DarkDialog)
                .setTitle(title)
                .setItems(items, (d, which) -> {
                    String id = filtered.get(which).id;
                    modelEt.setText(id);
                    modelEt.setSelection(modelEt.getText().length());
                    toast("已选择：" + id);
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private static boolean isVisionModel(AiScheduleImporter.Model m) {
        return m.hasModalities ? m.vision : looksVisionModel(m.id);
    }

    private static boolean looksVisionModel(String id) {
        String s = id.toLowerCase(Locale.US);
        return s.contains("vl") || s.contains("vision") || s.contains("4o")
                || s.contains("4.1") || s.contains("gemini") || s.contains("glm-4v")
                || s.contains("llava") || s.contains("pixtral") || s.contains("internvl")
                || s.contains("minicpm-v") || s.contains("omni") || s.contains("gpt-5")
                || s.contains("o4") || s.contains("qvq") || s.contains("step-1v")
                || s.contains("yi-vl") || s.contains("molmo");
    }

    private static boolean looksNonChatModel(String id) {
        String s = id.toLowerCase(Locale.US);
        return s.contains("embed") || s.contains("rerank") || s.contains("whisper")
                || s.contains("tts") || s.contains("text-to-speech") || s.contains("speech")
                || s.contains("moderation") || s.contains("dall-e") || s.contains("dalle")
                || s.contains("gpt-image") || s.contains("stable-diffusion") || s.contains("sdxl")
                || s.contains("flux") || s.contains("midjourney") || s.contains("imagen")
                || s.contains("veo") || s.contains("sora") || s.contains("kling")
                || s.contains("audio") || s.contains("realtime") || s.contains("transcribe")
                || s.contains("-image") || s.endsWith(":batch")
                || s.contains("clef") || s.contains("clairic") || s.contains("guard");
    }

    private String guessPresetName() {
        String saved = prefs.aiBaseUrl();
        if (isCloudflareBase(saved)) return "Cloudflare Workers AI";
        for (int i = 0; i < AI_PRESETS.length - 1; i++) {
            if (AI_PRESETS[i][1].equals(saved)) return AI_PRESETS[i][0];
        }
        return "自定义";
    }

    private EditText aiEditText(String value, boolean password, String hint) {
        EditText et = new EditText(this);
        et.setText(value);
        et.setHint(hint);
        et.setSingleLine(true);
        et.setTextSize(13.5f);
        et.setTextColor(C_TEXT);
        et.setHintTextColor(C_DIM);
        et.setPadding(dp(10), dp(8), dp(10), dp(8));
        et.setBackground(roundedDrawable(0x26FFFFFF, 10));
        if (password) {
            et.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                    | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        } else {
            et.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                    | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        }
        et.setSelection(et.getText().length());
        return et;
    }

    private TextView fieldLabel(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(11f);
        tv.setTextColor(C_SUB);
        tv.setPadding(dp(2), dp(8), dp(2), dp(4));
        return tv;
    }

    private boolean saveAiConfig(EditText baseEt, EditText accountEt,
                                 EditText modelEt, EditText keyEt) {
        String base = baseEt.getText().toString().trim();
        String model = modelEt.getText().toString().trim();
        String key = keyEt.getText().toString().trim();
        String account = accountEt.getText().toString().trim();

        while (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        if (base.contains("user/tokens/verify")) {
            toast("这个地址是验证 Token 的，不是模型接口。请选「Cloudflare Workers AI」并填 Account ID");
            return false;
        }
        if (!base.startsWith("http://") && !base.startsWith("https://")) {
            toast("接口地址要以 http:// 或 https:// 开头");
            return false;
        }
        if (isCloudflareBase(base)) {
            if (account.isEmpty()) account = cloudflareAccountFromBase(base);
            if (account.isEmpty() || account.equals("YOUR_ACCOUNT_ID")) {
                toast("请填写 Cloudflare Account ID（32 位账户 ID）");
                return false;
            }
            base = cloudflareBase(account);
            baseEt.setText(base);
            baseEt.setSelection(baseEt.getText().length());
            accountEt.setText(account);
        }
        if (model.isEmpty()) {
            toast("请填写模型名");
            return false;
        }
        if (key.isEmpty()) {
            toast("请填写 API Key");
            return false;
        }

        prefs.setAiBaseUrl(base);
        prefs.setAiModel(model);
        prefs.setAiKey(key);
        prefs.setAiCfAccount(account);
        toast("AI 设置已保存");
        if (page == 2) rebuildProfilePage();
        return true;
    }

    private void pickScheduleImage() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("image/*");
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivityForResult(i, REQ_AI_IMAGE);
        } catch (Exception e) {
            toast("没有找到可用的图片选择器");
        }
    }

    private void startAiRecognition(final Bitmap bmp) {
        final String base = prefs.aiBaseUrl();
        final String model = prefs.aiModel();
        final String key = prefs.aiKey();
        if (key.isEmpty()) {
            if (!bmp.isRecycled()) bmp.recycle();
            showAiSettings(true);
            return;
        }

        String host = base;
        try {
            String h = Uri.parse(base).getHost();
            if (h != null) host = h;
        } catch (Exception ignored) {
        }

        final boolean[] started = {false};
        final AlertDialog confirm = new AlertDialog.Builder(this, R.style.DarkDialog)
                .setTitle("AI 识别课表")
                .setMessage("图片会发送到：" + host + "\n模型：" + model
                        + "\n\n识别会消耗你账号的 API 额度。")
                .setPositiveButton("开始识别", (d, w) -> {
                    started[0] = true;
                    runAiRecognition(bmp, base, model, key);
                })
                .setNegativeButton("取消", null)
                .create();
        confirm.setOnDismissListener(d -> {
            if (!started[0] && !bmp.isRecycled()) bmp.recycle();
        });
        confirm.show();
    }

    private void runAiRecognition(Bitmap bmp, String base, String model, String key) {
        final ProgressDialog progress = new ProgressDialog(this, android.R.style.Theme_Material_Dialog);
        progress.setMessage("正在识别，通常需要 10-60 秒，复杂图片可能更久…");
        progress.setCancelable(false);
        progress.show();

        AiScheduleImporter.recognize(bmp, base, model, key, new AiScheduleImporter.Callback() {
            @Override
            public void onSuccess(String json) {
                if (isFinishing() || isDestroyed()) return;
                progress.dismiss();
                showScheduleDialog(json, "AI 识别结果",
                        "这是 AI 识别出的课表，请核对课程、节次、周次后再保存。");
            }

            @Override
            public void onError(String message) {
                if (isFinishing() || isDestroyed()) return;
                progress.dismiss();
                new AlertDialog.Builder(MainActivity.this, R.style.DarkDialog)
                        .setTitle("识别失败")
                        .setMessage(message)
                        .setPositiveButton("检查 AI 设置", (d, w) -> showAiSettings(false))
                        .setNegativeButton("关闭", null)
                        .show();
            }
        });
    }

    private boolean copyToClipboard(String text) {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm == null) return false;
        cm.setPrimaryClip(ClipData.newPlainText("课表", text));
        return true;
    }

    private CharSequence clipboardText() {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm == null || !cm.hasPrimaryClip() || cm.getPrimaryClip() == null
                || cm.getPrimaryClip().getItemCount() == 0) {
            return null;
        }
        return cm.getPrimaryClip().getItemAt(0).coerceToText(this);
    }

    private void refreshSemester() {
        syncReminders();
        grid.setSemester(prefs.totalWeeks(), prefs.startEpochDay());
        week = Math.max(1, Math.min(prefs.totalWeeks(), week));
        int now = currentWeek();
        if (week == lastAutoWeek) week = now;
        lastAutoWeek = now;
        grid.setToday(LocalDate.now().getDayOfWeek().getValue(), now);
        updateHeader();
        if (page == 0) rebuildAppsPage();
    }

    // ------------------------------------------------------------------ 背景

    private void applyBackground() {
        if (!prefs.hasCustomBackground()) {
            bgSource = null;
            bgSourceKey = null;
            showDefaultBackground();
            return;
        }
        loadBackgroundSource();
        if (bgSource == null) {
            showDefaultBackground();
            return;
        }
        photoShade.setVisibility(View.VISIBLE);
        bgView.setImageBitmap(bgSource);
        glass.changed(content);
        applyBlur();
        bgView.setAlpha(Math.max(0.05f, prefs.bgAlpha() / 100f));
    }

    private void showDefaultBackground() {
        if (Build.VERSION.SDK_INT >= 31) bgView.setRenderEffect(null);
        bgView.setScaleX(1f);
        bgView.setScaleY(1f);
        photoShade.setVisibility(View.GONE);
        bgView.setImageDrawable(new AuroraBackground());
        glass.changed(content);
        bgView.setAlpha(Math.max(0.05f, prefs.bgAlpha() / 100f));
    }

    private void loadBackgroundSource() {
        String key = prefs.bgPath() != null ? prefs.bgPath() : prefs.bgUri();
        if (key == null) {
            bgSource = null;
            bgSourceKey = null;
            return;
        }
        if (key.equals(bgSourceKey) && bgSource != null && !bgSource.isRecycled()) return;
        Bitmap b = prefs.bgPath() != null
                ? decodeFile(key, 3200)
                : decodeUri(Uri.parse(key), 3200);
        bgSource = b;
        bgSourceKey = key;
    }

    private void applyBlur() {
        if (bgSource == null || bgSource.isRecycled()) return;
        boolean on = prefs.blur();
        if (Build.VERSION.SDK_INT >= 31) {
            bgView.setImageBitmap(bgSource);
            if (on) {
                float r = dpf(1.2f + prefs.blurAmount() * 0.12f);
                bgView.setRenderEffect(RenderEffect.createBlurEffect(r, r, Shader.TileMode.CLAMP));
                bgView.setScaleX(1.025f);
                bgView.setScaleY(1.025f);
            } else {
                bgView.setRenderEffect(null);
                bgView.setScaleX(1f);
                bgView.setScaleY(1f);
            }
        } else if (on) {
            glass.changed(content);
            bgView.setImageBitmap(blurFallback(bgSource, prefs.blurAmount()));
            bgView.setScaleX(1.03f);
            bgView.setScaleY(1.03f);
        } else {
            glass.changed(content);
            bgView.setImageBitmap(bgSource);
            bgView.setScaleX(1f);
            bgView.setScaleY(1f);
        }
        bgView.setAlpha(Math.max(0.05f, prefs.bgAlpha() / 100f));
    }

    private Bitmap decodeFile(String path, int maxDim) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(path, bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;

            int sample = 1;
            while (Math.max(bounds.outWidth, bounds.outHeight) / sample > maxDim) sample *= 2;

            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
            return BitmapFactory.decodeFile(path, opts);
        } catch (Exception e) {
            return null;
        }
    }

    private Bitmap decodeUri(Uri uri, int maxDim) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                if (in == null) return null;
                BitmapFactory.decodeStream(in, null, bounds);
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;

            int sample = 1;
            while (Math.max(bounds.outWidth, bounds.outHeight) / sample > maxDim) sample *= 2;

            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
            Bitmap bmp;
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                if (in == null) return null;
                bmp = BitmapFactory.decodeStream(in, null, opts);
            }
            if (bmp == null) return null;
            return rotateByExif(bmp, uri);
        } catch (Exception e) {
            return null;
        }
    }

    private Bitmap rotateByExif(Bitmap bmp, Uri uri) {
        int degrees = 0;
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            if (in != null) {
                ExifInterface exif = new ExifInterface(in);
                int o = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL);
                if (o == ExifInterface.ORIENTATION_ROTATE_90) degrees = 90;
                else if (o == ExifInterface.ORIENTATION_ROTATE_180) degrees = 180;
                else if (o == ExifInterface.ORIENTATION_ROTATE_270) degrees = 270;
            }
        } catch (Exception ignored) {
        }
        if (degrees == 0) return bmp;
        Matrix m = new Matrix();
        m.postRotate(degrees);
        Bitmap rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.getWidth(), bmp.getHeight(), m, true);
        if (rotated != bmp) bmp.recycle();
        return rotated;
    }

    private Bitmap blurFallback(Bitmap src, int amount) {
        int divisor = Math.max(2, Math.round(12f - amount * 0.09f));
        int sw = Math.max(16, src.getWidth() / divisor);
        int sh = Math.max(16, src.getHeight() / divisor);
        Bitmap small = Bitmap.createScaledBitmap(src, sw, sh, true);
        Bitmap out = Bitmap.createScaledBitmap(small, src.getWidth(), src.getHeight(), true);
        if (small != out) small.recycle();
        return out;
    }

    // ------------------------------------------------------------------ 裁剪背景

    private void recrop() {
        Bitmap bmp = null;
        String src = prefs.bgSourcePath();
        if (src != null) bmp = decodeFile(src, 2400);
        if (bmp == null && prefs.bgPath() != null) bmp = decodeFile(prefs.bgPath(), 2400);
        if (bmp == null && prefs.bgUri() != null) bmp = decodeUri(Uri.parse(prefs.bgUri()), 2400);
        if (bmp == null) {
            toast("找不到原图，请重新选择图片");
            return;
        }
        openCropper(bmp);
    }

    private void openCropper(final Bitmap source) {
        final Dialog dlg = new Dialog(this, android.R.style.Theme_Material_NoActionBar);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF0A1131);

        final CropView cropView = new CropView(this);
        cropView.setBitmap(source);
        root.addView(cropView, new FrameLayout.LayoutParams(MATCH, MATCH));

        View topScrim = new View(this);
        GradientDrawable ts = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xC0000000, 0x00000000});
        topScrim.setBackground(ts);
        root.addView(topScrim, new FrameLayout.LayoutParams(MATCH, dp(132)));

        final LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(6), dp(6), dp(6), 0);
        FrameLayout.LayoutParams tlp = new FrameLayout.LayoutParams(MATCH, WRAP, Gravity.TOP);
        root.addView(topBar, tlp);

        TextView cancel = textButton("取消", false);
        cancel.setOnClickListener(v -> dlg.dismiss());
        topBar.addView(cancel);

        TextView title = new TextView(this);
        title.setText("调整背景区域");
        title.setTextSize(15f);
        title.setTextColor(C_TEXT);
        title.setGravity(Gravity.CENTER);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        topBar.addView(title, new LinearLayout.LayoutParams(0, WRAP, 1f));

        TextView done = textButton("完成", true);
        topBar.addView(done);

        final TextView hint = new TextView(this);
        hint.setText("双指缩放 · 拖动选择要显示的区域");
        hint.setTextSize(11.5f);
        hint.setTextColor(0xD9FFFFFF);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(dp(16), dp(14), dp(16), dp(26));
        FrameLayout.LayoutParams hlp = new FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM);
        root.addView(hint, hlp);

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
                topBar.setPadding(dp(6), top + dp(6), dp(6), 0);
                hint.setPadding(dp(16), dp(14), dp(16), bottom + dp(26));
                return insets;
            }
        });

        done.setOnClickListener(v -> {
            int w = cropView.getWidth();
            int h = cropView.getHeight();
            if (w <= 0 || h <= 0) {
                dlg.dismiss();
                return;
            }
            float ratio = Math.min(1f, 1440f / w);
            int outW = Math.max(1, Math.round(w * ratio));
            int outH = Math.max(1, Math.round(h * ratio));
            Bitmap cropped = cropView.crop(outW, outH);
            String path = saveCropped(cropped);
            cropped.recycle();
            if (path == null) {
                toast("保存失败，请重试");
                return;
            }
            bgSource = null;
            bgSourceKey = null;
            dlg.dismiss();
            applyBackground();
            if (page == 2) rebuildProfilePage();
            toast("背景已更新");
        });

        dlg.setOnDismissListener(d -> {
            cropView.setBitmap(null);
            if (!source.isRecycled()) source.recycle();
        });

        dlg.setContentView(root);
        dlg.setCanceledOnTouchOutside(false);
        Window win = dlg.getWindow();
        if (win != null) {
            win.setBackgroundDrawable(new ColorDrawable(0xFF0A1131));
            win.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            win.setStatusBarColor(Color.TRANSPARENT);
            win.setNavigationBarColor(0x66000000);
            if (Build.VERSION.SDK_INT >= 30) win.setDecorFitsSystemWindows(false);
        }
        dlg.show();
        Window shown = dlg.getWindow();
        if (shown != null) {
            shown.setLayout(MATCH, MATCH);
            shown.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
        root.requestApplyInsets();
    }

    private String saveSourceImage(Bitmap bmp) {
        try {
            File f = new File(getFilesDir(), "background_src.jpg");
            try (OutputStream out = new FileOutputStream(f)) {
                bmp.compress(Bitmap.CompressFormat.JPEG, 92, out);
            }
            return f.getAbsolutePath();
        } catch (Exception e) {
            return null;
        }
    }

    private String saveCropped(Bitmap bmp) {
        try {
            File f = new File(getFilesDir(), "background_" + System.currentTimeMillis() + ".jpg");
            try (OutputStream out = new FileOutputStream(f)) {
                bmp.compress(Bitmap.CompressFormat.JPEG, 94, out);
            }
            String old = prefs.bgPath();
            prefs.setBgPath(f.getAbsolutePath());
            if (old != null && !old.equals(f.getAbsolutePath())) {
                //noinspection ResultOfMethodCallIgnored
                new File(old).delete();
            }
            return f.getAbsolutePath();
        } catch (Exception e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ 底部导航

    private LiquidNav buildNav() {
        LiquidNav bar = new LiquidNav(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackground(glass.surface(bar, GlassSurface.NAV, 28));
        bar.setOnDragSelect(this::selectPage);
        bar.setElevation(dpf(4));
        bar.setPadding(dp(4), dp(4), dp(4), dp(4));
        addNavItem(bar, 0, R.drawable.ic_apps, "概览");
        addNavItem(bar, 1, R.drawable.ic_grid, "课表");
        addNavItem(bar, 2, R.drawable.ic_settings, "设置");
        return bar;
    }

    private void addNavItem(LinearLayout bar, final int index, int icon, String label) {
        LinearLayout item = new LinearLayout(this);
        item.setOrientation(LinearLayout.HORIZONTAL);
        item.setGravity(Gravity.CENTER);
        item.setContentDescription(label);
        item.setFocusable(true);
        item.setOnClickListener(v -> selectPage(index));
        bar.addView(item, new LinearLayout.LayoutParams(0, MATCH, 1f));

        ImageView iv = new ImageView(this);
        iv.setImageResource(icon);
        item.addView(iv, new LinearLayout.LayoutParams(dp(21), dp(21)));

        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tv.setTextSize(13f);
        tv.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(WRAP, WRAP);
        tp.leftMargin = dp(7);
        item.addView(tv, tp);

        navIcons[index] = iv;
        navLabels[index] = tv;
    }

    private void selectPage(int index) {
        boolean changed = index != page;
        if (!changed && nav.getChildAt(index).isSelected()) {
            if (index == 0 && gradeDetail.getVisibility() == View.VISIBLE) closeGradesPage();
            return;
        }
        nav.select(index, changed);
        page = index;
        appsList.removeCallbacks(refreshAgenda);
        if (index == 0) {
            if (pageApps.getVisibility() == View.GONE) closeGradesPage();
            refreshAgenda.run();
        }
        if (index == 2 && pageProfile.getVisibility() == View.GONE) rebuildProfilePage();
        transition.show(index, changed);
        for (int i = 0; i < navIcons.length; i++) {
            boolean active = i == index;
            int color = active ? Color.WHITE : 0xFFE2ECFF;
            navIcons[i].setColorFilter(color);
            navLabels[i].setTextColor(color);
            View tab = nav.getChildAt(i);
            tab.setSelected(active);
            tab.animate().cancel();
            float scale = active ? 1.05f : 1f;
            if (changed && android.animation.ValueAnimator.areAnimatorsEnabled()) {
                tab.animate().scaleX(scale).scaleY(scale).setDuration(240)
                        .setInterpolator(new android.view.animation.OvershootInterpolator(1.3f)).start();
            } else {
                tab.setScaleX(scale);
                tab.setScaleY(scale);
            }
        }
    }

    // ------------------------------------------------------------------ 小工具

    private Context dialogContext() {
        return new ContextThemeWrapper(this, R.style.DarkDialog);
    }

    private TextView pageTitle(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(23f);
        t.setTextColor(C_TEXT);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setPadding(dp(4), dp(8), 0, dp(8));
        return t;
    }

    private GradientDrawable surface(int start, int end, int radius) {
        GradientDrawable drawable = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{start, end});
        drawable.setCornerRadius(dp(radius));
        drawable.setStroke(Math.max(1, dp(.6f)), 0x38D6EBFF);
        return drawable;
    }

    private LinearLayout card() {
        return glassCard(GlassSurface.CARD);
    }

    private LinearLayout glassCard(int kind) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(glass.surface(c, kind, 22));
        c.setClipToOutline(true);
        return c;
    }

    private LinearLayout.LayoutParams cardLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, WRAP);
        lp.topMargin = dp(12);
        return lp;
    }

    private TextView cardHeader(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(13f);
        t.setTextColor(C_ACCENT);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setPadding(dp(16), dp(15), dp(16), dp(8));
        return t;
    }

    private TextView textButton(String s, boolean accent) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(14.5f);
        t.setTextColor(accent ? C_ACCENT : C_TEXT);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setPadding(dp(14), dp(9), dp(14), dp(9));
        t.setBackground(ripple(dp(18)));
        t.setClickable(true);
        return t;
    }

    private RippleDrawable ripple(float radiusDp) {
        return new RippleDrawable(ColorStateList.valueOf(0x26FFFFFF), null,
                radiusDp > 0 ? roundedDrawable(0xFFFFFFFF, radiusDp) : null);
    }

    private GradientDrawable roundedDrawable(int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    private int dp(float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                getResources().getDisplayMetrics()));
    }

    private float dpf(float v) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                getResources().getDisplayMetrics());
    }

    private static String md(LocalDate d) {
        return String.format(Locale.US, "%02d/%02d", d.getMonthValue(), d.getDayOfMonth());
    }

    private static String weekday(LocalDate d) {
        return "周" + "一二三四五六日".charAt(d.getDayOfWeek().getValue() - 1);
    }

    private void toast(String s) {
        android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show();
    }

    private interface TextConsumer {
        void accept(String value);
    }
}
