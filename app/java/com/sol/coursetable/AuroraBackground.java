package com.sol.coursetable;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

/** 默认壁纸。只在尺寸变化时建立渐变，滑动换周不需要重建背景。 */
final class AuroraBackground extends Drawable {
    private final Paint paint = new Paint(Paint.DITHER_FLAG);
    private final Shader[] layers = new Shader[6];

    @Override protected void onBoundsChange(Rect bounds) {
        float w = bounds.width(), h = bounds.height();
        if (w <= 0 || h <= 0) return;
        layers[0] = new LinearGradient(0, 0, w * .35f, h,
                new int[]{0xFF103C97, 0xFF111E50, 0xFF090F30, 0xFF171046},
                new float[]{0, .36f, .70f, 1}, Shader.TileMode.CLAMP);
        layers[1] = glow(w * .02f, -h * .05f, w * .95f, h * .27f, -20, 0xFF0077F6);
        layers[2] = glow(w * 1.04f, h * .15f, w * .56f, h * .48f, 34, 0xFF8942FC);
        layers[3] = glow(w * .39f, h * 1.08f, w * 1.32f, h * .29f, -29, 0xFF005FFF);
        // 两道偏轴弧光分别从上方与下方进入，中央保留低亮度以便读表。
        layers[4] = arc(w * .13f, -h * .25f, w * 1.22f, h * .56f, -27, 0x2278DEFF);
        layers[5] = arc(w * .88f, h * 1.15f, w * 1.48f, h * .44f, -29, 0x336CBFFF);
    }

    private static Shader arc(float x, float y, float rx, float ry, float angle, int color) {
        int fade = color & 0x00FFFFFF;
        Shader shader = new RadialGradient(0, 0, 1,
                new int[]{fade, fade, color, 0x12001E88, 0x32060C46, 0x00060C46},
                new float[]{0, .48f, .79f, .80f, .85f, 1}, Shader.TileMode.CLAMP);
        return position(shader, x, y, rx, ry, angle);
    }

    private static Shader glow(float x, float y, float rx, float ry, float angle, int color) {
        Shader shader = new RadialGradient(0, 0, 1, color, color & 0x00FFFFFF, Shader.TileMode.CLAMP);
        return position(shader, x, y, rx, ry, angle);
    }

    private static Shader position(Shader shader, float x, float y, float rx, float ry, float angle) {
        Matrix transform = new Matrix();
        transform.setScale(rx, ry);
        transform.postRotate(angle);
        transform.postTranslate(x, y);
        shader.setLocalMatrix(transform);
        return shader;
    }

    @Override public void draw(Canvas canvas) {
        if (getBounds().isEmpty()) return;
        int save = canvas.save();
        canvas.translate(getBounds().left, getBounds().top);
        for (Shader layer : layers) {
            paint.setShader(layer);
            canvas.drawRect(0, 0, getBounds().width(), getBounds().height(), paint);
        }
        canvas.restoreToCount(save);
    }

    @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); invalidateSelf(); }
    @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); invalidateSelf(); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
