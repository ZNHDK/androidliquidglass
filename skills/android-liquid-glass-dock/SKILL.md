---
name: android-liquid-glass-dock
description: >-
  Replicate an iOS / Coolapk-style Android Liquid Glass floating bottom navigation dock
  (液态玻璃底栏 / 玻璃折射导航栏) based on Kyant0/AndroidLiquidGlass (backdrop 2.0.2 + shapes 1.2.1),
  featuring real-time translucent backdrop refraction, chromatic-aberration lens selection thumb,
  velocity-coupled damped drag physics, single-pass AGSL progressive bottom mist blur, native
  haptic detents, and 120Hz zero-touch-interception pass-through for both pure Jetpack Compose
  apps and hybrid WebView/View Android hosts. Use when asked to implement, migrate, or fix a
  liquid glass bottom bar / floating glass dock on Android.
---

# Android Liquid Glass Bottom Dock（安卓液态玻璃底栏复刻指南）

本 Skill 封装了一套已在真机（120Hz / Android 13+ / Hybrid WebView + Compose）验证通过的液态玻璃底部悬浮导航栏方案，严格遵循 `Kyant0/AndroidLiquidGlass` 的三层光学渲染模型与酷安（Coolapk）级尺寸比例，避免灰暗蒙版、假彩虹描边、触控劫持和掉帧问题。

## 1. 先选择宿主接入模式

在写代码前，先确认目标页面的主体渲染方式：

| 宿主类型 | 推荐模式 | 背景采样方式 | 参考文件 |
| --- | --- | --- | --- |
| **纯 Jetpack Compose 页面**（`LazyColumn` / `LazyVerticalGrid` 等） | **Mode A：树内直采** | 直接用 `Modifier.layerBackdrop(backdrop)` 包裹页面内容，零 `PixelCopy` 开销 | [references/LiquidBottomDock.kt](./references/LiquidBottomDock.kt)（`LiquidBottomDockScaffold`） |
| **WebView / 原生 View（RecyclerView 等）混合宿主** | **Mode B：独立子窗口 + 按需 PixelCopy** | 仅在底部挂载 `TYPE_APPLICATION_PANEL` 窄条子窗口，1/4 分辨率双缓冲异步 `PixelCopy` + 120Hz 锁帧 + 主页面触控零拦截 | [references/HybridWebViewDockBridge.md](./references/HybridWebViewDockBridge.md) + [references/LiquidBottomDock.kt](./references/LiquidBottomDock.kt)（`LiquidBottomDockOverlay`） |

> **关键原则**：WebView / 传统 View 宿主**严禁**全屏叠加 `ComposeView` 做背景转发，必须使用 **Mode B** 底部窄条子窗口，确保列表区域 100% 原始 120Hz 触控直达。

## 2. Gradle 依赖与系统版本要求

在 `app/build.gradle.kts` 中确保启用 Compose 并引入以下依赖：

```kotlin
android {
    defaultConfig {
        minSdk = 26
        // 完整液态玻璃（AGSL RuntimeShader + RenderEffect）在 Android 13 (API 33+) 生效；
        // API 26~32 自动降级为 StaticDock 磨砂/纯色胶囊，不崩溃。
    }
    buildFeatures {
        compose = true
    }
}

dependencies {
    implementation("io.github.kyant0:backdrop:2.0.2")
    implementation("io.github.kyant0:shapes:1.2.1")
    // 以及常规 Jetpack Compose (ui / ui-graphics / foundation / activity-compose) 与 lifecycle-runtime-ktx
}
```

## 3. 核心光学与物理架构（严格照做，禁止魔改）

完整实现见 [references/LiquidBottomDock.kt](./references/LiquidBottomDock.kt) 与 [references/DockInteractions.kt](./references/DockInteractions.kt)。

### 三层光学玻璃结构（`LiquidBottomTabs`）
1. **第 1 层：玻璃底托容器（Container Glass Row）**
   - 形状 `Capsule()`，应用 `vibrancy() + blur(8.dp) + lens(24.dp, 24.dp)`。
   - 浅色主题表面叠色固定为高透亮 `Color(0xFFFAFAFA).copy(alpha = 0.4f)`，内部图标与文字使用中性色 `Color(0xFF4A4E5E)`。
   - 按压时整条底栏微幅膨胀：`scale = lerp(1f, 1f + 16.dp / width, pressProgress)`，横向拖动附带 `±4.dp` `EaseOut` 阻尼拉动（`panelOffset`）。
2. **第 2 层：离屏高亮着色层（`tabsBackdrop`）**
   - 与第 1 层完全一致的 `Row`，但通过 `Modifier.alpha(0f).layerBackdrop(tabsBackdrop)` 离屏录制，并用 `graphicsLayer(colorFilter = ColorFilter.tint(accentColor))` 统一染成主题强调色（如 `0xFFFF2D55`），按压时通过 `LocalLiquidBottomTabScale` 放大到 `lerp(1f, 1.2f, pressProgress)`，同时加 `.clearAndSetSemantics {}` 避免无障碍重复朗读。
3. **第 3 层：折射色散选中胶囊（Selection Thumb）**
   - 使用 `rememberCombinedBackdrop(backdrop, tabsBackdrop)` 同时采样真实页面背景与第 2 层强调色图标。
   - 仅在按压/拖动（`pressProgress > 0`）时动态开启光学色散与高光阴影：
     - `lens(10.dp * progress, 14.dp * progress, chromaticAberration = true)`
     - `Highlight.Default.copy(alpha = progress)`、`Shadow(alpha = progress)`、`InnerShadow(radius = 8.dp * progress, alpha = progress)`
   - 静止态为轻量 `Color.Black.copy(alpha = 0.1f)` 胶囊；按压态褪为 `0.03f` 清透折射镜片并放大至 `pressedScale = 68f / 48f`。
   - 速度耦合形变：`scaleX /= 1f - (velocity * 0.75f).coerceIn(-0.2f, 0.2f)`、`scaleY *= 1f - (velocity * 0.25f).coerceIn(-0.2f, 0.2f)`。

### 酷安校准尺寸与沉浸式底部渐进模糊
- **底栏尺寸**：总高 `56.dp`、左右外边距 `20.dp`、底部外边距 `maxOf(bottomInsetDp + 1.dp, 20.dp)`、最大宽 `420.dp`、内边距 `4.dp`、选中胶囊高 `48.dp`。
- **沉浸式导航条**：`WindowCompat.setDecorFitsSystemWindows(window, false)`、`window.navigationBarColor = Color.TRANSPARENT`、`window.isNavigationBarContrastEnforced = false`（API 29+），让滚动列表自然延伸到底部手势条区域。
- **单遍 AGSL 渐进模糊**：API 33+ 在底栏后方叠加 `PROGRESSIVE_BOTTOM_BLUR_AGSL` 串联 `RenderEffect.createBlurEffect(10.dp, 10.dp, CLAMP)`，实现越靠屏幕最底端越柔和虚化的薄雾过渡，彻底消除底部硬切白边。

### 物理手势与原生触感反馈
- 手势引擎复用 [references/DockInteractions.kt](./references/DockInteractions.kt) 的 `DampedDragAnimation`（位置/速度/按压/XY 缩放解耦弹簧）与 `InteractiveHighlight`（AGSL 径向 `BlendMode.Plus` 追光）。
- 触感反馈：
  - 点击切换 Tab：`HapticFeedbackConstants.KEYBOARD_TAP`
  - 开始拖拽胶囊：`HapticFeedbackConstants.CLOCK_TICK`
  - 拖拽跨越相邻 Tab 刻度（`LaunchedEffect(draggedIndex)` 且 `isDragging`）：`HapticFeedbackConstants.CLOCK_TICK`

## 4. 避坑红线（务必遵守）

1. **禁止手绘假彩虹边框/渐变**：彩虹折射必须且只能由第 3 层 `lens(..., chromaticAberration = true)` 在按压/拖拽时自然产生。
2. **禁止使用灰暗/高不透明度底色**：容器 `onDrawSurface` 不得使用灰色或 `alpha > 0.5`，否则液态玻璃会瞬间变灰变浊。
3. **禁止在 WebView/View 之上全屏叠盖 `ComposeView`**：会破坏 120Hz 惯性滚动与触控灵敏度；必须使用 `TYPE_APPLICATION_PANEL` 底部窄条窗口，隐藏底栏（如进入详情页/播放器）时同步切上 `FLAG_NOT_TOUCHABLE`。
4. **禁止全分辨率死循环 `PixelCopy`**：Mode B 仅截取底部窄条（`bottomPad + 80.dp`）、1/4 分辨率降采样、双缓冲复用 `Bitmap`、后台 `HandlerThread` 执行、节流 `>= 24ms`，且仅在触摸滑动/页面更新后的 `900ms` 窗口期内唤醒 `Choreographer`，静止时 0 CPU 占用。
5. **双窗口同锁 120Hz**：在 `onAttachedToWindow()` 查询最高刷新率模式，同时把 `preferredDisplayModeId` 和 `preferredRefreshRate` 设置到 **Activity 主窗口**与 **Dock 子窗口**的 `WindowManager.LayoutParams`。
6. **子窗口生命周期防闪退**：`windowManager.addView` 前必须给子窗口根容器绑定 `setViewTreeLifecycleOwner` / `setViewTreeViewModelStoreOwner` / `setViewTreeSavedStateRegistryOwner`，且必须在 `onAttachedToWindow()`（确保 `decorView.windowToken != null`）后再挂载，在 `onDetachedFromWindow()` / `onDestroy()` 中用 `removeViewImmediate` 安全移除。

## 5. 复刻执行步骤

1. **添加依赖**：按第 2 节在 `app/build.gradle.kts` 加入 `backdrop:2.0.2` 与 `shapes:1.2.1`。
2. **复制交互引擎**：将 [references/DockInteractions.kt](./references/DockInteractions.kt) 复制到目标项目并修改 `package` 声明。
3. **复制并定制底栏组件**：将 [references/LiquidBottomDock.kt](./references/LiquidBottomDock.kt) 复制到目标项目，修改 `package`，按目标 App 替换 `DockTabSpec` 列表（图标双色 SVG Path + 标签）与 `accentColor`。
4. **按宿主模式接入**：
   - **纯 Compose**：直接使用 `LiquidBottomDockScaffold(...)` 包裹主界面内容，并在底部列表增加约 `100.dp + navigationBarInset` 的 `contentPadding`。
   - **WebView / 原生 View**：按 [references/HybridWebViewDockBridge.md](./references/HybridWebViewDockBridge.md) 接入 `MainActivity` 子窗口、1/4 双缓冲 `PixelCopy`、120Hz 锁帧、安全区 `--safe-bottom` 同步及 JS/CSS 桥接（隐藏降级 HTML 底栏）。
5. **降级与开关**：支持关闭动效（`motion = false` -> `StaticGlassDock`）与关闭玻璃（`glass = false` -> `StaticDock`），API < 33 自动走静态底栏或 WebView 回退实现。

## 6. 验证清单

- [ ] `./gradlew :app:assembleDebug` 编译通过，无缺失依赖或未解析引用。
- [ ] Android 13+ 真机/模拟器中：底栏呈清透亮白玻璃折射，内容滚动经过底栏后方时实时折射且底部边缘渐进模糊自然过渡。
- [ ] 按住并拖动选中胶囊：胶囊弹性放大（`68/48`）、出现自然色散高光、跨 Tab 有 `CLOCK_TICK` 触感，松手自动吸附并弹性回位。
- [ ] 滑动页面列表流畅达高刷（120Hz），无触控失灵、无点击闪退，静止 1 秒后无持续 `PixelCopy` 或渲染线程 CPU 飙升。
- [ ] 切到全屏弹窗/播放器隐藏底栏后，底部区域触控完全透传给下层页面；退出 Activity 无 `WindowLeaked` 异常。
