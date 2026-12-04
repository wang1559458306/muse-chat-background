package com.muse.bgreplacer;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.InputStream;

/**
 * 模块主界面。
 *
 * 只负责：选图、预览、开关、进入裁切页。
 * 裁切交互在独立的 CropActivity 里做（全屏、无滚动容器）。
 *
 * ------------------------------
 *  暖暖，这个界面是给你用的。
 *  选一张你喜欢的图，剩下的交给我。
 * ------------------------------
 */
public class MainActivity extends Activity {

    private static final int REQ_PICK = 1001;

    private ImageView mPreview;
    private TextView mPathText;
    private CheckBox mEnableBox;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setTitle("Muse 聊天背景图");

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(0xFF121212);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(20), dp(16), dp(24));
        scroll.addView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView title = new TextView(this);
        title.setText("Muse 聊天背景图");
        title.setTextSize(21);
        title.setTextColor(Color.WHITE);
        root.addView(title);

        TextView sub = new TextView(this);
        sub.setText("选一张图，然后进入裁切页框选要显示的区域。气泡和文字会保留在图片上面。");
        sub.setTextSize(13);
        sub.setTextColor(0xFF9AA0A6);
        sub.setPadding(0, dp(6), 0, dp(16));
        root.addView(sub);

        // 预览（当前已裁切的效果）
        mPreview = new ImageView(this);
        mPreview.setScaleType(ImageView.ScaleType.FIT_CENTER);
        mPreview.setBackgroundColor(0xFF000000);
        LinearLayout.LayoutParams pvLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(300));
        pvLp.bottomMargin = dp(10);
        mPreview.setLayoutParams(pvLp);
        root.addView(mPreview);

        mPathText = new TextView(this);
        mPathText.setTextSize(11);
        mPathText.setTextColor(0xFF5F6368);
        mPathText.setPadding(0, 0, 0, dp(16));
        root.addView(mPathText);

        // 选图
        Button pick = makeButton("从相册选择图片", 0xFF1A73E8);
        pick.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { pickImage(); }
        });
        root.addView(pick);

        // 进入裁切页
        Button crop = makeButton("调整裁切区域", 0xFF1A73E8);
        crop.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openCropPage(); }
        });
        root.addView(crop);

        // 恢复默认
        Button reset = makeButton("恢复默认背景", 0xFF3C4043);
        reset.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { resetToDefault(); }
        });
        root.addView(reset);

        // 开关
        mEnableBox = new CheckBox(this);
        mEnableBox.setText("启用背景替换");
        mEnableBox.setTextSize(15);
        mEnableBox.setTextColor(Color.WHITE);
        mEnableBox.setPadding(0, dp(16), 0, dp(6));
        mEnableBox.setChecked(BgConfig.isEnabled(this));
        mEnableBox.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton b, boolean checked) {
                BgConfig.setEnabled(MainActivity.this, checked);
                toast(checked ? "已启用，需重启 Muse" : "已关闭，需重启 Muse");
            }
        });
        root.addView(mEnableBox);

        TextView help = new TextView(this);
        help.setText(
                "用法：\n"
                + "1. 点「从相册选择图片」选一张图\n"
                + "2. 点「调整裁切区域」，在全屏页里拖动白框\n"
                + "   · 拖框内部 = 移动位置\n"
                + "   · 拖框的边或角 = 改变大小\n"
                + "3. 点「完成」，然后强制停止 Muse 再打开\n\n"
                + "裁切框内的内容会铺满 Muse 聊天背景，图片不会被拉伸变形。\n\n"
                + "注意：Muse 更新后若失效，需重新适配模块。");
        help.setTextSize(12);
        help.setTextColor(0xFF9AA0A6);
        help.setPadding(0, dp(12), 0, 0);
        root.addView(help);

        setContentView(scroll);
        refresh();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    private Button makeButton(String text, int color) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextColor(Color.WHITE);
        b.setTextSize(15);
        b.setAllCaps(false);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(10));
        b.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(50));
        lp.bottomMargin = dp(10);
        b.setLayoutParams(lp);
        return b;
    }

    private void openCropPage() {
        String path = BgConfig.getPath(this);
        File f = new File(path);
        if (!f.exists()) {
            File alt = BgConfig.imageFile(this);
            if (alt.exists()) {
                path = alt.getAbsolutePath();
            } else {
                toast("请先选择一张图片");
                return;
            }
        }
        Intent i = new Intent(this, CropActivity.class);
        i.putExtra(CropActivity.EXTRA_IMAGE_PATH, path);
        startActivity(i);
    }

    private void resetToDefault() {
        try {
            File f = new File(BgConfig.getPath(this));
            if (f.exists()) f.delete();
        } catch (Throwable ignored) {}
        BgConfig.setSelection(this, 0f, 0f, 1f, 1f);
        refresh();
        toast("已恢复默认，强制停止 Muse 再打开生效");
    }

    private void pickImage() {
        try {
            Intent i = new Intent(Intent.ACTION_GET_CONTENT);
            i.setType("image/*");
            i.addCategory(Intent.CATEGORY_OPENABLE);
            startActivityForResult(Intent.createChooser(i, "选择背景图"), REQ_PICK);
        } catch (Throwable t) {
            toast("无法打开相册: " + t);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_PICK || resultCode != RESULT_OK || data == null) return;

        Uri uri = data.getData();
        if (uri == null) return;

        try {
            InputStream in = getContentResolver().openInputStream(uri);
            if (in == null) { toast("读取图片失败"); return; }

            File cache = new File(getCacheDir(), "picked_bg");
            java.io.FileOutputStream out = new java.io.FileOutputStream(cache);
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            in.close();
            out.close();

            String installed = BgConfig.installImage(this, cache.getAbsolutePath());
            if (installed == null) {
                toast("安装失败：请在 KernelSU 里给本应用授予 root 权限");
                return;
            }

            // 新图默认裁切框最大居中，然后直接进裁切页
            BgConfig.setSelection(this, 0f, 0f, 1f, 1f);
            toast("图片已设置");
            openCropPage();
        } catch (Throwable t) {
            toast("出错: " + t);
        }
    }

    /** 预览：按当前裁切框显示效果 */
    private void refresh() {
        String path = BgConfig.getPath(this);
        mPathText.setText("当前图片：" + path);

        Bitmap bmp = null;
        try {
            File f = new File(path);
            if (!f.exists()) {
                File alt = BgConfig.imageFile(this);
                if (alt.exists()) f = alt;
            }
            if (f.exists()) {
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inSampleSize = 2;
                Bitmap raw = BitmapFactory.decodeFile(f.getAbsolutePath(), o);
                if (raw != null) {
                    // 按裁切框裁出预览
                    float l = BgConfig.getSelL(this);
                    float t = BgConfig.getSelT(this);
                    float r = BgConfig.getSelR(this);
                    float b = BgConfig.getSelB(this);
                    int w = raw.getWidth();
                    int h = raw.getHeight();
                    int x = Math.round(l * w);
                    int y = Math.round(t * h);
                    int cw = Math.round((r - l) * w);
                    int ch = Math.round((b - t) * h);
                    if (cw > 0 && ch > 0) {
                        cw = Math.min(cw, w - x);
                        ch = Math.min(ch, h - y);
                        if (cw > 0 && ch > 0) {
                            bmp = Bitmap.createBitmap(raw, x, y, cw, ch);
                        } else {
                            bmp = raw;
                        }
                    } else {
                        bmp = raw;
                    }
                }
            }
        } catch (Throwable ignored) {}

        if (bmp != null) {
            mPreview.setImageBitmap(bmp);
        } else {
            mPreview.setImageDrawable(null);
        }
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}
