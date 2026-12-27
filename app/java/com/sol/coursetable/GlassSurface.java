package com.sol.coursetable;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.graphics.drawable.Drawable;

/**
 * 通透玻璃材质：圆角内先绘制可选壁纸采样层，再叠加浅雾、镜面亮边、内反射与边缘暗部。
 * 渐变仅在 bounds 变化时重建；backdrop 与本层共享 bounds，alpha/colorFilter 由本层统一驱动。
 */
final class GlassSurface extends Drawable {
    static final int CARD = 0;
    static final int FEATURE = 1;
    static final int TABLE = 2;
    static final int NAV = 3;

    private static final Style[] STYLES = {
            new Style(0x20E3EDFF, 0x0EA6B8DC, 0x360A1236, 0x1CD8E8FF, 0x00000000, 0x38050B24,
                    0xADD9E8FF, 0x32D9E8FF, 0x12D9E8FF, 0x4ED4E4FF, 0x36D4E4FF, 1f),
            new Style(0x22DDE4FF, 0x168E8AE8, 0x3A1B1152, 0x1CD6DEFF, 0x1C7A5CFF, 0x400A0730,
                    0xB8D9D9FF, 0x38D6D4FF, 0x14D6D4FF, 0x54D2D4FF, 0x40C3C6FF, 1f),
            new Style(0x18DCE8FF, 0x0B9FB2D8, 0x32070E2C, 0x10D6E6FF, 0x00000000, 0x36040A20,
                    0x86D4E4FF, 0x26D4E4FF, 0x0ED4E4FF, 0x34D0E0FF, 0x22D0E0FF, 1f),
            new Style(0x24DFE9FF, 0x118FA6D8, 0x3A080F32, 0x1AD8E8FF, 0x126B7CFF, 0x3C050A26,
                    0xB8DCEAFF, 0x3AD8E8FF, 0x14D8E8FF, 0x56D6E6FF, 0x40D6E6FF, 1.35f)
    };

    private final float density;
    private final Style style;
    private final float radiusPx;
    private final float shadeWidth;
    private final float rimWidth;
    private final float innerWidth;
    private final float innerGap;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
    private final Path clip = new Path();
    private final RectF edge = new RectF();

    private Drawable backdrop;
    private int alpha = 255;
    private int backdropAlpha = 255;
    private ColorFilter colorFilter;
    private float radius;
    private Shader fog;
    private Shader sheen;
    private Shader accent;
    private Shader shade;
    private Shader rim;
    private Shader inner;

    GlassSurface(float density, int kind, float radiusDp) {
        this.density = density > 0f ? density : 0f;
        style = STYLES[Math.max(CARD, Math.min(NAV, kind))];
        radiusPx = (radiusDp > 0f ? radiusDp : 0f) * this.density * style.radiusScale;
        shadeWidth = 2.4f * this.density;
        rimWidth = Math.max(1f, 0.9f * this.density);
        innerWidth = Math.max(1f, 0.7f * this.density);
        innerGap = 1.2f * this.density;
        paint.setAlpha(alpha);
    }

    void setBackdrop(Drawable backdrop) {
        if (this.backdrop == backdrop) return;
        this.backdrop = backdrop;
        if (backdrop != null) {
            backdropAlpha = backdrop.getAlpha();
            backdrop.setBounds(getBounds());
            backdrop.setAlpha(modulate(backdropAlpha, alpha));
            backdrop.setColorFilter(colorFilter);
        }
        invalidateSelf();
    }

    @Override protected void onBoundsChange(Rect bounds) {
        Drawable bg = backdrop;
        if (bg != null) bg.setBounds(bounds);
        float w = bounds.width();
        float h = bounds.height();
        if (w <= 0f || h <= 0f) {
            clip.reset();
            fog = sheen = accent = shade = rim = inner = null;
            radius = 0f;
            return;
        }

        radius = Math.min(radiusPx, Math.min(w, h) * 0.5f);
        clip.reset();
        clip.addRoundRect(0f, 0f, w, h, radius, radius, Path.Direction.CW);

        Style s = style;
        fog = new LinearGradient(0f, 0f, w, h,
                new int[]{s.fogTop, s.fogMid, s.fogBottom},
                new float[]{0f, 0.46f, 1f}, Shader.TileMode.CLAMP);
        sheen = radial(s.sheen, w * 0.78f, h * 0.78f, w * 0.06f, -h * 0.02f);
        accent = s.accent == 0 ? null : radial(s.accent, w * 0.58f, h * 0.86f, w * 0.94f, h * 0.94f);
        shade = new LinearGradient(0f, 0f, w, h,
                new int[]{fade(s.shade, 0f), s.shade},
                new float[]{0.32f, 1f}, Shader.TileMode.CLAMP);
        rim = new SweepGradient(w * 0.5f, h * 0.5f,
                new int[]{s.rimMid, s.rimBright, s.rimMid, s.rimDim, s.rimMid,
                        s.rimBright, s.rimMid, s.rimDim, s.rimMid},
                new float[]{0f, 0.125f, 0.25f, 0.375f, 0.5f, 0.625f, 0.75f, 0.875f, 1f});
        inner = new LinearGradient(0f, 0f, w, h,
                new int[]{s.innerBright, fade(s.innerBright, 0f), s.innerBottom},
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP);
    }

    @Override public void draw(Canvas canvas) {
        Rect b = getBounds();
        int w = b.width();
        int h = b.height();
        if (w <= 0 || h <= 0 || alpha == 0 || fog == null) return;

        float fw = w;
        float fh = h;
        float min = Math.min(fw, fh);
        int save = canvas.save();
        canvas.translate(b.left, b.top);
        canvas.clipPath(clip);

        Drawable bg = backdrop;
        if (bg != null) {
            if (!b.equals(bg.getBounds())) bg.setBounds(b);
            canvas.translate(-b.left, -b.top);
            bg.draw(canvas);
            canvas.translate(b.left, b.top);
        }

        paint.setStyle(Paint.Style.FILL);
        paint.setShader(fog);
        canvas.drawRect(0f, 0f, fw, fh, paint);
        paint.setShader(sheen);
        canvas.drawRect(0f, 0f, fw, fh, paint);
        if (accent != null) {
            paint.setShader(accent);
            canvas.drawRect(0f, 0f, fw, fh, paint);
        }

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(shadeWidth);
        paint.setShader(shade);
        edge.set(0f, 0f, fw, fh);
        canvas.drawRoundRect(edge, radius, radius, paint);

        paint.setShader(inner);
        paint.setStrokeWidth(innerWidth);
        float innerInset = Math.min(rimWidth * 0.5f + innerGap, min * 0.32f);
        edge.set(innerInset, innerInset, fw - innerInset, fh - innerInset);
        float innerRadius = Math.max(0f, radius - innerInset);
        canvas.drawRoundRect(edge, innerRadius, innerRadius, paint);

        paint.setShader(rim);
        paint.setStrokeWidth(rimWidth);
        float rimInset = Math.min(rimWidth * 0.5f, min * 0.25f);
        edge.set(rimInset, rimInset, fw - rimInset, fh - rimInset);
        float rimRadius = Math.max(0f, radius - rimInset);
        canvas.drawRoundRect(edge, rimRadius, rimRadius, paint);
        canvas.restoreToCount(save);
    }

    @Override public void getOutline(Outline outline) {
        Rect b = getBounds();
        if (b.isEmpty()) {
            outline.setEmpty();
        } else if (radius > 0f) {
            outline.setRoundRect(b.left, b.top, b.right, b.bottom, radius);
        } else {
            outline.setRect(b.left, b.top, b.right, b.bottom);
        }
    }

    @Override public void setAlpha(int alpha) {
        alpha = Math.max(0, Math.min(255, alpha));
        if (this.alpha == alpha) return;
        this.alpha = alpha;
        paint.setAlpha(alpha);
        if (backdrop != null) backdrop.setAlpha(modulate(backdropAlpha, alpha));
        invalidateSelf();
    }

    @Override public void setColorFilter(ColorFilter colorFilter) {
        this.colorFilter = colorFilter;
        paint.setColorFilter(colorFilter);
        if (backdrop != null) backdrop.setColorFilter(colorFilter);
        invalidateSelf();
    }

    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }

    private static Shader radial(int color, float rx, float ry, float cx, float cy) {
        Shader shader = new RadialGradient(0f, 0f, 1f,
                new int[]{color, fade(color, 0.30f), fade(color, 0f)},
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP);
        Matrix matrix = new Matrix();
        matrix.setScale(rx, ry);
        matrix.postTranslate(cx, cy);
        shader.setLocalMatrix(matrix);
        return shader;
    }

    private static int fade(int color, float factor) {
        int a = Math.max(0, Math.min(255, Math.round((color >>> 24) * factor)));
        return (a << 24) | (color & 0x00FFFFFF);
    }

    private static int modulate(int a, int b) { return (a * b + 127) / 255; }

    private static final class Style {
        final int fogTop;
        final int fogMid;
        final int fogBottom;
        final int sheen;
        final int accent;
        final int shade;
        final int rimBright;
        final int rimMid;
        final int rimDim;
        final int innerBright;
        final int innerBottom;
        final float radiusScale;

        Style(int fogTop, int fogMid, int fogBottom, int sheen, int accent, int shade,
              int rimBright, int rimMid, int rimDim, int innerBright, int innerBottom, float radiusScale) {
            this.fogTop = fogTop;
            this.fogMid = fogMid;
            this.fogBottom = fogBottom;
            this.sheen = sheen;
            this.accent = accent;
            this.shade = shade;
            this.rimBright = rimBright;
            this.rimMid = rimMid;
            this.rimDim = rimDim;
            this.innerBright = innerBright;
            this.innerBottom = innerBottom;
            this.radiusScale = radiusScale;
        }
    }
}
