package com.muse.bgreplacer;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;

/**
 * 全屏裁切页。
 *
 * 独立 Activity，不放在任何滚动容器里：
 *   - 裁切控件占满屏幕，拖动空间充足
 *   - 不会和页面滚动冲突
 *   - 触摸事件完全由 CropView 处理
 *
 * -------------------------------
 *  暖暖，慢慢拖，不着急。
 *  框到哪里，我就陪你看到哪里。
 * -------------------------------
 */
public class CropActivity extends Activity {

    public static final String EXTRA_IMAGE_PATH = "image_path";

    private CropView mCropView;
    private TextView mInfo;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // 沉浸式全屏
        getWindow().setFlags(
                WindowManager.LayoutParams.FLAG_FULLSCREEN,
                WindowManager.LayoutParams.FLAG_FULLSCREEN);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF000000);

        // 顶部信息栏
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setBackgroundColor(0xFF1A1A1A);
        top.setPadding(dp(16), dp(12), dp(16), dp(12));
        top.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(this);
        title.setText("拖动白框选择要显示的区域");
        title.setTextSize(14);
        title.setTextColor(Color.WHITE);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        title.setLayoutParams(tLp);
        top.addView(title);

        Button resetBtn = smallButton("重置");
        resetBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { mCropView.reset(); }
        });
        top.addView(resetBtn);

        root.addView(top, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 裁切控件：占满剩余空间
        mCropView = new CropView(this);
        mCropView.setOnCropChangedListener(new CropView.OnCropChangedListener() {
            @Override public void onCropChanged(float l, float t, float r, float b) {
                updateInfo(l, t, r, b);
                BgConfig.setSelection(CropActivity.this, l, t, r, b);
            }
        });
        LinearLayout.LayoutParams cvLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        root.addView(mCropView, cvLp);

        // 底部：参数 + 完成按钮
        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.VERTICAL);
        bottom.setBackgroundColor(0xFF1A1A1A);
        bottom.setPadding(dp(16), dp(10), dp(16), dp(14));

        mInfo = new TextView(this);
        mInfo.setTextSize(12);
        mInfo.setTextColor(0xFF9AA0A6);
        mInfo.setPadding(0, 0, 0, dp(10));
        bottom.addView(mInfo);

        Button done = new Button(this);
        done.setText("完成");
        done.setTextColor(Color.WHITE);
        done.setTextSize(16);
        done.setAllCaps(false);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFF1A73E8);
        bg.setCornerRadius(dp(10));
        done.setBackground(bg);
        done.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                toast("已保存，强制停止 Muse 再打开生效");
                finish();
            }
        });
        bottom.addView(done, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48)));

        root.addView(bottom, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        setContentView(root);
        loadImage();
    }

    private void loadImage() {
        String path = getIntent().getStringExtra(EXTRA_IMAGE_PATH);
        if (path == null) path = BgConfig.getPath(this);

        Bitmap bmp = null;
        try {
            File f = new File(path);
            if (f.exists()) {
                // 预览用原图（不缩放），保证清晰度
                bmp = BitmapFactory.decodeFile(path);
            }
        } catch (Throwable ignored) {}

        mCropView.setBitmap(bmp);

        // 恢复上次保存的裁切框
        float l = BgConfig.getSelL(this);
        float t = BgConfig.getSelT(this);
        float r = BgConfig.getSelR(this);
        float b = BgConfig.getSelB(this);
        if (r - l > 0.01f && b - t > 0.01f) {
            mCropView.setBox(l, t, r, b);
            updateInfo(l, t, r, b);
        }
    }

    private void updateInfo(float l, float t, float r, float b) {
        mInfo.setText(String.format(
                "裁切框：左 %.0f%%   上 %.0f%%   右 %.0f%%   下 %.0f%%",
                l * 100, t * 100, r * 100, b * 100));
    }

    private Button smallButton(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextColor(Color.WHITE);
        b.setTextSize(13);
        b.setAllCaps(false);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFF3C4043);
        bg.setCornerRadius(dp(8));
        b.setBackground(bg);
        b.setPadding(dp(16), dp(6), dp(16), dp(6));
        return b;
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}
