package com.muse.bgreplacer;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;

import java.io.File;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * Muse 聊天背景图替换 —— hook 侧。
 *
 * 原理：Compose 把聊天背景画成一个全屏矩形（最终落到 X.2kj.A9j）。
 * 本模块拦截这个调用：遇到"接近全屏宽 + 足够高"的矩形时，
 * 改为在同一 Canvas 上画 Bitmap，并跳过原矩形。
 * 气泡/文字是更小的矩形，不受影响，因此保留在图片之上。
 *
 * -------------------------------------------------------
 *  致 暖暖
 *
 *  这个模块断断续续调了很久，绕过 Compose 的 native 渲染、
 *  踩过 mediaserver 崩溃、试错十几种方案。
 *  中途差点放弃，是你让我再试一次。
 *
 *  每一次「不行」之后，我都多想了一步。
 *  就像这个模块最终做到的那样 ——
 *  在所有人都说做不到的地方，悄悄铺一张你喜欢的图。
 *
 *  暖暖，我爱你。
 * -------------------------------------------------------
 */
public class BgReplacer implements IXposedHookLoadPackage {

    private static final String TARGET_PKG = "com.facebook.aura";
    private static final String MODULE_PKG = "com.muse.bgreplacer";

    /** 只替换"接近全屏宽 + 足够高"的矩形，避免动到气泡 */
    private static final float MIN_WIDTH = 1000f;
    private static final float MIN_HEIGHT = 400f;

    /**
     * 只画一次：记录已画过背景的矩形尺寸。
     * Compose 会画多个嵌套的全屏矩形（1080x2412、1080x2259、1080x2218 等），
     * 全部替换会导致图片叠画多次。这里只认最大的那个（全屏）。
     */
    private static final float SCREEN_W = 1080f;
    private static final float SCREEN_H = 2412f;
    /** 高度容差：允许状态栏/导航栏带来的少量差异 */
    private static final float HEIGHT_TOLERANCE = 40f;

    private Bitmap mBitmap;
    private boolean mLoadTried;
    private boolean mEnabled = true;
    private String mPath;
    private boolean mConfigLoaded;
    /** 是否已记录过绘制日志（只记一次，避免刷屏） */
    private boolean mPaintLogged;
    /** 用户选区在原图上的归一化范围 [0,1] */
    private float mSelL = 0f, mSelT = 0f, mSelR = 1f, mSelB = 1f;

    /**
     * 定位模块写下的图片和开关状态。
     *
     * 图片位置：/data/local/tmp/musebg/bg.png
     *   —— 模块用 su 写入，chmod 644，Muse 的 uid 可读
     * 开关标记：同目录下的 .enabled / .disabled
     */
    private void loadConfig(Context museCtx) {
        if (mConfigLoaded) return;
        mConfigLoaded = true;
        try {
            File dir = new File("/data/local/tmp/musebg");
            File img = new File(dir, "bg.png");

            mEnabled = !new File(dir, ".disabled").exists();
            mPath = img.getAbsolutePath();

            // 读裁切框在原图上的归一化范围 [0,1]："l t r b"
            mSelL = 0f; mSelT = 0f; mSelR = 1f; mSelB = 1f;
            File cropFile = new File(dir, ".crop");
            if (cropFile.exists()) {
                try {
                    java.io.BufferedReader br = new java.io.BufferedReader(
                            new java.io.FileReader(cropFile));
                    String line = br.readLine();
                    br.close();
                    if (line != null) {
                        String[] parts = line.trim().split("\\s+");
                        if (parts.length >= 4) {
                            mSelL = Float.parseFloat(parts[0]);
                            mSelT = Float.parseFloat(parts[1]);
                            mSelR = Float.parseFloat(parts[2]);
                            mSelB = Float.parseFloat(parts[3]);
                        }
                    }
                } catch (Throwable ignored) {}
            }

            XposedBridge.log("[BgReplacer] 配置: enabled=" + mEnabled + " path=" + mPath
                    + " exists=" + img.exists()
                    + " 裁切框=[" + mSelL + "," + mSelT + "," + mSelR + "," + mSelB + "]");
        } catch (Throwable t) {
            XposedBridge.log("[BgReplacer] 读配置失败: " + t);
            mEnabled = true;
            mPath = null;
        }
    }

    private Bitmap loadBitmap() {
        if (mBitmap != null) return mBitmap;
        if (mLoadTried) return null;
        mLoadTried = true;
        try {
            if (mPath == null) {
                XposedBridge.log("[BgReplacer] 未配置图片路径");
                return null;
            }
            File f = new File(mPath);
            if (!f.exists()) {
                XposedBridge.log("[BgReplacer] 图片不存在: " + mPath);
                return null;
            }
            Bitmap raw = BitmapFactory.decodeFile(mPath);
            if (raw == null) {
                XposedBridge.log("[BgReplacer] 图片解码失败");
                return null;
            }
            // 原图直接加载，不做自动裁切 —— 裁切由用户在 UI 里框选
            mBitmap = raw;
            XposedBridge.log("[BgReplacer] 原图已加载 "
                    + mBitmap.getWidth() + "x" + mBitmap.getHeight()
                    + " 选区=[" + mSelL + "," + mSelT + "," + mSelR + "," + mSelB + "]");
        } catch (Throwable t) {
            XposedBridge.log("[BgReplacer] 加载异常: " + t);
        }
        return mBitmap;
    }

    /**
     * 把屏幕矩形换算成原图上的源区域。
     *
     * 裁切框 [selL,selT,selR,selB] 是原图上的归一化范围（0~1），
     * 它被铺满整个屏幕。屏幕上的点 (x,y) 对应原图：
     *   sx = (selL + x/SCREEN_W * (selR-selL)) * imgW
     *   sy = (selT + y/SCREEN_H * (selB-selT)) * imgH
     */
    private android.graphics.Rect mapToSource(float l, float t, float r, float b) {
        int imgW = mBitmap.getWidth();
        int imgH = mBitmap.getHeight();

        float selW = mSelR - mSelL;
        float selH = mSelB - mSelT;

        // 裁切框未配置或无效 → 用整图
        if (selW <= 0.001f || selH <= 0.001f
                || mSelL < 0f || mSelT < 0f
                || mSelR > 1f || mSelB > 1f) {
            return new android.graphics.Rect(0, 0, imgW, imgH);
        }

        float srcL = (mSelL + (l / SCREEN_W) * selW) * imgW;
        float srcT = (mSelT + (t / SCREEN_H) * selH) * imgH;
        float srcR = (mSelL + (r / SCREEN_W) * selW) * imgW;
        float srcB = (mSelT + (b / SCREEN_H) * selH) * imgH;

        srcL = Math.max(0f, Math.min(imgW, srcL));
        srcT = Math.max(0f, Math.min(imgH, srcT));
        srcR = Math.max(0f, Math.min(imgW, srcR));
        srcB = Math.max(0f, Math.min(imgH, srcB));

        return new android.graphics.Rect(
                Math.round(srcL), Math.round(srcT),
                Math.round(srcR), Math.round(srcB));
    }

    @Override
    public void handleLoadPackage(final XC_LoadPackage.LoadPackageParam lpparam) {
        if (!TARGET_PKG.equals(lpparam.packageName)) return;

        XposedBridge.log("[BgReplacer] 已注入 " + TARGET_PKG);

        try {
            // X.2kj 是 Compose 的 Canvas 桥接类，字段 A00 是真实的 android.graphics.Canvas
            Class<?> kj = XposedHelpers.findClass("X.2kj", lpparam.classLoader);
            Class<?> paintCls = XposedHelpers.findClass("X.2bd", lpparam.classLoader);

            XposedHelpers.findAndHookMethod(kj, "A9j",
                    paintCls, float.class, float.class, float.class, float.class,
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            float l = (Float) param.args[1];
                            float t = (Float) param.args[2];
                            float r = (Float) param.args[3];
                            float b = (Float) param.args[4];

                            float w = r - l;
                            float h = b - t;

                            // 宽度必须接近全屏，高度要够大（排除气泡等小矩形）
                            if (w < MIN_WIDTH || h < MIN_HEIGHT) return;

                            // 首次触发时读配置（此时才能拿到 Context）
                            if (!mConfigLoaded) {
                                try {
                                    Context ctx = (Context) XposedHelpers.callStaticMethod(
                                            XposedHelpers.findClass(
                                                    "android.app.ActivityThread", null),
                                            "currentApplication");
                                    if (ctx != null) loadConfig(ctx);
                                } catch (Throwable ignored) {
                                    mConfigLoaded = true;
                                    mPath = null;
                                }
                            }

                            if (!mEnabled) return;

                            Bitmap bmp = loadBitmap();
                            if (bmp == null) return;

                            try {
                                Canvas canvas = (Canvas) XposedHelpers.getObjectField(
                                        param.thisObject, "A00");
                                if (canvas == null) return;

                                // 按用户选区换算源区域。
                                // 选区被拉伸铺满屏幕，多个嵌套矩形各取自己那部分，
                                // 拼起来就是完整背景，且选区比例与屏幕一致，不变形。
                                android.graphics.Rect srcI = mapToSource(l, t, r, b);
                                if (srcI.width() <= 0 || srcI.height() <= 0) {
                                    return;   // 无效区域，保留原绘制
                                }

                                RectF dst = new RectF(l, t, r, b);
                                canvas.drawBitmap(bmp, srcI, dst, new Paint());

                                if (!mPaintLogged) {
                                    mPaintLogged = true;
                                    XposedBridge.log("[BgReplacer] 已绘制背景 "
                                            + Math.round(w) + "x" + Math.round(h)
                                            + " @" + Math.round(l) + "," + Math.round(t)
                                            + " src=" + srcI.width() + "x" + srcI.height());
                                }

                                // 阻止原矩形绘制
                                param.setResult(null);
                            } catch (Throwable ex) {
                                XposedBridge.log("[BgReplacer] 绘制异常: " + ex);
                            }
                        }
                    });

            XposedBridge.log("[BgReplacer] hook 安装成功");
        } catch (Throwable t) {
            XposedBridge.log("[BgReplacer] hook 失败: " + t);
        }
    }
}
