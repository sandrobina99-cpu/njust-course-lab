package com.sol.coursetable;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.os.Build;
import android.view.View;
import android.view.animation.LinearInterpolator;
import android.widget.FrameLayout;

/** 三个主页面和底栏采用相同顺序。连续点按时，每个可见页面都从当前帧接续。 */
final class PageTransition {
    private static final int BLUR_STEPS = 8;
    private final FrameLayout host;
    private final Pane[] panes;
    private final ValueAnimator anim = ValueAnimator.ofFloat(0f, 1f);
    private final Object[] effects = new Object[BLUR_STEPS + 1];
    private int selected = -1;
    private float exitX;
    private boolean running;

    PageTransition(FrameLayout host) {
        this.host = host;
        panes = new Pane[host.getChildCount()];
        for (int i = 0; i < panes.length; i++) panes[i] = new Pane(host.getChildAt(i));
        anim.setInterpolator(new LinearInterpolator());
        anim.addUpdateListener(a -> onFrame(a.getAnimatedFraction()));
        anim.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator a) {
                if (running) settle();
            }
        });
        host.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) {}
            @Override public void onViewDetachedFromWindow(View v) { finish(); }
        });
    }

    boolean isRunning() { return running; }

    void show(int index, boolean animate) {
        if (selected == index && animate) return;
        int previous = selected;
        running = false;
        anim.cancel();
        selected = index;
        if (!animate || previous < 0 || host.getWidth() == 0 || !ValueAnimator.areAnimatorsEnabled()) {
            settle();
            return;
        }
        exitX = Integer.signum(previous - index) * host.getWidth() * .068f;
        for (int i = 0; i < panes.length; i++) {
            Pane p = panes[i];
            View v = p.view;
            boolean entering = i == index;
            if (v.getVisibility() != View.VISIBLE) {
                if (!entering) continue;
                v.setVisibility(View.VISIBLE);
                p.transform(0, -exitX, .977f);
            }
            p.alpha = v.getAlpha();
            p.x = v.getTranslationX();
            p.scale = v.getScaleX();
            p.blur = p.step;
            v.setImportantForAccessibility(entering ? View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                    : View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        }
        running = true;
        anim.setDuration(LiquidNav.durationForSlots(Math.abs(index - previous)));
        anim.setCurrentFraction(0f);
        anim.start();
    }

    void finish() {
        running = false;
        anim.cancel();
        settle();
    }

    private void settle() {
        running = false;
        for (int i = 0; i < panes.length; i++) {
            Pane p = panes[i];
            p.view.setVisibility(i == selected ? View.VISIBLE : View.GONE);
            p.view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
            p.transform(1, 0, 1);
            p.blurTo(0);
            if (i == selected) GlassBackdrop.repaint(p.view);
        }
    }

    private void onFrame(float t) {
        if (!running) return;
        float out = Math.min(1, t / .67f);
        float in = Math.max(0, (t - .07f) / .93f);
        float arrive = 1 - (1 - in) * (1 - in) * (1 - in);
        float retreat = out * out * (3 - 2 * out);
        for (int i = 0; i < panes.length; i++) {
            Pane p = panes[i];
            if (p.view.getVisibility() != View.VISIBLE) continue;
            if (i == selected) {
                p.transform(p.alpha + (1 - p.alpha) * arrive, p.x * (1 - arrive),
                        p.scale + (1 - p.scale) * arrive);
                p.blurTo(Math.round(Math.max(p.blur * (1 - arrive), 6 * (1 - arrive) * (1 - p.alpha))));
            } else {
                p.transform(p.alpha * (1 - out) * (1 - out), p.x + (exitX - p.x) * retreat,
                        p.scale + (.977f - p.scale) * retreat);
                p.blurTo(Math.round(p.blur + (BLUR_STEPS - p.blur) * out));
            }
        }
    }

    private final class Pane {
        final View view;
        float alpha, x, scale;
        int blur, step;

        Pane(View view) { this.view = view; }

        void transform(float opacity, float position, float size) {
            view.setAlpha(opacity);
            view.setTranslationX(position);
            view.setScaleX(size);
            view.setScaleY(size);
        }

        void blurTo(int next) {
            if (Build.VERSION.SDK_INT < 31 || step == next) return;
            step = next;
            if (step > 0 && effects[step] == null) {
                float r = step * .5f * view.getResources().getDisplayMetrics().density;
                effects[step] = RenderEffect.createBlurEffect(r, r, Shader.TileMode.CLAMP);
            }
            view.setRenderEffect((RenderEffect) effects[step]);
        }
    }
}
