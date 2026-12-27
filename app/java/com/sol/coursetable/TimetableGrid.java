package com.sol.coursetable;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Shader;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.animation.DecelerateInterpolator;
import android.widget.OverScroller;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 自绘课程表网格：固定表头、上下滚动、左右跟手滑动切换周次。
 */
public class TimetableGrid extends View {

    public interface Listener {
        void onCourseClick(Course course);

        void onWeekChanged(int week);
    }

    public static final String[] PERIOD_TIME = {
            "08:00", "08:50", "09:40", "10:40", "11:30",
            "14:00", "14:50", "15:50", "16:40", "17:30",
            "19:00", "19:50", "20:40"
    };

    private static final int[] PERIOD_MINUTES = new int[PERIOD_TIME.length];
    /** 一节课的时长，用于估算最后一节的结束时间 */
    public static final int CLASS_MINUTES = 45;

    static {
        for (int i = 0; i < PERIOD_TIME.length; i++) {
            String[] hm = PERIOD_TIME[i].split(":");
            PERIOD_MINUTES[i] = Integer.parseInt(hm[0]) * 60 + Integer.parseInt(hm[1]);
        }
    }

    /** 某节次的开始时间，从 0 点起算的分钟数 */
    public static int periodStartMinutes(int period) {
        return PERIOD_MINUTES[Math.max(0, Math.min(PERIOD_MINUTES.length - 1, period - 1))];
    }

    /** 某节次的结束时间，HH:mm */
    public static String periodEndTime(int period) {
        int m = periodStartMinutes(period) + CLASS_MINUTES;
        return String.format(Locale.US, "%02d:%02d", (m / 60) % 24, m % 60);
    }

    private static final String[] DAY_NAMES = {"一", "二", "三", "四", "五", "六", "日"};
    private static final int PERIODS = 13;

    private static final int HEADER_BG = 0x14D3EBFF;
    private static final int LINE = 0x26DCEEFF;
    private static final int TEXT_MAIN = 0xFFFFFFFF;
    private static final int TEXT_DIM = 0xFFE3EDFF;
    private static final int TODAY_TINT = 0x166BE7FF;
    private static final int TODAY_PILL = 0x774378E1;
    private static final int NOW_LINE = 0xFFFF7667;

    private static final float NAME_SIZE_DP = 11.5f;
    private static final float META_SIZE_DP = 9.5f;

    /** 一门课在网格里的实际位置；绘制和点击共用同一份。 */
    private static final class Block {
        Course course;
        final RectF rect = new RectF();
        boolean current;
        int tint;
        Shader gradient;
    }

    private final float dp;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ghostStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint text = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Path clip = new Path();
    private final RectF tmp = new RectF();

    private final List<Course> courses = new ArrayList<>();
    private final Map<Integer, List<Block>> weekBlocks = new HashMap<>();
    private final Map<Integer, String[]> weekDates = new HashMap<>();
    private static final Typeface MEDIUM = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private static final Typeface NORMAL = Typeface.create("sans-serif", Typeface.NORMAL);
    private final List<Course> currentCourses = new ArrayList<>();
    private final List<Block> ghostBlocks = new ArrayList<>();
    private final List<Integer> columnEnds = new ArrayList<>();
    private final List<Integer> columnOf = new ArrayList<>();
    private final Map<String, StaticLayout> layouts = new HashMap<>();
    private Listener listener;

    private int week = 1;
    private int totalWeeks = 20;
    private long startEpochDay = LocalDate.of(2026, 8, 24).toEpochDay();
    private int todayDay = 0;
    private int todayWeek = 0;

    private boolean showNonCurrent;
    private String highlightKey;

    private float scrollY = 0f;
    private float maxScroll = 0f;

    private float offsetX = 0f;
    private int pendingWeek = 0;
    private float pendingOffset = 0f;
    private ValueAnimator slideAnim;

    private final OverScroller scroller;
    private final int touchSlop;
    private VelocityTracker velocity;

    private float downX, downY, lastX, lastY;
    private int axis = 0;

    private final Runnable minuteTick = new Runnable() {
        @Override
        public void run() {
            invalidate();
            postDelayed(this, 60_000L);
        }
    };

    public TimetableGrid(Context context) {
        super(context);
        dp = context.getResources().getDisplayMetrics().density;
        scroller = new OverScroller(context);
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        ghostStroke.setStyle(Paint.Style.STROKE);
        ghostStroke.setStrokeWidth(dp * 1f);
        ghostStroke.setPathEffect(new DashPathEffect(new float[]{dp * 4f, dp * 3f}, 0f));
        setClickable(true);
        setFocusable(true);
    }

    public static String keyOf(Course c) {
        return c.name + "|" + c.clazz;
    }

    public void setListener(Listener l) {
        listener = l;
    }

    public void setCourses(List<Course> list) {
        courses.clear();
        courses.addAll(list);
        layouts.clear();
        weekBlocks.clear();
        invalidate();
    }

    public void setWeek(int w) {
        cancelSlide();
        week = w;
        pendingWeek = 0;
        offsetX = 0f;
        pendingOffset = 0f;
        invalidate();
    }

    public void setSemester(int weeks, long start) {
        totalWeeks = Math.max(1, weeks);
        if (startEpochDay != start) weekDates.clear();
        startEpochDay = start;
        invalidate();
    }

    public void setToday(int dayOfWeek, int currentWeek) {
        todayDay = dayOfWeek;
        todayWeek = currentWeek;
        invalidate();
    }

    /** 非本周课程是否用灰色占位块显示 */
    public void setShowNonCurrent(boolean v) {
        if (showNonCurrent != v) weekBlocks.clear();
        showNonCurrent = v;
        invalidate();
    }

    /** 只高亮 keyOf(course) 命中的课程块，其余压暗；传 null 取消筛选 */
    public void setHighlight(String key) {
        highlightKey = key;
        invalidate();
    }

    public void scrollToTop() {
        scrollY = 0f;
        if (scroller != null) scroller.forceFinished(true);
        invalidate();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        postDelayed(minuteTick, 60_000L);
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        removeCallbacks(minuteTick);
        cancelSlide();
        releaseVelocity();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        super.onSizeChanged(w, h, oldW, oldH);
        weekBlocks.clear();
        layouts.clear();
        scrollToTop();
    }

    private float timeW() {
        return dp * (getWidth() < dp * 350 ? 32f : 37f);
    }

    private float headerH() {
        return dp * 43f;
    }

    private float rowH() {
        // 只在分屏等极矮窗口保留滚动，防止节次和时间互相覆盖。
        return Math.max(dp * 25f, (getHeight() - headerH()) / PERIODS);
    }

    private float colW() {
        return (getWidth() - timeW()) / 7f;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        float headerH = headerH();
        float rowH = rowH();
        float contentH = headerH + rowH * PERIODS;

        maxScroll = contentH - h > 0.5f ? contentH - h : 0f;
        if (scrollY > maxScroll) scrollY = maxScroll;
        if (scrollY < 0f) scrollY = 0f;

        tmp.set(0, 0, w, h);
        fill.setStyle(Paint.Style.FILL);

        canvas.save();
        clip.reset();
        clip.addRoundRect(tmp, dp * 19f, dp * 19f, Path.Direction.CW);
        canvas.clipPath(clip);

        drawWeekLayer(canvas, week, offsetX, w, h);
        if (pendingWeek > 0) {
            drawWeekLayer(canvas, pendingWeek, pendingOffset, w, h);
        }

        canvas.restore();
    }

    private void drawWeekLayer(Canvas canvas, int layerWeek, float dx, int w, int h) {
        float timeW = timeW();
        float headerH = headerH();
        float rowH = rowH();
        float colW = colW();

        canvas.save();
        canvas.translate(dx, 0f);
        canvas.clipRect(0, 0, w, h);

        // 周末列轻微压暗
        fill.setColor(0x07000000);
        canvas.drawRect(timeW + colW * 5f, 0, w, h, fill);

        // 今天所在列：更明显的整列高亮
        if (todayWeek == layerWeek && todayDay >= 1 && todayDay <= 7) {
            fill.setColor(TODAY_TINT);
            canvas.drawRect(timeW + (todayDay - 1) * colW, 0, timeW + todayDay * colW, h, fill);
        }

        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(Math.max(1f, dp * 0.6f));
        stroke.setColor(LINE);
        for (int i = 0; i <= 7; i++) {
            float x = timeW + i * colW;
            canvas.drawLine(x, 0, x, h, stroke);
        }

        canvas.save();
        canvas.clipRect(0, headerH, w, h);
        canvas.translate(0f, headerH - scrollY);

        for (int i = 0; i <= PERIODS; i++) {
            float y = i * rowH;
            boolean breakAfter = i == 5 || i == 10;
            stroke.setColor(breakAfter ? 0x4BB7D5F4 : LINE);
            canvas.drawLine(breakAfter ? 0 : timeW, y, timeW + colW * 7f, y, stroke);
        }

        int nowPeriod = todayWeek == layerWeek ? currentPeriod() : 0;
        text.setTextAlign(Paint.Align.CENTER);
        for (int i = 0; i < PERIODS; i++) {
            float cy = i * rowH + rowH / 2f;
            if (i + 1 == nowPeriod) {
                tmp.set(dp * 6f, cy - dp * 12f, timeW - dp * 6f, cy + dp * 12f);
                fill.setColor(TODAY_PILL);
                canvas.drawRoundRect(tmp, dp * 12f, dp * 12f, fill);
            }
            text.setTypeface(MEDIUM);
            text.setTextSize(dp * (rowH < dp * 30 ? 11f : 13f));
            text.setColor(TEXT_MAIN);
            canvas.drawText(String.valueOf(i + 1), timeW / 2f, cy - dp * 1.5f, text);

            text.setTypeface(NORMAL);
            text.setTextSize(dp * 8.5f);
            text.setColor(TEXT_DIM);
            canvas.drawText(PERIOD_TIME[i], timeW / 2f, cy + dp * 9f, text);
        }

        for (Block b : blocksFor(layerWeek)) drawBlock(canvas, b);

        drawNowLine(canvas, layerWeek, timeW, colW);

        canvas.restore();

        // 表头透出背景，课程内容单独裁剪在下方。
        fill.setColor(HEADER_BG);
        canvas.drawRect(0, 0, w, headerH, fill);

        String[] dates = weekDates.get(layerWeek);
        if (dates == null) {
            LocalDate monday = LocalDate.ofEpochDay(startEpochDay + (layerWeek - 1) * 7L);
            dates = new String[7];
            for (int i = 0; i < 7; i++) {
                LocalDate date = monday.plusDays(i);
                dates[i] = date.getMonthValue() + "/" + date.getDayOfMonth();
            }
            weekDates.put(layerWeek, dates);
        }
        text.setTextAlign(Paint.Align.CENTER);
        text.setTypeface(NORMAL);
        text.setTextSize(dp * 10);
        text.setColor(TEXT_DIM);
        canvas.drawText("节次", timeW / 2f, headerH / 2 + dp * 4, text);
        for (int d = 1; d <= 7; d++) {
            float cx = timeW + (d - 1) * colW + colW / 2f;
            boolean isToday = todayWeek == layerWeek && todayDay == d;

            if (isToday) {
                tmp.set(cx - colW * 0.39f, dp * 3f, cx + colW * 0.39f, headerH - dp * 3f);
                fill.setColor(0xC3DEFFFF);
                canvas.drawRoundRect(tmp, dp * 11f, dp * 11f, fill);
            }

            text.setTypeface(MEDIUM);
            text.setTextSize(dp * 13f);
            text.setColor(isToday ? 0xFF071C44 : TEXT_MAIN);
            canvas.drawText(DAY_NAMES[d - 1], cx, dp * 18f, text);
            text.setTypeface(NORMAL);
            text.setTextSize(dp * 9.5f);
            text.setColor(isToday ? 0xFF071C44 : TEXT_DIM);
            canvas.drawText(dates[d - 1], cx, dp * 33f, text);
        }

        stroke.setColor(LINE);
        canvas.drawLine(0, headerH, w, headerH, stroke);

        canvas.restore();
    }

    /**
     * 按星期把课程排进网格：同一时段互相重叠的课程分列并排，
     * 非本周课程（可选）放在最底层画成灰色占位块。
     */
    private List<Block> blocksFor(int layerWeek) {
        List<Block> out = weekBlocks.get(layerWeek);
        if (out != null) return out;
        out = new ArrayList<>();
        ghostBlocks.clear();

        float timeW = timeW();
        float rowH = rowH();
        float colW = colW();
        float inset = dp * 1.5f;

        for (int d = 1; d <= 7; d++) {
            currentCourses.clear();
            for (Course c : courses) {
                if (c.day != d) continue;
                if (c.inWeek(layerWeek)) {
                    currentCourses.add(c);
                } else if (showNonCurrent) {
                    Block b = new Block();
                    b.course = c;
                    b.current = false;
                    b.rect.set(timeW + (d - 1) * colW + inset,
                            (c.start - 1) * rowH + inset,
                            timeW + d * colW - inset,
                            c.end * rowH - inset);
                    ghostBlocks.add(b);
                }
            }
            if (currentCourses.isEmpty()) continue;

            currentCourses.sort((a, b) -> a.start != b.start
                    ? Integer.compare(a.start, b.start)
                    : Integer.compare(b.end, a.end));

            int i = 0;
            while (i < currentCourses.size()) {
                int j = i;
                int clusterEnd = currentCourses.get(i).end;
                while (j < currentCourses.size() && currentCourses.get(j).start <= clusterEnd) {
                    clusterEnd = Math.max(clusterEnd, currentCourses.get(j).end);
                    j++;
                }

                columnEnds.clear();
                columnOf.clear();
                for (int k = i; k < j; k++) {
                    Course c = currentCourses.get(k);
                    int col = -1;
                    for (int q = 0; q < columnEnds.size(); q++) {
                        if (columnEnds.get(q) < c.start) {
                            col = q;
                            columnEnds.set(q, c.end);
                            break;
                        }
                    }
                    if (col < 0) {
                        col = columnEnds.size();
                        columnEnds.add(c.end);
                    }
                    columnOf.add(col);
                }

                int columns = columnEnds.size();
                float usable = colW - inset * 2f;
                float each = usable / columns;
                float dayLeft = timeW + (d - 1) * colW;
                for (int k = i; k < j; k++) {
                    Course c = currentCourses.get(k);
                    int col = columnOf.get(k - i);
                    Block b = new Block();
                    b.course = c;
                    b.current = true;
                    float left = dayLeft + inset + col * each;
                    float right = col == columns - 1
                            ? dayLeft + colW - inset
                            : left + each - dp * 1.5f;
                    b.rect.set(left, (c.start - 1) * rowH + inset, right, c.end * rowH - inset);
                    out.add(b);
                }
                i = j;
            }
        }

        out.addAll(0, ghostBlocks);
        for (Block b : out) {
            b.tint = courseTint(b.course.color);
            if (b.current) {
                b.gradient = new LinearGradient(b.rect.left, b.rect.top, b.rect.right, b.rect.bottom,
                        new int[]{frost(b.tint, 104), frost(b.tint, 42), frost(b.tint, 12)},
                        new float[]{0, .32f, 1}, Shader.TileMode.CLAMP);
            }
        }
        weekBlocks.put(layerWeek, out);
        return out;
    }

    /** 只调整显示颜色。保护深色文字的对比度，保留课程原有的色相。 */
    static int courseTint(int color) {
        float[] hsv = new float[3];
        Color.colorToHSV(color, hsv);
        hsv[1] = Math.min(.65f, hsv[1] * 1.08f);
        hsv[2] = 1f;
        int tint = Color.HSVToColor(hsv);
        while (Color.luminance(tint) < .39f && hsv[1] > .05f) {
            hsv[1] -= .035f;
            tint = Color.HSVToColor(hsv);
        }
        return tint;
    }

    private static int frost(int tint, int white) {
        int channel = 255 - white;
        return Color.rgb(white + Color.red(tint) * channel / 255,
                white + Color.green(tint) * channel / 255, white + Color.blue(tint) * channel / 255);
    }

    private void drawBlock(Canvas canvas, Block b) {
        Course c = b.course;
        boolean filtered = highlightKey != null && !highlightKey.equals(keyOf(c));
        float radius = Math.min(dp * 8f, b.rect.width() / 3f);
        fill.setColor(b.tint);
        fill.setShader(b.gradient);
        fill.setAlpha(!b.current ? 25 : filtered ? 58 : 223);
        canvas.drawRoundRect(b.rect, radius, radius, fill);
        fill.setShader(null);
        if (!b.current) {
            ghostStroke.setColor(b.tint);
            ghostStroke.setAlpha(135);
            canvas.drawRoundRect(b.rect, radius, radius, ghostStroke);
        } else if (!filtered) {
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(dp * (highlightKey != null ? 1.6f : .7f));
            stroke.setColor(highlightKey != null ? TEXT_MAIN : 0x9AE7FAFF);
            canvas.drawRoundRect(b.rect, radius, radius, stroke);
        }

        float padX = b.rect.width() < dp * 28 ? dp : dp * 2.5f;
        float padY = b.rect.height() < dp * 32 ? dp * 2 : dp * 4;
        float innerW = b.rect.width() - 2 * padX;
        float innerH = b.rect.height() - 2 * padY;
        if (innerW < dp * 4 || innerH < dp * 10) return;
        boolean dim = !b.current || filtered;
        // 节次在左栏已有标注。优先给课程名和地点留空间，详情始终保留完整字段。
        boolean room = b.current && !c.room.isEmpty() && innerH >= dp * 42 && innerW >= dp * 24;
        float available = innerH - (room ? dp * 14 : 0);
        float size = nameSize(innerW);
        int lines = Math.max(1, Math.min(6, (int) (available / (size * 1.20f))));
        StaticLayout layout = layoutFor(c.name, innerW, lines, dim);
        while (lines > 1 && layout.getHeight() > available) {
            layout = layoutFor(c.name, innerW, --lines, dim);
        }

        canvas.save();
        canvas.clipRect(b.rect);
        canvas.translate(b.rect.left + padX, b.rect.top + padY);
        canvas.save();
        canvas.clipRect(0, 0, innerW, available);
        layout.draw(canvas);
        canvas.restore();
        if (room) {
            text.setTextAlign(Paint.Align.LEFT);
            text.setTypeface(NORMAL);
            text.setTextSize(dp * META_SIZE_DP);
            text.setColor(dim ? 0xBFFFFFFF : 0xFF071631);
            canvas.drawText(TextUtils.ellipsize(c.room, text, innerW, TextUtils.TruncateAt.END).toString(),
                    0, innerH - dp, text);
        }
        canvas.restore();
    }

    private float nameSize(float width) {
        // 普通单列尽量排下三个汉字；冲突分栏时仍保留最低字号。
        return Math.max(dp * 10, Math.min(dp * NAME_SIZE_DP, ((int) width - 1) / 3f));
    }

    private StaticLayout layoutFor(String s, float width, int maxLines, boolean dim) {
        String key = s + "#" + (int) width + "#" + maxLines + (dim ? "#d" : "");
        StaticLayout layout = layouts.get(key);
        if (layout == null) {
            TextPaint p = new TextPaint(TextPaint.ANTI_ALIAS_FLAG);
            p.setColor(dim ? 0xAAFFFFFF : 0xFF081731);
            p.setTextSize(nameSize(width));
            p.setTypeface(MEDIUM);
            layout = StaticLayout.Builder.obtain(s, 0, s.length(), p, Math.max(1, (int) width))
                    .setBreakStrategy(android.text.Layout.BREAK_STRATEGY_BALANCED)
                    .setHyphenationFrequency(android.text.Layout.HYPHENATION_FREQUENCY_NORMAL)
                    .setIncludePad(false)
                    .setMaxLines(maxLines)
                    .setEllipsize(TextUtils.TruncateAt.END)
                    .setLineSpacing(0f, 1.02f)
                    .build();
            layouts.put(key, layout);
        }
        return layout;
    }

    // ---------------- 当前时间 ----------------

    private int nowMinutes() {
        LocalTime t = LocalTime.now();
        return t.getHour() * 60 + t.getMinute();
    }

    /** 当前所在节次（1 起），不在上课时段返回 0 */
    private int currentPeriod() {
        int now = nowMinutes();
        int p = -1;
        for (int i = 0; i < PERIOD_MINUTES.length; i++) {
            if (PERIOD_MINUTES[i] <= now) p = i;
        }
        if (p < 0) return 0;
        int next = PERIOD_MINUTES[p] + CLASS_MINUTES;
        return now < next ? p + 1 : 0;
    }

    /** 当前时间线在内容区里的 y；不在上课时段返回 -1 */
    private float nowLineY() {
        int now = nowMinutes();
        int p = -1;
        for (int i = 0; i < PERIOD_MINUTES.length; i++) {
            if (PERIOD_MINUTES[i] <= now) p = i;
        }
        if (p < 0) return -1f;
        int next = PERIOD_MINUTES[p] + CLASS_MINUTES;
        if (now >= next) return -1f;
        float frac = (now - PERIOD_MINUTES[p]) / (float) (next - PERIOD_MINUTES[p]);
        return (p + frac) * rowH();
    }

    private void drawNowLine(Canvas canvas, int layerWeek, float timeW, float colW) {
        if (todayWeek != layerWeek || todayDay < 1 || todayDay > 7) return;
        float y = nowLineY();
        if (y < 0f) return;

        float x0 = timeW + (todayDay - 1) * colW;
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(dp * 1.6f);
        stroke.setColor(NOW_LINE);
        canvas.drawLine(x0, y, x0 + colW, y, stroke);
        stroke.setStyle(Paint.Style.FILL);

        fill.setColor(NOW_LINE);
        canvas.drawCircle(x0 + dp * 3.5f, y, dp * 3.5f, fill);
    }

    // ---------------- 触摸交互 ----------------

    private void releaseVelocity() {
        if (velocity != null) velocity.recycle();
        velocity = null;
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (velocity == null) velocity = VelocityTracker.obtain();
        velocity.addMovement(event);

        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (slideAnim != null) {
                    slideAnim.cancel();
                    slideAnim = null;
                }
                offsetX = 0f;
                pendingWeek = 0;
                pendingOffset = 0f;
                scroller.forceFinished(true);
                downX = lastX = event.getX();
                downY = lastY = event.getY();
                axis = 0;
                return true;

            case MotionEvent.ACTION_MOVE: {
                float x = event.getX();
                float y = event.getY();
                float dx = x - downX;
                float dy = y - downY;

                if (axis == 0) {
                    if (Math.abs(dx) > touchSlop && Math.abs(dx) > Math.abs(dy)) axis = 2;
                    else if (Math.abs(dy) > touchSlop) axis = 1;
                }

                if (axis == 1 && maxScroll > 0) {
                    scrollY += lastY - y;
                    if (scrollY < 0f) scrollY = 0f;
                    if (scrollY > maxScroll) scrollY = maxScroll;
                    invalidate();
                } else if (axis == 2) {
                    float width = getWidth();
                    boolean forward = dx < 0;
                    boolean canMove = forward ? week < totalWeeks : week > 1;
                    if (canMove) {
                        offsetX = Math.max(-width, Math.min(width, dx));
                        pendingWeek = forward ? week + 1 : week - 1;
                        pendingOffset = offsetX + (forward ? width : -width);
                    } else {
                        // 首尾周加阻尼
                        offsetX = dx * 0.28f;
                        pendingWeek = 0;
                    }
                    invalidate();
                }

                lastX = x;
                lastY = y;
                return true;
            }

            case MotionEvent.ACTION_UP: {
                float x = event.getX();
                float y = event.getY();
                float dx = x - downX;
                float dy = y - downY;

                if (axis == 2) {
                    float width = getWidth();
                    velocity.computeCurrentVelocity(1000);
                    float vx = velocity.getXVelocity();
                    boolean flung = offsetX * vx > 0 && Math.abs(vx) > dp * 320f;
                    boolean past = pendingWeek > 0
                            && (Math.abs(offsetX) > width * 0.22f || flung);
                    if (past) {
                        float target = offsetX < 0 ? -width : width;
                        animateOffset(offsetX, target, 190, this::commitWeek);
                    } else {
                        animateOffset(offsetX, 0f, 170, () -> {
                            pendingWeek = 0;
                            pendingOffset = 0f;
                        });
                    }
                } else if (axis == 0 && Math.abs(dx) < touchSlop && Math.abs(dy) < touchSlop) {
                    handleTap(x, y);
                } else if (axis == 1) {
                    velocity.computeCurrentVelocity(1000);
                    float vy = velocity.getYVelocity();
                    if (maxScroll > 0 && Math.abs(vy) > dp * 90f) {
                        scroller.fling(0, (int) scrollY, 0, (int) (-vy), 0, 0, 0, (int) maxScroll);
                        postInvalidateOnAnimation();
                    }
                }
                axis = 0;
                releaseVelocity();
                return true;
            }

            case MotionEvent.ACTION_CANCEL: {
                if (axis == 2) {
                    animateOffset(offsetX, 0f, 150, () -> {
                        pendingWeek = 0;
                        pendingOffset = 0f;
                    });
                }
                axis = 0;
                releaseVelocity();
                return true;
            }

            default:
                return super.onTouchEvent(event);
        }
    }

    private void commitWeek() {
        if (pendingWeek <= 0) return;
        week = pendingWeek;
        pendingWeek = 0;
        offsetX = 0f;
        pendingOffset = 0f;
        invalidate();
        if (listener != null) listener.onWeekChanged(week);
    }

    private void cancelSlide() {
        if (slideAnim != null) {
            slideAnim.cancel();
            slideAnim = null;
        }
    }

    private void animateOffset(float from, float to, long duration, Runnable end) {
        cancelSlide();
        slideAnim = ValueAnimator.ofFloat(from, to);
        slideAnim.setDuration(duration);
        slideAnim.setInterpolator(new DecelerateInterpolator(1.5f));
        slideAnim.addUpdateListener(a -> {
            offsetX = (Float) a.getAnimatedValue();
            if (pendingWeek > 0) {
                pendingOffset = offsetX + (pendingWeek > week ? getWidth() : -getWidth());
            }
            invalidate();
        });
        slideAnim.addListener(new AnimatorListenerAdapter() {
            private boolean canceled;

            @Override
            public void onAnimationCancel(Animator animation) {
                canceled = true;
            }

            @Override
            public void onAnimationEnd(Animator animation) {
                slideAnim = null;
                if (!canceled && end != null) end.run();
            }
        });
        slideAnim.start();
    }

    private void handleTap(float x, float y) {
        if (x < timeW() || y < headerH()) return;
        float cy = y - headerH() + scrollY;
        if (cy < 0f) return;

        List<Block> tapBlocks = blocksFor(week);
        Block hit = null;
        for (Block b : tapBlocks) {
            if (b.current && b.rect.contains(x, cy)) {
                hit = b;
                break;
            }
        }
        if (hit == null) {
            for (Block b : tapBlocks) {
                if (!b.current && b.rect.contains(x, cy)) {
                    hit = b;
                    break;
                }
            }
        }
        if (hit != null && listener != null) listener.onCourseClick(hit.course);
    }

    @Override
    public void computeScroll() {
        if (scroller.computeScrollOffset()) {
            scrollY = scroller.getCurrY();
            invalidate();
        }
    }
}
