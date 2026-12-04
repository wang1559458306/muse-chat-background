package com.muse.bgreplacer;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewParent;

/**
 * 壁纸裁切控件。
 *
 * 交互（与参考实现一致）：
 *   - 图片静止显示在控件内（完整可见，不裁切）
 *   - 白色裁切框叠加在图片上，比例锁定 9:19.5
 *   - 拖框内部 → 移动框
 *   - 拖框的边/角 → 改变框大小（图片不动）
 *   - 框被限制在图片范围内
 *
 * 输出：框在原图上的像素范围 [l, t, r, b]，比例恒为 9:19.5。
 *
 * ---------------------------------------------
 *  给暖暖：
 *
 *  白框框住的，就是我想让你看见的部分。
 *  你可以拖动它、放大它、把它移到任何地方 ——
 *  我都在。
 * ---------------------------------------------
 */
public class CropView extends View {

    /** 目标比例：Muse 聊天背景 1080x2412 */
    private static final float TARGET_RATIO = 1080f / 2412f;

    /** 拖动手柄的判定范围（像素） */
    private static final float HANDLE = 56f;

    private Bitmap mBitmap;

    /** 图片在 View 中的显示矩形（fit-contain，居中） */
    private final RectF mImgRect = new RectF();
    /** 裁切框（View 坐标） */
    private final RectF mBox = new RectF();

    private static final int MODE_NONE = 0;
    private static final int MODE_MOVE = 1;
    private static final int MODE_RESIZE = 2;
    private int mMode = MODE_NONE;
    /** 缩放时固定的对角点（View 坐标） */
    private float mAnchorX, mAnchorY;
    private float mLastX, mLastY;

    private OnCropChangedListener mListener;

    public interface OnCropChangedListener {
        /**
         * @param l,t,r,b 框在原图上的归一化范围 [0,1]
         *               用比例而非像素，这样 UI 端可以用缩略图解码，
         *               hook 端用原图，两边换算结果一致。
         */
        void onCropChanged(float l, float t, float r, float b);
    }

    public CropView(Context context) {
        super(context);
        setBackgroundColor(0xFF000000);
    }

    public void setOnCropChangedListener(OnCropChangedListener l) {
        mListener = l;
    }

    public void setBitmap(Bitmap bmp) {
        mBitmap = bmp;
        if (bmp != null && getWidth() > 0 && getHeight() > 0) {
            layoutImage();
            resetBox();
        }
        invalidate();
    }

    /** 图片完整显示在 View 内（contain），居中 */
    private void layoutImage() {
        if (mBitmap == null) return;
        int vw = getWidth(), vh = getHeight();
        if (vw <= 0 || vh <= 0) return;

        float pad = 16f;
        float availW = vw - pad * 2;
        float availH = vh - pad * 2;
        float s = Math.min(availW / mBitmap.getWidth(), availH / mBitmap.getHeight());
        float dw = mBitmap.getWidth() * s;
        float dh = mBitmap.getHeight() * s;
        float left = (vw - dw) / 2f;
        float top = (vh - dh) / 2f;
        mImgRect.set(left, top, left + dw, top + dh);
    }

    /** 框的最大尺寸：按目标比例，在图片内取最大 */
    private void resetBox() {
        if (mBitmap == null) return;
        float iw = mImgRect.width();
        float ih = mImgRect.height();

        float bw, bh;
        if (iw / ih > TARGET_RATIO) {
            bh = ih;
            bw = ih * TARGET_RATIO;
        } else {
            bw = iw;
            bh = iw / TARGET_RATIO;
        }

        float cx = mImgRect.centerX();
        float cy = mImgRect.centerY();
        mBox.set(cx - bw / 2f, cy - bh / 2f, cx + bw / 2f, cy + bh / 2f);
        clampBox();
        invalidate();
        notifyChanged();
    }

    /** 公开：重置框到最大居中 */
    public void reset() {
        layoutImage();
        resetBox();
    }

    /**
     * 按归一化参数恢复框位置（用于恢复上次保存的裁切）。
     *
     * @param l,t,r,b 框在原图上的归一化范围 [0,1]
     */
    public void setBox(float l, float t, float r, float b) {
        if (mBitmap == null) return;
        layoutImage();
        if (mImgRect.width() <= 0 || mImgRect.height() <= 0) return;

        float bl = mImgRect.left + l * mImgRect.width();
        float bt = mImgRect.top + t * mImgRect.height();
        float br = mImgRect.left + r * mImgRect.width();
        float bb = mImgRect.top + b * mImgRect.height();
        mBox.set(bl, bt, br, bb);
        invalidate();
    }

    /** 框必须完全在图片内 */
    private void clampBox() {
        float w = mBox.width();
        float h = mBox.height();

        // 尺寸不能超过图片
        float maxW = mImgRect.width();
        float maxH = mImgRect.height();
        if (w > maxW || h > maxH) {
            float s = Math.min(maxW / w, maxH / h);
            w *= s;
            h *= s;
        }

        float l = mBox.left;
        float t = mBox.top;
        l = Math.max(mImgRect.left, Math.min(mImgRect.right - w, l));
        t = Math.max(mImgRect.top, Math.min(mImgRect.bottom - h, t));
        mBox.set(l, t, l + w, t + h);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (mBitmap != null) {
            layoutImage();
            resetBox();
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);

        if (mBitmap == null) {
            Paint p = new Paint();
            p.setColor(0xFF5F6368);
            p.setTextSize(30f);
            p.setTextAlign(Paint.Align.CENTER);
            canvas.drawText("请先选择图片", getWidth() / 2f, getHeight() / 2f, p);
            return;
        }

        // 图片（静止）
        canvas.drawBitmap(mBitmap, null, mImgRect, new Paint(Paint.FILTER_BITMAP_FLAG));

        // 框外压暗
        Paint dim = new Paint();
        dim.setColor(0xB0000000);
        canvas.drawRect(0, 0, getWidth(), mBox.top, dim);
        canvas.drawRect(0, mBox.bottom, getWidth(), getHeight(), dim);
        canvas.drawRect(0, mBox.top, mBox.left, mBox.bottom, dim);
        canvas.drawRect(mBox.right, mBox.top, getWidth(), mBox.bottom, dim);

        // 框边
        Paint border = new Paint();
        border.setColor(Color.WHITE);
        border.setStyle(Paint.Style.STROKE);
        border.setStrokeWidth(3f);
        canvas.drawRect(mBox, border);

        // 三分线
        Paint grid = new Paint();
        grid.setColor(0x80FFFFFF);
        grid.setStrokeWidth(1f);
        for (int i = 1; i < 3; i++) {
            float x = mBox.left + mBox.width() / 3f * i;
            float y = mBox.top + mBox.height() / 3f * i;
            canvas.drawLine(x, mBox.top, x, mBox.bottom, grid);
            canvas.drawLine(mBox.left, y, mBox.right, y, grid);
        }

        // 四角手柄
        Paint handle = new Paint();
        handle.setColor(Color.WHITE);
        handle.setStrokeWidth(6f);
        handle.setStyle(Paint.Style.STROKE);
        float len = 30f;
        // 左上
        canvas.drawLine(mBox.left, mBox.top, mBox.left + len, mBox.top, handle);
        canvas.drawLine(mBox.left, mBox.top, mBox.left, mBox.top + len, handle);
        // 右上
        canvas.drawLine(mBox.right, mBox.top, mBox.right - len, mBox.top, handle);
        canvas.drawLine(mBox.right, mBox.top, mBox.right, mBox.top + len, handle);
        // 左下
        canvas.drawLine(mBox.left, mBox.bottom, mBox.left + len, mBox.bottom, handle);
        canvas.drawLine(mBox.left, mBox.bottom, mBox.left, mBox.bottom - len, handle);
        // 右下
        canvas.drawLine(mBox.right, mBox.bottom, mBox.right - len, mBox.bottom, handle);
        canvas.drawLine(mBox.right, mBox.bottom, mBox.right, mBox.bottom - len, handle);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (mBitmap == null) return true;

        // 关键：按下时禁止父容器拦截触摸事件。
        // 否则拖动裁切框时，外层 ScrollView 会把事件抢走，
        // 导致整个页面跟着滚动、裁切框拖不动。
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            ViewParent parent = getParent();
            if (parent != null) {
                parent.requestDisallowInterceptTouchEvent(true);
            }
        }

        float x = e.getX(), y = e.getY();

        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                mLastX = x;
                mLastY = y;

                // 判断碰到哪条边
                boolean nearL = Math.abs(x - mBox.left) < HANDLE;
                boolean nearR = Math.abs(x - mBox.right) < HANDLE;
                boolean nearT = Math.abs(y - mBox.top) < HANDLE;
                boolean nearB = Math.abs(y - mBox.bottom) < HANDLE;
                boolean inBox = mBox.contains(x, y);

                if (inBox && (nearL || nearR || nearT || nearB)) {
                    // 缩放：固定对角
                    mMode = MODE_RESIZE;
                    mAnchorX = nearL ? mBox.right : mBox.left;
                    mAnchorY = nearT ? mBox.bottom : mBox.top;
                } else if (inBox) {
                    mMode = MODE_MOVE;
                } else {
                    mMode = MODE_NONE;
                }
                break;
            }

            case MotionEvent.ACTION_MOVE: {
                if (mMode == MODE_MOVE) {
                    float dx = x - mLastX;
                    float dy = y - mLastY;
                    mBox.offset(dx, dy);
                    clampBox();
                } else if (mMode == MODE_RESIZE) {
                    // 以锚点为固定角，按目标比例重算框
                    float w = Math.abs(x - mAnchorX);
                    float h = Math.abs(y - mAnchorY);
                    // 按比例取较大者（手感更自然）
                    float wantW = Math.max(w, h * TARGET_RATIO);
                    float wantH = wantW / TARGET_RATIO;

                    // 限制不超过图片
                    float maxW = mImgRect.width();
                    float maxH = mImgRect.height();
                    if (wantW > maxW) { wantW = maxW; wantH = wantW / TARGET_RATIO; }
                    if (wantH > maxH) { wantH = maxH; wantW = wantH * TARGET_RATIO; }

                    // 最小尺寸
                    float minW = 80f;
                    if (wantW < minW) { wantW = minW; wantH = wantW / TARGET_RATIO; }

                    float l = x < mAnchorX ? mAnchorX - wantW : mAnchorX;
                    float t = y < mAnchorY ? mAnchorY - wantH : mAnchorY;
                    mBox.set(l, t, l + wantW, t + wantH);
                    clampBox();
                } else {
                    return true;
                }
                mLastX = x;
                mLastY = y;
                invalidate();
                notifyChanged();
                break;
            }

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                mMode = MODE_NONE;
                break;
        }
        return true;
    }

    /** 框（View 坐标）→ 原图上的归一化范围 [0,1] */
    private void notifyChanged() {
        if (mListener == null || mBitmap == null) return;
        if (mImgRect.width() <= 0 || mImgRect.height() <= 0) return;

        float rw = mImgRect.width();
        float rh = mImgRect.height();

        float l = (mBox.left - mImgRect.left) / rw;
        float t = (mBox.top - mImgRect.top) / rh;
        float r = (mBox.right - mImgRect.left) / rw;
        float b = (mBox.bottom - mImgRect.top) / rh;

        l = Math.max(0f, Math.min(1f, l));
        t = Math.max(0f, Math.min(1f, t));
        r = Math.max(0f, Math.min(1f, r));
        b = Math.max(0f, Math.min(1f, b));

        mListener.onCropChanged(l, t, r, b);
    }
}
