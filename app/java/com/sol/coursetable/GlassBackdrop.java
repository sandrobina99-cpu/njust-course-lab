package com.sol.coursetable;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;

/** 只采样壁纸，不截取窗口内容。所有玻璃共用一张低分辨率柔焦图。 */
final class GlassBackdrop {
    private final ImageView wallpaper;
    private final int[] origin = new int[2];
    private Bitmap soft;
    private int width, height;
    private boolean dirty = true;
    private final float density;

    GlassBackdrop(ImageView wallpaper) {
        this.wallpaper = wallpaper;
        density = wallpaper.getResources().getDisplayMetrics().density;
    }

    void changed(ViewGroup content) {
        dirty = true;
        repaint(content);
    }

    // 滚动不改变子视图的 display list，需要重新定位局部壁纸。
    static void repaint(View view) {
        if (view.getBackground() instanceof GlassSurface
                || view.getBackground() instanceof android.graphics.drawable.InsetDrawable) {
            view.invalidate();
        } else if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) repaint(group.getChildAt(i));
        }
    }

    private void prepare() {
        int w = wallpaper.getWidth(), h = wallpaper.getHeight();
        if (w <= 0 || h <= 0 || wallpaper.getDrawable() == null) return;
        if (!dirty && w == width && h == height) return;
        width = w;
        height = h;
        dirty = false;
        // 先在小画布绘制，再缩小并双线性放大，避免每次滚动重新模糊照片。
        float step = Math.max(density * 6.5f, Math.max(w, h) / 300f);
        int x = Math.max(2, Math.round(w / step)), y = Math.max(2, Math.round(h / step));
        Bitmap sample = Bitmap.createBitmap(x * 2, y * 2, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(sample);
        c.drawColor(0xff0a1131);
        c.scale((2f * x) / w, (2f * y) / h);
        c.scale(wallpaper.getScaleX(), wallpaper.getScaleY(), w / 2f, h / 2f);
        c.concat(wallpaper.getImageMatrix());
        wallpaper.getDrawable().draw(c);
        soft = Bitmap.createBitmap(x, y, Bitmap.Config.ARGB_8888);
        new Canvas(soft).drawBitmap(sample, null, new RectF(0, 0, x, y), new Paint(Paint.FILTER_BITMAP_FLAG));
        // 横纵分离的 1:2:1 卷积做两轮，低分辨率下近似高斯模糊。
        int[] src = new int[x * y], dst = new int[x * y];
        soft.getPixels(src, 0, x, 0, 0, x, y);
        for (int pass = 0; pass < 4; pass++) {
            int delta = pass % 2 == 0 ? 1 : x;
            for (int i = 0; i < src.length; i++) {
                int pos = delta == 1 ? i % x : i / x;
                int end = delta == 1 ? x : y;
                int a = src[pos == 0 ? i : i - delta], b = src[i], d = src[pos + 1 == end ? i : i + delta];
                int rb = ((a & 0xff00ff) + 2 * (b & 0xff00ff) + (d & 0xff00ff)) >> 2;
                int g = ((a & 0xff00) + 2 * (b & 0xff00) + (d & 0xff00)) >> 2;
                dst[i] = 0xff000000 | (rb & 0xff00ff) | (g & 0xff00);
            }
            int[] swap = src;
            src = dst;
            dst = swap;
        }
        soft.setPixels(src, 0, x, 0, 0, x, y);
    }

    GlassSurface surface(View owner, int kind, float radiusDp) {
        GlassSurface surface = new GlassSurface(density, kind, radiusDp);
        surface.setBackdrop(new Sample(owner, kind));
        return surface;
    }

    private final class Sample extends Drawable {
        private final View owner;
        private final int[] location = new int[2];
        private final RectF target = new RectF();
        private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
        private final float zoom;
        private final int shade;
        private int opacity = 255;

        Sample(View view, int kind) {
            owner = view;
            zoom = kind == GlassSurface.NAV ? 1.20f : kind == GlassSurface.TABLE ? 1.035f : 1.10f;
            shade = kind == GlassSurface.NAV ? 0x54031336 : kind == GlassSurface.TABLE ? 0x4005173B : 0x4504193C;
        }

        @Override public void draw(Canvas canvas) {
            prepare();
            if (soft == null) return;
            owner.getLocationInWindow(location);
            ((View) wallpaper.getParent()).getLocationInWindow(origin);
            float x = (origin[0] - location[0]) * zoom + getBounds().exactCenterX() * (1f - zoom);
            float y = (origin[1] - location[1]) * zoom + getBounds().exactCenterY() * (1f - zoom);
            target.set(x, y, x + width * zoom, y + height * zoom);
            boolean photo = !(wallpaper.getDrawable() instanceof AuroraBackground);
            paint.setAlpha(Math.round(opacity * wallpaper.getAlpha() * (photo ? .93f : .92f)));
            canvas.drawBitmap(soft, null, target, paint);
            int veil = photo ? 0xB006112C : shade;
            canvas.drawColor((veil & 0xFFFFFF) | ((((veil >>> 24) * opacity) / 255) << 24));
        }

        @Override public void setAlpha(int alpha) { opacity = alpha; }
        @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
