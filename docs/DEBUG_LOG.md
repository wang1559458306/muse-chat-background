# 调试记录

从「不可能」到真正跑起来，完整的技术探索过程。

每一条都是实际踩过的坑，没有一条是猜的。

---

## 第一阶段：包体分析

### 结论

Meta 官方正版应用，不是恶意软件。

| 证据 | 值 |
|---|---|
| 证书主体 | `Meta Platforms Inc.` |
| 签发者 | `Meta Android Code Signing Intermediate CA 2024-11` |
| 签名方案 | v2 + v3 |
| 安装渠道 | Google Play |

### 纠正的错误认知

| 误传 | 实测 |
|---|---|
| targetSdk 37 = Android 16 | **API 37 = Android 17** |
| 用 React Native | 无。2 处命中是 `com/facebook/reactive**socket**/` 前缀误匹配 |
| adjust + appsflyer + segment 三个归因 SDK | adjust **0**、segment **0**，appsflyer 仅 1 处设置页文案 |
| 端侧 LLM 推理 | `llama`/`gguf`/`onnx` 全 **0** 命中 |

AI 实际跑在云端 VM：`wss://<uuid>.metaaivm.com/`

---

## 第二阶段：寻找 hook 点（走了很多弯路）

### 尝试 1：改主题对象 —— 失败

`HatchConversationTheme` 有 10 个实例，背景字段是 `long`。

```
chatBackgroundLight / chatBackgroundDark
```

改完后 `recreate()` 强制重建，**画面无变化**。

**原因**：Compose 在组合阶段读一次就固化了。之后改对象对当前屏幕无效。

### 尝试 2：hook getter —— 0 次调用

hook 全部 16 个 getter，8 秒滚动 + 切换 tab：

```
[RESULT] 8 秒内各 getter 调用次数：
  <全部 0 次>
```

**原因**：Kotlin data class 的 getter 被 R8 内联成直接字段访问。

### 尝试 3：改 lambda 的 final 字段 —— 崩溃

`HatchConversationContent$7$2$1$1.$chatBackground` 是 `final long`。

改 8 个实例后，约 30 秒进程崩溃。

**原因**：破坏 Compose snapshot 一致性。

### 尝试 4：改 Window 背景 —— 无效

```java
act.getWindow().setBackgroundDrawable(红色);
act.getWindow().getDecorView().setBackgroundColor(红色);
```

两个调用都成功执行（`decorView.getBackground()` 确认已换），**画面无变化**。

**原因**：`AndroidComposeView` 以不透明方式覆盖整个窗口。

### 尝试 5：插入 ImageView 垫底 —— 无效

在 `ContentFrameLayout[0]` 插入红色 ImageView（`children=2` 确认成功），
**屏幕不露红**。

### 尝试 6：hook Java Canvas —— 0 次

hook `BaseRecordingCanvas` / `BaseCanvas` / `Canvas` 的 `drawRect`：

```
[TOTAL] 0 drawRect calls
```

**原因**：Compose 把绘制指令录进 native RenderNode，不走 Java Canvas。

### 尝试 7：跳过全屏 drawRect —— 无效

抓到了 21 次全屏 `drawRect`（`#FF050505` ×16、`#FF000000` ×5），
全部跳过，**背景仍然黑色**。

**原因**：那些是别的组件，聊天背景在别处。

---

## 第三阶段：突破

### 关键发现：spawn 模式

`A01` 只在**首次组合**时调用。用 Frida 的 `spawn` 模式在进程启动前挂钩，
成功命中 14 次。

### 关键发现：调用栈

```
X.2p4.draw(X.2RG)          ← Compose 节点绘制，41 次
  └─ X.2of.A00
      └─ X.2lb.A01
          └─ X.2kj.A9j     ← 桥接层
              └─ BaseRecordingCanvas.drawRect
```

`X.2kj` 持有真实的 `android.graphics.Canvas`（字段 `A00`）。

**这就是唯一的突破口。**

### 颜色编码

```
value = ARGB << 32 | colorSpaceId
```

高 32 位是实际颜色。之前往低位写，颜色全错 —— 这是前几版失败的根因之一。

---

## 第四阶段：裁切交互（又走了弯路）

### 错误方向

| 错误 | 表现 |
|---|---|
| 整图缩放铺满 | 人物被拉长 67.6%，头像挡脸 |
| 选区框动、图片固定但用 `Math.min` | 框能跑到图片外面 |
| 参数用像素坐标 | UI 用缩略图、hook 用原图，单位不匹配，只有一半 |
| 裁切控件放 ScrollView 里 | 拖动时整个页面上滚 |

### 正确方向

参考 uCrop（Yalantis，Apache-2.0）的 `CropImageView`：

```java
// 关键：保证图片盖住裁切框
mMinScale = Math.max(cropW / imgW, cropH / imgH);
```

但这个是「图片动、框固定」，对应的是**裁切框最大化铺满**的场景。

最终的方案是：**图片静止完整显示，框在图片上移动和缩放**。
框的比例锁定 9:19.5，所以图片永不变形。

---

## 踩过的环境坑

### mediaserver 崩溃

连续 6 次 `APP CRASH(NATIVE) status=11`，栈全在系统库：

```
libmedia.so → BpResourceManagerService::reclaimResourcesFromClientsPendingRemoval
```

**原因**：我执行了 `killall mediaserver`，把 Binder 状态打坏了。

**解决**：重启手机。

### frida-server detach 崩溃

hook 热路径方法后 detach，留下悬空 trampoline：

```
SIGBUS (BUS_ADRALN), fault addr 0x317e46d020fe2
#00 pc <unknown>
```

**原因**：方法已被 JIT 回收。

**解决**：改用 LSPosed（进程级 hook，不需要 detach）。

### KernelSU 授权

模块 app（uid 10356）需要 root 才能写 `/data/local/tmp/musebg/`。
未授权时：

```
/system/bin/sh: can't create /data/local/tmp/musebg/sutest.txt: Permission denied
```

**解决**：在 KernelSU 管理器里给模块授权。

### xposed_init 位置

```
错误：xposed_init              ← 根目录
正确：assets/xposed_init       ← assets 目录
```

放错位置 LSPosed 完全扫不到模块。

---

## 关键数据

| 指标 | 值 |
|---|---|
| 调试轮次 | 30+ |
| 失败方案 | 7 种 |
| 源码行数 | ~1200 |
| APK 大小 | 25 KB（v15 实测） |
| 放大倍数 | 1.68x（优化前 6.7x） |

