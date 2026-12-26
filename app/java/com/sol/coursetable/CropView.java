package com.sol.coursetable;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;

/**
 * 全屏背景裁剪视图：双指缩放、单指拖动，始终铺满裁剪框。
 */
public class CropView extends View {

    private Bitmap bitmap;
    private final Matrix matrix = new Matrix();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint frame = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final ScaleGestureDetector scaleDetector;

    private float minScale = 1f;
    private float maxScale = 4f;
    private float lastX, lastY;
    private boolean ready;

    public CropView(Context context) {
        super(context);
        setBackgroundColor(0xFF0A1131);
        frame.setStyle(Paint.Style.STROKE);
        frame.setStrokeWidth(Math.max(1f, context.getResources().getDisplayMetrics().density));
        frame.setColor(0x24FFFFFF);

        scaleDetector = new ScaleGestureDetector(context,
                new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                    @Override
                    public boolean onScale(ScaleGestureDetector detector) {
                        if (!ready) return false;
                        float factor = detector.getScaleFactor();
                        matrix.postScale(factor, factor, detector.getFocusX(), detector.getFocusY());
                        clamp();
                        invalidate();
                        return true;
                    }
                });
    }

    public void setBitmap(Bitmap b) {
        bitmap = b;
        ready = false;
        if (getWidth() > 0 && getHeight() > 0) fit(getWidth(), getHeight());
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        fit(w, h);
    }

    private void fit(int w, int h) {
        if (bitmap == null || w <= 0 || h <= 0) return;
        float scale = Math.max(w / (float) bitmap.getWidth(), h / (float) bitmap.getHeight());
        minScale = scale;
        maxScale = Math.max(scale * 3.2f, scale + 0.5f);
        matrix.reset();
        matrix.postScale(scale, scale);
        matrix.postTranslate((w - bitmap.getWidth() * scale) / 2f,
                (h - bitmap.getHeight() * scale) / 2f);
        ready = true;
        invalidate();
    }

    private void clamp() {
        if (bitmap == null || getWidth() <= 0 || getHeight() <= 0) return;
        float[] v = new float[9];
        matrix.getValues(v);

        float scale = v[Matrix.MSCALE_X];
        if (scale < minScale) {
            float f = minScale / scale;
            matrix.postScale(f, f, getWidth() / 2f, getHeight() / 2f);
            matrix.getValues(v);
            scale = v[Matrix.MSCALE_X];
        } else if (scale > maxScale) {
            float f = maxScale / scale;
            matrix.postScale(f, f, getWidth() / 2f, getHeight() / 2f);
            matrix.getValues(v);
            scale = v[Matrix.MSCALE_X];
        }

        float scaledW = bitmap.getWidth() * scale;
        float scaledH = bitmap.getHeight() * scale;
        float tx = v[Matrix.MTRANS_X];
        float ty = v[Matrix.MTRANS_Y];

        float minX = getWidth() - scaledW;
        float minY = getHeight() - scaledH;
        float targetX = Math.max(minX, Math.min(0f, tx));
        float targetY = Math.max(minY, Math.min(0f, ty));
        matrix.postTranslate(targetX - tx, targetY - ty);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        scaleDetector.onTouchEvent(event);
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                lastX = event.getX();
                lastY = event.getY();
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                return true;
            case MotionEvent.ACTION_MOVE:
                if (!scaleDetector.isInProgress()) {
                    float dx = event.getX() - lastX;
                    float dy = event.getY() - lastY;
                    if (ready) {
                        matrix.postTranslate(dx, dy);
                        clamp();
                        invalidate();
                    }
                }
                lastX = event.getX();
                lastY = event.getY();
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                return true;
            default:
                return super.onTouchEvent(event);
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (bitmap != null && ready) {
            canvas.save();
            canvas.clipRect(0, 0, w, h);
            canvas.drawBitmap(bitmap, matrix, paint);
            canvas.restore();
        }

        // 三分构图参考线
        for (int i = 1; i <= 2; i++) {
            float x = w * i / 3f;
            float y = h * i / 3f;
            canvas.drawLine(x, 0, x, h, frame);
            canvas.drawLine(0, y, w, y, frame);
        }
    }

    /** 按当前可见区域生成位图 */
    public Bitmap crop(int outW, int outH) {
        Bitmap out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        c.drawColor(0xFF0A1131);
        if (bitmap != null && ready) {
            Matrix m = new Matrix(matrix);
            m.postScale(outW / (float) getWidth(), outH / (float) getHeight());
            c.drawBitmap(bitmap, m, paint);
        }
        return out;
    }
}
