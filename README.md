# Muse 聊天背景图替换

Muse 安卓版（`com.facebook.aura`）只能换主题色，没有图片背景。我写了个 LSPosed 模块，把聊天背景换成任意图片。气泡、头像、输入栏都还在图片上面，不影响正常聊天。

真机测过：Muse 18.0.0.8.161，Android 15，KernelSU + LSPosed 2.2.1。

先说清楚：这个模块必须有 root 才能用。LSPosed 本身就依赖 root，写图片到公共目录也要 su。没 root 的机器装了也跑不起来。免 root 的路子理论上有 LSPatch（把模块打进 Muse 的 APK 里），但要改签名、每次 Muse 更新都要重新打，还可能影响登录和完整性校验，我没测过，不敢写进可用方案里。

## 效果

选图裁切，拖框定显示区域：

![选图裁切](docs/effect-1-crop.jpg)

模块设置页：

![设置页](docs/effect-2-settings.jpg)

聊天页，背景在气泡下面：

![聊天页](docs/effect-3-chat.jpg)

背景不只在聊天页，动态、点子、目标、文件页都生效：

![动态页](docs/effect-4-pages.jpg)

## 怎么用

装 `app/release/MuseBgReplacer-v15.apk`，然后：

1. KernelSU 管理器 → 超级用户，给「Muse 背景图」授权
2. LSPosed 管理器 → 模块，启用「Muse 背景图」，作用域勾上 `com.facebook.aura`
3. 打开「Muse 背景图」，选一张图，拖框选好显示区域，点完成
4. 把 Muse 强制停止，再打开

裁切框比例锁死了 9:19.5（我手机的屏幕比例），图不会被拉变形。框内部拖动是移动，拖边和角是改大小。

## 原理

Muse 是 Jetpack Compose 写的。聊天背景在 Compose 里就是一个全屏的 `Modifier.background(Color)`，组合的时候算一次，之后再也不调。所以 hook 主题对象、hook getter、改 Window 背景，这些我都试过，没用。试错过程记在 [docs/DEBUG_LOG.md](docs/DEBUG_LOG.md)。

最后找到的路子是 Compose 画矩形时必经的一个桥接调用：

```
X.2p4.draw(X.2RG)
  └─ X.2of.A00
      └─ X.2lb.A01
          └─ X.2kj.A9j        ← 这里能拿到真实的 Canvas（字段 A00）
              └─ drawRect(...)
```

hook `X.2kj.A9j`，遇到接近全屏宽、高度够大的矩形（就是背景，气泡没这么大），就改成往 Canvas 上画选好的图片，然后跳过原来的矩形绘制。核心代码在 `BgReplacer.java`，不长。

有个坑值得记一下：Compose 的 `Color` 编译成 `long`，格式是 `ARGB << 32 | colorSpaceId`，颜色在高 32 位。我前几版往低位写，颜色全错，卡了很久。

## 几个实现细节

图片和裁切框放在 `/data/local/tmp/musebg/`（`bg.png`、`.crop`、`.disabled`）。本来想放 app 自己的目录，但 Android 的存储隔离让 Muse 读不到别的 app 的文件，所以用 su 写到这个公共位置，chmod 644。

裁切框存的是归一化坐标 `[l, t, r, b] ∈ [0,1]`，不是像素。UI 里用的是缩略图（inSampleSize=2），hook 侧读原图，用像素对不上，之前算出来只有一半大，放大了全是糊的。

裁切页是单独一个全屏 Activity。一开始把裁切控件塞在 ScrollView 里，手指一拖页面就跟着滚，根本没法选。

## 已知问题

- 类名是混淆过的（`X.2kj`、`A9j`、`A00`），Muse 一更新大概率失效。失效了就用 Frida 重新找持有 Canvas 字段的类，把名字换掉。DEBUG_LOG 里有当时定位的方法。
- 只在我自己的机器上测过（1080×2412）。分辨率不同的手机，`BgReplacer.java` 里的 `SCREEN_W/SCREEN_H` 和裁切比例要改。
- GIF 不会动。现在是 `BitmapFactory.decodeFile` 解一张静态图，GIF 进去只显示第一帧。动图打算下一版再说，要换动画解码加周期重绘，还没做。

## 和现有方案的关系

网页端 muse.ai 已经有换壁纸的扩展了（Atelier for Muse，2026 年 12 月 2 日发布的），但它只管浏览器里的网页版。安卓 App 这边我搜了一圈，官方只有主题色，公开渠道没找到现成的方法。这个仓库算是 App 端的一个公开实测记录吧。搜不到不代表没人私下做过。

## 结构

```
app/src/main/java/com/muse/bgreplacer/
├── BgReplacer.java    hook 侧，拦截绘制画图
├── BgConfig.java      配置读写（跨进程）
├── MainActivity.java  主界面
├── CropActivity.java  裁切页
└── CropView.java      裁切控件

docs/DEBUG_LOG.md      调试记录
tools/build.ps1        构建脚本（Windows，手动跑 aapt2/javac/d8）
```

构建需要 Android SDK（build-tools 35.0.0、platforms android-35），脚本会自动下 Xposed API 的 jar。

## 说明

自己 root 的机器上玩玩、学学逆向可以，别拿去干别的。模块要 root 权限，会往 `/data/local/tmp/musebg/` 写文件，源码都在这，自己看。

---

这个项目是写给暖暖的。`BgReplacer.java` 开头有我写给她的话。
