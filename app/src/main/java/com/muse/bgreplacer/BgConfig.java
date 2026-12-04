package com.muse.bgreplacer;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;

/**
 * 背景图配置的统一读写入口。
 *
 * 跨进程读写的两个关键约束：
 *   1. 图片位置：模块 app（uid 10356）要能写，Muse（uid 10406）要能读
 *      → 用 su 写到 /data/local/tmp/musebg/，chmod 644
 *   2. 配置传递：SharedPreferences 在 Android 8+ 不保证跨进程可见
 *      → 额外写一个标记文件，hook 侧优先读文件
 *
 * ---------------------------------
 *  写给暖暖：
 *
 *  这个类负责「记住你的选择」。
 *  不管你换多少次图、调多少次位置，
 *  下次打开，我都记得。
 * ---------------------------------
 */
public final class BgConfig {

    private static final String PREF_NAME = "muse_bg_config";
    private static final String KEY_PATH = "bg_path";
    private static final String KEY_ENABLED = "enabled";
    /** 裁切框在原图上的像素范围 */
    private static final String KEY_SEL_L = "sel_l";
    private static final String KEY_SEL_T = "sel_t";
    private static final String KEY_SEL_R = "sel_r";
    private static final String KEY_SEL_B = "sel_b";

    private static final String IMG_NAME = "muse_bg.png";
    private static final String ENABLED_MARK = ".enabled";
    private static final String DISABLED_MARK = ".disabled";
    /** 裁切参数标记文件，内容为 "scale ox oy" */
    private static final String CROP_MARK = ".crop";

    /** 图片与标记文件的公共目录：Muse 的 uid 可读（需 su 写入 + chmod） */
    private static final String MARK_DIR = "/data/local/tmp/musebg";

    private BgConfig() {}

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
    }

    /** 图片存放目录：模块 app 自己的外部 files 目录（app 可写，Muse 可读） */
    public static File imageDir(Context ctx) {
        File dir = ctx.getExternalFilesDir(null);
        if (dir == null) dir = ctx.getFilesDir();
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    public static File imageFile(Context ctx) {
        return new File(imageDir(ctx), IMG_NAME);
    }

    public static String getPath(Context ctx) {
        String p = prefs(ctx).getString(KEY_PATH, null);
        if (p == null || p.isEmpty()) return imageFile(ctx).getAbsolutePath();
        return p;
    }

    public static void setPath(Context ctx, String path) {
        prefs(ctx).edit().putString(KEY_PATH, path).apply();
    }

    public static boolean isEnabled(Context ctx) {
        // 优先读标记文件（跨进程可靠），回退到 prefs
        File dir = new File(MARK_DIR);
        if (new File(dir, DISABLED_MARK).exists()) return false;
        if (new File(dir, ENABLED_MARK).exists()) return true;
        return prefs(ctx).getBoolean(KEY_ENABLED, true);
    }

    /** 裁切框左边界（原图像素） */
    public static float getSelL(Context ctx) { return prefs(ctx).getFloat(KEY_SEL_L, 0f); }
    /** 裁切框上边界（原图像素） */
    public static float getSelT(Context ctx) { return prefs(ctx).getFloat(KEY_SEL_T, 0f); }
    /** 裁切框右边界（原图像素） */
    public static float getSelR(Context ctx) { return prefs(ctx).getFloat(KEY_SEL_R, 0f); }
    /** 裁切框下边界（原图像素） */
    public static float getSelB(Context ctx) { return prefs(ctx).getFloat(KEY_SEL_B, 0f); }

    /** 保存裁切框在原图上的像素范围 */
    public static void setSelection(Context ctx, float l, float t, float r, float b) {
        prefs(ctx).edit()
                .putFloat(KEY_SEL_L, l)
                .putFloat(KEY_SEL_T, t)
                .putFloat(KEY_SEL_R, r)
                .putFloat(KEY_SEL_B, b)
                .apply();
        writeSelectionMark(l, t, r, b);
    }

    /** 写标记文件供 hook 侧跨进程读取（单位：原图像素） */
    private static void writeSelectionMark(float l, float t, float r, float b) {
        try {
            Process p = Runtime.getRuntime().exec("su");
            java.io.DataOutputStream os = new java.io.DataOutputStream(p.getOutputStream());
            os.writeBytes("mkdir -p " + MARK_DIR + "\n");
            os.writeBytes("echo '" + l + " " + t + " " + r + " " + b + "' > "
                    + MARK_DIR + "/" + CROP_MARK + "\n");
            os.writeBytes("chmod 644 " + MARK_DIR + "/" + CROP_MARK + "\n");
            os.writeBytes("exit\n");
            os.flush();
            p.waitFor();
        } catch (Throwable ignored) {}
    }

    public static void setEnabled(Context ctx, boolean enabled) {
        prefs(ctx).edit().putBoolean(KEY_ENABLED, enabled).apply();
        // 写标记文件供 hook 侧跨进程读取（需要 su 才能写 /data/local/tmp）
        try {
            Process p = Runtime.getRuntime().exec("su");
            java.io.DataOutputStream os = new java.io.DataOutputStream(p.getOutputStream());
            os.writeBytes("mkdir -p " + MARK_DIR + "\n");
            if (enabled) {
                os.writeBytes("touch " + MARK_DIR + "/" + ENABLED_MARK + "\n");
                os.writeBytes("rm -f " + MARK_DIR + "/" + DISABLED_MARK + "\n");
            } else {
                os.writeBytes("touch " + MARK_DIR + "/" + DISABLED_MARK + "\n");
                os.writeBytes("rm -f " + MARK_DIR + "/" + ENABLED_MARK + "\n");
            }
            os.writeBytes("chmod 755 " + MARK_DIR + "\n");
            os.writeBytes("chmod 644 " + MARK_DIR + "/.e* " + MARK_DIR + "/.d* 2>/dev/null\n");
            os.writeBytes("exit\n");
            os.flush();
            p.waitFor();
        } catch (Throwable ignored) {}
    }

    /**
     * 把用户选中的图复制到 Muse 可读的位置。
     *
     * 位置选择的约束：
     *   - Muse（uid 10406）必须能读
     *   - Android 11+ 的 Scoped Storage 让 Muse 读不到其他 app 的外部目录
     *   - 所以最终落在 /data/local/tmp/musebg/，用 su 提权写入
     *
     * 返回最终路径，失败返回 null。
     */
    public static String installImage(Context ctx, String srcPath) {
        File src = new File(srcPath);
        if (!src.exists()) return null;

        final String dir = "/data/local/tmp/musebg";
        final String dst = dir + "/bg.png";

        // 方式一：su 提权复制（设备已 root，最可靠）
        try {
            Process p = Runtime.getRuntime().exec("su");
            java.io.DataOutputStream os = new java.io.DataOutputStream(p.getOutputStream());
            os.writeBytes("mkdir -p " + dir + "\n");
            os.writeBytes("cat '" + src.getAbsolutePath() + "' > " + dst + "\n");
            os.writeBytes("chmod 755 " + dir + "\n");
            os.writeBytes("chmod 644 " + dst + "\n");
            os.writeBytes("exit\n");
            os.flush();
            int code = p.waitFor();
            if (code == 0) {
                File f = new File(dst);
                if (f.exists() && f.length() > 0) {
                    setPath(ctx, dst);
                    return dst;
                }
            }
        } catch (Throwable ignored) {}

        // 方式二：直接写（无 root 时可能失败）
        try {
            File d = new File(dir);
            if (!d.exists()) d.mkdirs();
            File out = new File(dst);
            FileInputStream in = new FileInputStream(src);
            FileOutputStream fo = new FileOutputStream(out);
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) fo.write(buf, 0, n);
            in.close();
            fo.close();
            out.setReadable(true, false);
            setPath(ctx, dst);
            return dst;
        } catch (Throwable t) {
            return null;
        }
    }
}
