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

/** 用椭圆渐变构成静态壁纸，适应窄屏、平板及分屏。 */
final class AuroraBackground extends Drawable {
    private final Paint paint = new Paint(Paint.DITHER_FLAG);
    private final Shader[] layers = new Shader[9];

    @Override protected void onBoundsChange(Rect bounds) {
        float w = bounds.width(), h = bounds.height();
        if (w <= 0 || h <= 0) return;
        layers[0] = new LinearGradient(0, 0, .36f*w, h,
                new int[]{0xFF0D357E,0xFF20245F,0xFF111A53,0xFF142A79},
                new float[]{0,.36f,.7f,1}, Shader.TileMode.CLAMP);
        layers[1] = glow(w*.85f, h*.08f, w*.82f, h*.31f, -35, 0xFF6727CF);
        layers[2] = glow(w*-.09f, h*.27f, w*.82f, h*.39f, 27, 0xFF0B79AD);
        layers[3] = wave(-w*.32f,-h*.04f,w*1.55f,h*.36f,-28,
                0x503567FF,0xC5216DEF,0xA43BE3FF,0xA5092A9A);
        layers[4] = glow(w*1.04f, h*.53f, w*.80f, h*.38f, 34, 0xDE9037E3);
        layers[5] = wave(w*1.58f,h*.45f,w*1.4f,h*.42f,-32,
                0x461C41E9,0x904F57E0,0xADB192FF,0x64071865);
        layers[6] = glow(w*.18f, h*.86f, w*.9f, h*.36f, -20, 0xF90655CC);
        layers[7] = wave(w*.22f,h*1.22f,w*1.85f,h*.41f,-31,
                0x80172D92,0xAD0C78CA,0xB179F7FF,0x9D03279B);
        layers[8] = glow(w*.98f,h*1.07f,w*.77f,h*.3f,-30,0xEA6C36E5);
    }

    private static Shader wave(float x, float y, float rx, float ry, float angle,
                               int core, int middle, int rim, int shade) {
        return position(new RadialGradient(0, 0, 1, new int[]{
                core,core,middle,rim,shade,0x0006185F},
                new float[]{0,.59f,.87f,.927f,.936f,1},Shader.TileMode.CLAMP),
                x,y,rx,ry,angle);
    }

    private static Shader glow(float x, float y, float rx, float ry, float angle, int color) {
        return position(new RadialGradient(0,0,1,color,color & 0x00FFFFFF,
                Shader.TileMode.CLAMP),x,y,rx,ry,angle);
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
