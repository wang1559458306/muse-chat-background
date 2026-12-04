# 调试记录

从想换背景到最后跑起来，中间试错的记录。都是实际测过的，没测的没写。

## 先看包

Muse 是 Meta 官方的包，证书主体 Meta Platforms Inc.，v2+v3 签名，Google Play 渠道。顺手纠正几个网上乱传的：

- targetSdk 37 是 Android 17，不是 16
- 没用 React Native。搜到的 2 处命中是 `com/facebook/reactive**socket**/` 的前缀误匹配
- adjust、segment 都是 0 命中，appsflyer 只有一处设置页文案
- 没有端侧大模型，`llama`/`gguf`/`onnx` 全是 0。AI 跑在云端，连接是 `wss://<uuid>.metaaivm.com/`

## 找 hook 点，试了 7 种

**改主题对象。** `HatchConversationTheme` 有 10 个实例，背景字段 `chatBackgroundLight/chatBackgroundDark` 是 long。改完调 `recreate()`，画面没变化。Compose 在组合阶段读一次就固化了，后面改对象没用。

**hook getter。** 16 个 getter 全 hook 上，滚 8 秒加切 tab，调用次数全是 0。Kotlin data class 的 getter 被 R8 内联成直接读字段了。

**改 lambda 的 final 字段。** `HatchConversationContent$7$2$1$1.$chatBackground` 是 final long。改了 8 个实例，30 秒左右进程崩了，应该是破坏了 Compose 的 snapshot 一致性。

**改 Window 背景。** `setBackgroundDrawable` 和 `setBackgroundColor` 都执行成功了，`getBackground()` 也确认换了，画面还是没变化。AndroidComposeView 不透明地盖满整个窗口。

**在下面垫 ImageView。** 往 `ContentFrameLayout[0]` 插了红色 ImageView，children=2 确认插进去了，屏幕不露红。

**hook Java Canvas。** hook 了 `BaseRecordingCanvas`、`BaseCanvas`、`Canvas` 的 drawRect，0 次调用。Compose 把绘制指令录进 native 的 RenderNode，不走 Java Canvas。

**跳过全屏 drawRect。** 抓到 21 次全屏 drawRect（`#FF050505` 16 次、`#FF000000` 5 次），全跳过，背景还是黑的。说明那些是别的组件，聊天背景不在这条路上。

## 突破口

两个关键点。

一是 Frida 要用 spawn 模式。`A01` 只在首次组合时调用，attach 上去的时候已经组合完了，什么都抓不到。spawn 在进程启动前挂钩，命中 14 次。

二是调用栈：

```
X.2p4.draw(X.2RG)          Compose 节点绘制，41 次
  └─ X.2of.A00
      └─ X.2lb.A01
          └─ X.2kj.A9j     桥接层
              └─ BaseRecordingCanvas.drawRect
```

`X.2kj` 的字段 `A00` 就是真实的 `android.graphics.Canvas`。hook `A9j` 就能截住背景矩形。

还有颜色编码：Compose 的 Color 是 `ARGB << 32 | colorSpaceId`，高 32 位才是颜色。前面几版我往低位写，这是失败的原因之一。

## 裁切交互也绕了弯

- 整图缩放铺满：人物被拉长 67.6%，头像还挡脸
- 选区框能跑到图片外面（`Math.min` 用错了方向）
- 参数用像素坐标：UI 用缩略图、hook 用原图，单位对不上，只有一半
- 裁切控件放在 ScrollView 里：一拖页面就滚

参考了 uCrop（Yalantis，Apache-2.0）的 CropImageView 里保证图片盖住裁切框的写法。最后定的方案是图片不动、框在图上移，框比例锁 9:19.5。

## 环境坑

**mediaserver 崩溃。** 连着 6 次 `APP CRASH(NATIVE) status=11`，栈在 `libmedia.so` 的 `BpResourceManagerService::reclaimResourcesFromClientsPendingRemoval`。原因是手贱执行了 `killall mediaserver`，Binder 状态坏了。重启手机解决。

**frida-server detach 崩溃。** hook 了热路径方法再 detach，留了悬空 trampoline，`SIGBUS (BUS_ADRALN)`。方法已经被 JIT 回收了。后来改用 LSPosed，不用 detach。

**KernelSU 授权。** 模块要 su 写 `/data/local/tmp/musebg/`，没授权时报 Permission denied。在 KernelSU 管理器里给模块开超级用户就行。

**xposed_init 位置。** 必须放 `assets/xposed_init`，放根目录 LSPosed 扫不到。

## 数据

调试 30 多轮，失败方案 7 种，源码约 1200 行，v15 的 APK 25 KB。裁切放大倍数从最初的 6.7x 降到 1.68x。
