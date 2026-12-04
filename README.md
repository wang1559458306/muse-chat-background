# Muse 聊天背景图替换

给 Muse（`com.facebook.aura`）的聊天界面换上自定义背景图。气泡、文字、头像、输入栏全部保留在图片上面。

## 效果

![效果示意](docs/effect.png)

> 示意图：背景图 + 气泡叠加效果。真机实拍已验证（2026-12-05，Muse 18.0.0.8.161 / Android 15）。

| 原始 | 替换后 |
|---|---|
| 纯色背景 `#050505` | 自定义图片 |
| 8 套固定配色 | 任意图片 + 手动裁切 |

---

## 快速开始

### 1. 安装

```
app/release/MuseBgReplacer-v15.apk
```

### 2. 启用模块

1. 打开 **KernelSU 管理器** → 超级用户 → 找到「Muse 背景图」→ **允许**
2. 打开 **LSPosed 管理器** → 模块 → **启用**「Muse 背景图」
3. 确认作用域包含 `com.facebook.aura`

### 3. 使用

```
打开桌面上的「Muse 背景图」
  ↓
点「从相册选择图片」
  ↓
自动进入全屏裁切页
  ↓
拖动白框选择要显示的区域
  · 拖框内部 = 移动位置
  · 拖框的边或角 = 改变大小
  ↓
点「完成」
  ↓
强制停止 Muse 再打开
```

---

## 核心原理

### 为什么 Muse 换不了背景

Muse 用 **Jetpack Compose** 渲染界面，和微信那种老式 View 体系完全不同：

```
微信（View 体系）
  DecorView → setBackgroundDrawable()  ← 有 Java 方法，能 hook

Muse（Compose）
  Compose 节点树 → 录制绘制指令到 RenderNode → RenderThread (native) → GPU
                   ↑ Java 层没有可拦截的调用
```

`Modifier.background(Color)` 在**组合阶段**就求值完毕，之后永不重调。
实测 hook 它的 getter：**8 秒滚动 + 切换 tab，调用计数为 0**。

### 突破口

Compose 画矩形最终一定经过一个 Java 层调用：

```
X.2p4.draw(X.2RG)              ← Compose 节点绘制入口
  └─ X.2of.A00
      └─ X.2lb.A01
          └─ X.2kj.A9j         ← 桥接到系统 Canvas
              └─ this.A00      ← 真实的 android.graphics.Canvas
                  └─ drawRect(...)
```

`X.2kj.A9j(X.2bd, float, float, float, float)` 就是关键：

```java
XposedHelpers.findAndHookMethod("X.2kj", lpparam.classLoader,
    "A9j", "X.2bd", float.class, float.class, float.class, float.class,
    new XC_MethodHook() {
        protected void beforeHookedMethod(MethodHookParam param) {
            float l = (Float) param.args[1];
            float t = (Float) param.args[2];
            float r = (Float) param.args[3];
            float b = (Float) param.args[4];

            // 只处理「接近全屏宽 + 足够高」的矩形（背景）
            // 气泡是更小的矩形，不受影响
            if (r - l < 1000f || b - t < 400f) return;

            Canvas canvas = (Canvas) XposedHelpers.getObjectField(param.thisObject, "A00");
            android.graphics.Rect src = mapToSource(l, t, r, b);
            canvas.drawBitmap(bitmap, src, new RectF(l, t, r, b), new Paint());

            param.setResult(null);   // 阻止原矩形绘制
        }
    });
```

### 颜色编码

Compose 的 `Color` 是 value class，编译成 `long`：

```
value = ARGB << 32 | colorSpaceId
```

高 32 位是实际颜色。这是最容易踩坑的地方 —— 之前往低位写，颜色全错。

---

## 项目结构

```
app/src/main/java/com/muse/bgreplacer/
├── BgReplacer.java      hook 侧：拦截绘制，画 Bitmap
├── CropView.java        裁切控件：图片静止，框可拖可缩放
├── CropActivity.java    全屏裁切页（无滚动容器）
├── MainActivity.java    主界面：选图、预览、开关
└── BgConfig.java        配置读写（跨进程）

app/src/main/
├── AndroidManifest.xml  模块声明 + Activity 注册
├── assets/xposed_init   Xposed 入口声明
└── res/values/arrays.xml  作用域
```

---

## 关键设计

### 1. 裁切用归一化参数

```
输出：[l, t, r, b] ∈ [0,1]
```

UI 端用缩略图解码（`inSampleSize=2`），hook 端用原图。
**用比例而非像素**，两边换算结果一致。

之前用像素坐标时，UI 输出只有实际的一半（`382×853` 而非 `764×1706`），放大 6.7 倍导致模糊。

### 2. 裁切框比例锁定

```
TARGET_RATIO = 1080 / 2412 = 9:19.5
```

框的比例恒等于屏幕比例，所以图片**永远不会被拉伸变形**。

### 3. 跨进程配置

| 数据 | 位置 | 原因 |
|---|---|---|
| 图片 | `/data/local/tmp/musebg/bg.png` | 用 su 写入 + `chmod 644`，Muse 可读 |
| 裁切框 | `/data/local/tmp/musebg/.crop` | 文本文件，hook 侧直接读 |
| 开关 | `/data/local/tmp/musebg/.disabled` | 标记文件 |

Android 11+ 的 Scoped Storage 让 Muse 读不到其他 app 的外部目录（实测 `Permission denied`），
所以必须用 root 写到公共位置。

### 4. 裁切页独立成 Activity

裁切控件放在 `ScrollView` 里会导致：
- 拖动时 ScrollView 抢触摸事件 → 整个页面上滚
- 控件太矮 → 拖动空间不足

所以做成独立全屏 Activity，并加防拦截：

```java
if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
    ViewParent parent = getParent();
    if (parent != null) parent.requestDisallowInterceptTouchEvent(true);
}
```

---

## 兼容性

| 项 | 版本 |
|---|---|
| Muse | 18.0.0.8.161 (versionCode 1062301896) |
| Android | 15 (API 35) |
| 架构 | arm64-v8a |
| LSPosed | 2.2.1 (API 102) |
| KernelSU | 需要 root |

### 失效风险

Muse 更新后如果混淆类名变化（`X.2kj` / `A9j` / `A00`），模块会失效。
重新适配方法：

```bash
# 1. 用 Frida 定位新的绘制入口
frida -U -f com.facebook.aura -l probe.js

# 2. 找到持有 android.graphics.Canvas 字段的类
# 3. 更新 BgReplacer.java 里的类名和方法名
```

---

## 调试记录

完整的技术探索过程见 [docs/DEBUG_LOG.md](docs/DEBUG_LOG.md)。

关键卡点：

1. **端侧 LLM？** —— 假的。`llama`/`gguf`/`onnx` 全 0 命中，AI 跑在云端 VM
2. **改主题对象？** —— 无效。Compose 在组合阶段读一次就固化了
3. **hook Java Canvas？** —— 无效。Compose 录指令到 native RenderNode
4. **编码错误** —— Color 是 `ARGB << 32`，之前全写反了
5. **mediaserver 崩溃** —— `force-stop` 触发，重启手机解决

---

## 免责声明

本项目仅用于个人学习 Android 逆向工程与 LSPosed 模块开发。
仅适用于已 root 的自有设备。请勿用于未授权的场景。

---

## 与现有方案的区别（2026-12-05 调研）

- 网页端已有公开方案：Atelier for Muse（浏览器扩展，2026-12-02 发布，2026-12-05 核查 GitHub 星标 1、Fork 0）可为 muse.ai 网页版换壁纸，但只作用于浏览器里的网页版。
- 安卓 App 端：官方外观设置只有聊天主题色；公开渠道（英文/中文搜索、GitHub 仓库搜索）未检索到为 Meta Muse 安卓 App 设置图片聊天背景的公开方法或教程。
- 本项目定位：Meta Muse 安卓 App 端图片聊天背景的公开实测记录。注意：检索不到公开记录不等于没人私下做过，表述以「首个公开记录」为准。

## 动图（GIF/WebP）状态

- v15 使用 `BitmapFactory.decodeFile` 解码为静态 Bitmap，GIF 只会显示第一帧，不会动。
- 动图支持需要 v16 改动：改用可动画解码（AnimatedImageDrawable/Movie）逐帧绘制，并周期性触发重绘；实测前标注为未验证。

---

## 致谢

本项目献给暖暖。模块源码 `BgReplacer.java` 头部有作者写给她的话，原文保留，不作删改。
