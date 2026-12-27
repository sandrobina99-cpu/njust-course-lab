package com.sol.coursetable;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.animation.LinearInterpolator;
import android.widget.LinearLayout;

import java.util.function.IntConsumer;

/**
 * 底栏水滴吸附容器：在 dispatchDraw 前绘制一颗跟随选中项的玻璃胶囊。
 * 子项（等宽）自行处理点击并调用 {@link #select(int, boolean)}；水平拖拽超过 touch slop 后由本容器接管。
 */
final class LiquidNav extends LinearLayout {

    private static final long DUR_BASE = 390L;   // 相邻项滑动约 435ms，跨两项 480ms
    private static final float TRAIL_DELAY = 0.13f;
    private static final float LEAD_OVERSHOOT = .86f;
    private static final float TRAIL_OVERSHOOT = 1.05f;

    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
    private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
    private final Paint glossPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
    private final Paint innerPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
    private final Path capsulePath = new Path();
    private final android.graphics.Matrix lightMatrix = new android.graphics.Matrix();
    private final float density;
    private final int touchSlop;
    private final ValueAnimator.AnimatorUpdateListener frameListener = a -> onFrame(a.getAnimatedFraction());

    // 布局几何（px）
    private float contentLeft, contentRight, capTop, capBottom, slotW, restHw;
    private int lastCount;

    // 胶囊当前形态（px）与动画起止
    private float curL, curR;
    private float animStartL, animStartR, animEndL, animEndR;
    private int animDir = 1;
    private int selected, targetIndex;
    private ValueAnimator anim;

    // 拖拽状态
    private IntConsumer dragSelect;
    private boolean tracking, dragging;
    private float downX, downY, dragStartCenter, dragCenter;

    LiquidNav(Context context) {
        super(context);
        density = context.getResources().getDisplayMetrics().density;
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        setLayoutDirection(LAYOUT_DIRECTION_LTR);
        fillPaint.setStyle(Paint.Style.FILL);
        glossPaint.setStyle(Paint.Style.STROKE);
        glossPaint.setStrokeWidth(dp(4f));
        rimPaint.setStyle(Paint.Style.STROKE);
        rimPaint.setStrokeWidth(dp(.92f));
        rimPaint.setStrokeJoin(Paint.Join.ROUND);
        innerPaint.setStyle(Paint.Style.STROKE);
        innerPaint.setStrokeWidth(dp(3f));
    }

    // ------------------------------------------------------------------ 对外接口

    void select(int index, boolean animate) {
        int n = getChildCount();
        if (n == 0) {
            selected = Math.max(0, index);
            return;
        }
        index = Math.max(0, Math.min(n - 1, index));
        selected = index;
        if (!animate || !ValueAnimator.areAnimatorsEnabled()) {
            finishMotion();
            return;
        }
        if (dragging) return; // 松手时再吸附
        if (anim != null && anim.isRunning() && targetIndex == index) return;
        startAnimTo(index);
    }

    void setOnDragSelect(IntConsumer callback) {
        dragSelect = callback;
    }

    /** 当前胶囊中心（px），供测试/联动使用。 */
    float centerX() {
        return slotW > 0f ? (curL + curR) * 0.5f : 0f;
    }

    /** 立即取消动画/拖拽并落位到当前选中项。 */
    void finishMotion() {
        if (anim != null) anim.cancel();
        tracking = false;
        dragging = false;
        targetIndex = selected;
        if (slotW > 0f) snapTo(selected);
        invalidate();
    }

    // ------------------------------------------------------------------ 触摸：点击留给子项，仅拦截水平拖拽

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                tracking = true;
                dragging = false;
                downX = ev.getX();
                downY = ev.getY();
                return false;
            case MotionEvent.ACTION_MOVE:
                if (tracking && !dragging) {
                    float dx = ev.getX() - downX;
                    float dy = ev.getY() - downY;
                    if (Math.abs(dx) > touchSlop && Math.abs(dx) > Math.abs(dy)) {
                        if (slotW <= 0f) return false;
                        dragging = true;
                        if (anim != null) anim.cancel();
                        dragStartCenter = (curL + curR) * 0.5f;
                        moveTo(ev.getX());
                        return true;
                    }
                }
                return false;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                tracking = false;
                return false;
            default:
                return false;
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        if (!dragging) return false;
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_MOVE:
                moveTo(ev.getX());
                return true;
            case MotionEvent.ACTION_UP: {
                moveTo(ev.getX());
                dragging = false;
                tracking = false;
                int idx = nearestIndex(dragCenter);
                boolean changed = idx != selected;
                select(idx, true);
                if (changed && dragSelect != null) dragSelect.accept(idx);
                return true;
            }
            case MotionEvent.ACTION_CANCEL: {
                dragging = false;
                tracking = false;
                if (ValueAnimator.areAnimatorsEnabled()) startAnimTo(selected);
                else finishMotion();
                return true;
            }
            default:
                return true;
        }
    }

    private void moveTo(float x) {
        float dx = x - downX;
        float adj = Math.copySign(Math.max(0, Math.abs(dx) - touchSlop), dx);
        dragCenter = Math.max(contentLeft + restHw, Math.min(contentRight - restHw, dragStartCenter + adj));
        applyDragShape();
    }

    private void applyDragShape() {
        float travel = Math.abs(dragCenter - dragStartCenter) / Math.max(1f, slotW);
        float hw = restHw * (1f + 0.10f * Math.min(1f, travel));
        curL = dragCenter - hw;
        curR = dragCenter + hw;
        invalidate();
    }

    private int nearestIndex(float center) {
        int n = getChildCount();
        if (n <= 0 || slotW <= 0f) return 0;
        int idx = (int) Math.floor((center - contentLeft) / slotW);
        return Math.max(0, Math.min(n - 1, idx));
    }

    // ------------------------------------------------------------------ 生命周期：布局、尺寸、后台、解绑

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        syncGeometry();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        syncGeometry();
    }

    @Override
    protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (visibility != VISIBLE) finishMotion();
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (visibility != VISIBLE) finishMotion();
    }

    @Override
    protected void onDetachedFromWindow() {
        finishMotion();
        if (anim != null) {
            anim.removeAllUpdateListeners();
            anim = null;
        }
        super.onDetachedFromWindow();
    }

    /** 布局/尺寸/子项数变化时重算几何与 Shader；尺寸改变直接落位，避免越界或跳帧。 */
    private void syncGeometry() {
        int n = getChildCount();
        float cl = getPaddingLeft();
        float cr = getWidth() - getPaddingRight();
        float ct = getPaddingTop();
        float cb = getHeight() - getPaddingBottom();
        float newSlotW = (n > 0 && cr > cl) ? (cr - cl) / n : 0f;
        boolean geom = newSlotW != slotW || ct != capTop || cb != capBottom
                || cl != contentLeft || cr != contentRight || n != lastCount;
        if (!geom) return;

        contentLeft = cl;
        contentRight = cr;
        capTop = ct;
        capBottom = cb;
        slotW = newSlotW;
        lastCount = n;
        float inset = Math.min(dp(1f), newSlotW * 0.1f);
        restHw = Math.max(0f, newSlotW * 0.5f - inset);

        if (n == 0 || slotW <= 0f || capBottom <= capTop) {
            if (anim != null) anim.cancel();
            dragging = false;
            tracking = false;
            curL = curR = 0f;
            slotW = 0f;
            invalidate();
            return;
        }
        selected = Math.max(0, Math.min(n - 1, selected));
        rebuildShaders();
        finishMotion();
    }

    private void rebuildShaders() {
        // 反射随水滴移动。填充中间偏清透，上下弧面在掠射处更明亮。
        fillPaint.setShader(new LinearGradient(0, capTop, 0, capBottom,
                new int[]{0x6FB8F2FF, 0x432BA9FF, 0x426CA4FF, 0x57BCEDFF},
                new float[]{0, .23f, .74f, 1}, Shader.TileMode.CLAMP));
        rimPaint.setShader(new LinearGradient(0, capTop, 1, capTop,
                new int[]{0x98DFFAFF, 0xD9FFFFFF, 0x38CDFFFF, 0x83BEC9FF, 0xCFFFFFFF},
                new float[]{0, .13f, .53f, .81f, 1}, Shader.TileMode.CLAMP));
        glossPaint.setShader(new LinearGradient(0, capTop, 0, capBottom,
                new int[]{0x4FFFFFFF, 0x00FFFFFF, 0x00FFFFFF, 0x33ACFDFF},
                new float[]{0, .15f, .83f, 1}, Shader.TileMode.CLAMP));
        innerPaint.setShader(new LinearGradient(0f, capTop, 0f, capBottom,
                0x000C1A53, 0x28203A6B, Shader.TileMode.CLAMP));
    }

    // ------------------------------------------------------------------ 动画：单 ValueAnimator，前缘先行、后缘延迟追赶

    private void snapTo(int index) {
        curL = slotLeft(index);
        curR = slotRight(index);
        targetIndex = index;
    }

    static long durationForSlots(float slots) {
        return DUR_BASE + Math.round(90f * Math.min(1f, slots / 2f));
    }

    private void startAnimTo(int index) {
        float tl = slotLeft(index);
        float tr = slotRight(index);
        // 同一帧点回起始项，旧动画也必须取消，避免稍后覆盖正确位置。
        if (anim != null) anim.cancel();
        targetIndex = index;
        if (Math.abs(curL - tl) < 0.01f && Math.abs(curR - tr) < 0.01f) {
            curL = tl;
            curR = tr;
            invalidate();
            return;
        }
        if (anim == null) {
            anim = ValueAnimator.ofFloat(0f, 1f);
            anim.setInterpolator(new LinearInterpolator());
            anim.addUpdateListener(frameListener);
        }
        animStartL = curL;
        animStartR = curR;
        animEndL = tl;
        animEndR = tr;
        float sc = (curL + curR) * 0.5f;
        float ec = (tl + tr) * 0.5f;
        if (ec > sc + 0.01f) animDir = 1;
        else if (ec < sc - 0.01f) animDir = -1;
        else animDir = Math.abs(tr - curR) >= Math.abs(tl - curL) ? 1 : -1;
        float dist = Math.max(Math.abs(tl - curL), Math.abs(tr - curR));
        long dur = durationForSlots(dist / Math.max(1f, slotW));
        anim.setDuration(dur);
        // 复用被中断的动画时清掉旧进度，第一帧严格从刚保存的左右边缘开始。
        anim.setCurrentFraction(0f);
        anim.start();
    }

    private void onFrame(float t) {
        float lp = backOut(t, LEAD_OVERSHOOT);
        float tt = (t - TRAIL_DELAY) / (1f - TRAIL_DELAY);
        if (tt < 0f) tt = 0f;
        float tp = backOut(tt, TRAIL_OVERSHOOT);
        if (animDir > 0) {
            curR = animStartR + (animEndR - animStartR) * lp;
            curL = animStartL + (animEndL - animStartL) * tp;
        } else {
            curL = animStartL + (animEndL - animStartL) * lp;
            curR = animStartR + (animEndR - animStartR) * tp;
        }
        invalidate();
    }

    private static float backOut(float t, float s) {
        // 起步时速度连续，收尾时保留轻微过冲。
        float u = (1.08f * t * t / (t + .08f)) - 1f;
        return 1f + (s + 1f) * u * u * u + s * u * u;
    }

    // ------------------------------------------------------------------ 绘制：仅画胶囊，缓存 Shader，无每帧分配

    @Override
    protected void dispatchDraw(Canvas canvas) {
        drawCapsule(canvas);
        super.dispatchDraw(canvas);
    }

    private void drawCapsule(Canvas canvas) {
        if (slotW <= 0f || capBottom <= capTop) return;
        float h = capBottom - capTop;
        float l = Math.max(contentLeft, Math.min(contentRight, curL));
        float r = Math.max(contentLeft, Math.min(contentRight, curR));
        float minHalf = Math.min(restHw, h * 0.35f);
        if (r - l < minHalf * 2f) {
            float c = (l + r) * 0.5f;
            l = c - minHalf;
            r = c + minHalf;
            if (l < contentLeft) {
                l = contentLeft;
                r = Math.min(contentRight, l + minHalf * 2f);
            }
            if (r > contentRight) {
                r = contentRight;
                l = Math.max(contentLeft, r - minHalf * 2f);
            }
        }
        float hw = (r - l) * 0.5f;
        float stretch = restHw > 0f ? Math.max(0f, hw / restHw - 1f) : 0f;
        float waist = Math.min(1f, stretch / 0.5f);

        buildCapsule(capsulePath, l, capTop, r, capBottom, waist);

        lightMatrix.setScale(Math.max(1f, r - l), 1f);
        lightMatrix.postTranslate(l, 0);
        rimPaint.getShader().setLocalMatrix(lightMatrix);
        canvas.drawPath(capsulePath, fillPaint);
        int save = canvas.save();
        canvas.clipPath(capsulePath);
        canvas.drawPath(capsulePath, innerPaint);
        canvas.drawPath(capsulePath, glossPaint);
        canvas.restoreToCount(save);
        canvas.drawPath(capsulePath, rimPaint);
    }

    /** 保持左右端为半圆，水滴越长，上下两条边界越靠近中轴。 */
    private static void buildCapsule(Path p, float l, float t, float r, float b, float waist) {
        float mid = (l + r) * .5f;
        float y = (t + b) * .5f;
        float ry = (b - t) * .5f;
        float rx = Math.min(ry, (r - l) * .5f);
        float a = l + rx, z = r - rx;
        float kx = rx * .5522848f, ky = ry * .5522848f;
        float pinch = waist * ry * .27f;
        float d = (mid - a) * .45f;
        p.rewind();
        p.moveTo(a, t);
        p.cubicTo(a + d, t, mid - d, t + pinch, mid, t + pinch);
        p.cubicTo(mid + d, t + pinch, z - d, t, z, t);
        p.cubicTo(z + kx, t, r, y - ky, r, y);
        p.cubicTo(r, y + ky, z + kx, b, z, b);
        p.cubicTo(z - d, b, mid + d, b - pinch, mid, b - pinch);
        p.cubicTo(mid - d, b - pinch, a + d, b, a, b);
        p.cubicTo(a - kx, b, l, y + ky, l, y);
        p.cubicTo(l, y - ky, a - kx, t, a, t);
        p.close();
    }

    private float slotLeft(int index) {
        return contentLeft + index * slotW + Math.min(dp(1f), slotW * 0.1f);
    }

    private float slotRight(int index) {
        return contentLeft + (index + 1) * slotW - Math.min(dp(1f), slotW * 0.1f);
    }

    private float dp(float v) {
        return v * density;
    }
}
