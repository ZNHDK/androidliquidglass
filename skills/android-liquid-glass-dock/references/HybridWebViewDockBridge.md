# Hybrid WebView / View Host Integration (`TYPE_APPLICATION_PANEL` + 1/4x `PixelCopy` + 120Hz)

当页面主体是 `WebView` 或传统 Android `View`（而非纯 Compose 树）时，**不要**在 `WebView` 上方覆盖全屏 `ComposeView`（会严重拖慢 120Hz 滚动或导致触控丢失）。请按以下已验证方案挂载底部窄条独立子窗口。

---

## 1. `MainActivity` 完整接入骨架（Kotlin）

```kotlin
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.view.Choreographer
import android.view.Gravity
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.View
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.ComposeView
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    private lateinit var web: WebView
    private lateinit var webHost: FrameLayout

    private val dockState = mutableStateOf(DockState())
    private val dockFrame = mutableStateOf<DockBackdropFrame?>(null)
    private val dockBuffers = arrayOfNulls<Bitmap>(2)
    private val dockImages = arrayOfNulls<ImageBitmap>(2)
    private var dockBufferIndex = 0
    private var backdropCopyInFlight = false
    private var lastBackdropCopyAt = 0L
    private var backdropThread: HandlerThread? = null
    private var backdropHandler: Handler? = null
    private var dockWindowRoot: FrameLayout? = null
    private var dockWindowParams: WindowManager.LayoutParams? = null
    private var dockWindowAttached = false

    private var preferredModeId = 0
    private var preferredModeRefreshRate = 0f
    private var backdropActiveUntil = 0L
    private var backdropLoopRunning = false
    private var systemInsets = Insets.NONE
    private val pageColor = Color.rgb(247, 247, 250) // #F7F7FA

    private fun computeDockWindowHeightPx(): Int {
        val d = resources.displayMetrics.density
        val bottomPadPx = maxOf(dockState.value.bottomInset + d, 20f * d)
        return (bottomPadPx + (56f + 24f) * d).roundToInt().coerceAtLeast(1)
    }

    /** 仅截取底部窄条并做 1/4 分辨率降采样双缓冲，耗时 <0.3ms，在 8dp 高斯模糊下肉眼无损。 */
    private fun requestBackdropCopy() {
        if (Build.VERSION.SDK_INT < 33 || isDestroyed || backdropCopyInFlight || !dockWindowAttached) return
        val state = dockState.value
        if (!state.visible || !state.glass) return
        val handler = backdropHandler ?: return
        val decor = window.peekDecorView() ?: return
        if (!decor.isAttachedToWindow || decor.width < 2 || decor.height < 2) return

        val stripH = computeDockWindowHeightPx().coerceAtMost(decor.height).coerceAtLeast(1)
        val srcRect = Rect(0, (decor.height - stripH).coerceAtLeast(0), decor.width, decor.height)
        val w = ((decor.width + 3) / 4).coerceAtLeast(1)
        val h = ((stripH + 3) / 4).coerceAtLeast(1)
        val slot = 1 - dockBufferIndex
        val existing = dockBuffers[slot]
        val buffer = if (existing != null && !existing.isRecycled && existing.width == w && existing.height == h) {
            existing
        } else {
            Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
                dockBuffers[slot] = it
                dockImages[slot] = it.asImageBitmap()
            }
        }
        backdropCopyInFlight = true
        lastBackdropCopyAt = SystemClock.uptimeMillis()
        try {
            PixelCopy.request(window, srcRect, buffer, { result ->
                runOnUiThread {
                    backdropCopyInFlight = false
                    if (!isDestroyed && result == PixelCopy.SUCCESS) {
                        dockBufferIndex = slot
                        dockImages[slot]?.let { dockFrame.value = DockBackdropFrame(it) }
                    }
                }
            }, handler)
        } catch (_: Throwable) {
            backdropCopyInFlight = false
        }
    }

    private val backdropFrameCallback: Choreographer.FrameCallback = Choreographer.FrameCallback {
        backdropLoopRunning = false
        val state = dockState.value
        if (isDestroyed || !state.visible || !state.glass) return@FrameCallback
        val now = SystemClock.uptimeMillis()
        if (!backdropCopyInFlight && now - lastBackdropCopyAt >= 24L) {
            requestBackdropCopy()
        }
        if (now < backdropActiveUntil) {
            backdropLoopRunning = true
            Choreographer.getInstance().postFrameCallback(backdropFrameCallback)
        }
    }

    /** 按需唤醒背景采样：静止时完全零轮询，滑动/切换后保持 150~900ms 活跃刷新。 */
    private fun bumpDockBackdrop(activeDurationMs: Long = 0L) {
        if (isDestroyed) return
        val state = dockState.value
        if (!state.visible || !state.glass) return
        val now = SystemClock.uptimeMillis()
        if (activeDurationMs > 0L) {
            val deadline = now + activeDurationMs
            if (deadline > backdropActiveUntil) backdropActiveUntil = deadline
        }
        if (!backdropCopyInFlight && (activeDurationMs == 0L || now - lastBackdropCopyAt >= 24L)) {
            requestBackdropCopy()
        }
        if (!backdropLoopRunning && now < backdropActiveUntil) {
            backdropLoopRunning = true
            Choreographer.getInstance().postFrameCallback(backdropFrameCallback)
        }
    }

    // 在 onCreate() 中调用：
    private fun setupImmersiveAndDock(tabs: List<DockTabSpec>) {
        // 1. 全透明沉浸式底部导航条
        window.statusBarColor = pageColor
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = true
            isAppearanceLightNavigationBars = true
        }

        // 2. 主内容容器：不拦截任何触控，只旁路触发 900ms 采样窗口
        webHost = object : FrameLayout(this) {
            override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
                when (ev.actionMasked) {
                    MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                        bumpDockBackdrop(900L)
                }
                return super.dispatchTouchEvent(ev)
            }
        }.apply {
            setBackgroundColor(pageColor)
            addView(web, FrameLayout.LayoutParams(-1, -1))
        }
        setContentView(webHost)

        // 3. Android 13+ 创建独立底部窄条子窗口
        if (Build.VERSION.SDK_INT >= 33) {
            backdropThread = HandlerThread("dock-backdrop").apply { start() }
            backdropHandler = Handler(backdropThread!!.looper)
            val compose = ComposeView(this).apply {
                isClickable = false
                isFocusable = false
                setContent {
                    LiquidBottomDockOverlay(
                        tabs = tabs,
                        state = dockState.value,
                        frame = dockFrame,
                        backgroundColor = pageColor,
                        onSelect = { tab ->
                            web.evaluateJavascript("window.AppSelectDockTab && window.AppSelectDockTab($tab)", null)
                        },
                    )
                }
            }
            dockWindowRoot = FrameLayout(this).apply {
                visibility = View.GONE
                setViewTreeLifecycleOwner(this@MainActivity)
                setViewTreeViewModelStoreOwner(this@MainActivity)
                setViewTreeSavedStateRegistryOwner(this@MainActivity)
                addView(compose, FrameLayout.LayoutParams(-1, -1))
            }
            dockWindowParams = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                computeDockWindowHeightPx(),
                WindowManager.LayoutParams.TYPE_APPLICATION_PANEL,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                fitInsetsTypes = 0
            }
        }

        // 4. 监听安全区：底部不给 webHost 留硬 padding，改为同步 CSS --safe-bottom 让内容延伸到底部
        ViewCompat.setOnApplyWindowInsetsListener(webHost) { _, insets ->
            systemInsets = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
            )
            dockState.value = dockState.value.copy(bottomInset = systemInsets.bottom)
            webHost.setPadding(systemInsets.left, systemInsets.top, systemInsets.right, 0)
            syncSafeAreaCss()
            updateDockWindowLayout()
            insets
        }
        ViewCompat.requestApplyInsets(webHost)
    }

    private fun syncSafeAreaCss() {
        if (isDestroyed || !::web.isInitialized) return
        val density = resources.displayMetrics.density
        val bottomDp = systemInsets.bottom / density
        web.evaluateJavascript(
            "document.documentElement.style.setProperty('--safe-bottom','${bottomDp}px');",
            null,
        )
    }

    private fun applyDockWindowState(root: FrameLayout, params: WindowManager.LayoutParams) {
        val visible = dockState.value.visible
        root.visibility = if (visible) View.VISIBLE else View.GONE
        params.height = computeDockWindowHeightPx()
        params.flags = if (visible) {
            params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        } else {
            params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }
    }

    private fun attachDockWindow() {
        if (Build.VERSION.SDK_INT < 33 || dockWindowAttached || isDestroyed) return
        val root = dockWindowRoot ?: return
        val params = dockWindowParams ?: return
        val token = window.decorView.windowToken ?: return
        params.token = token
        if (preferredModeId != 0) params.preferredDisplayModeId = preferredModeId
        if (preferredModeRefreshRate > 0f) params.preferredRefreshRate = preferredModeRefreshRate
        applyDockWindowState(root, params)
        windowManager.addView(root, params)
        dockWindowAttached = true
        bumpDockBackdrop(250L)
    }

    private fun updateDockWindowLayout() {
        if (!dockWindowAttached || isDestroyed) return
        val root = dockWindowRoot ?: return
        val params = dockWindowParams ?: return
        applyDockWindowState(root, params)
        windowManager.updateViewLayout(root, params)
    }

    private fun detachDockWindow() {
        if (backdropLoopRunning) {
            backdropLoopRunning = false
            Choreographer.getInstance().removeFrameCallback(backdropFrameCallback)
        }
        if (dockWindowAttached) {
            dockWindowAttached = false
            dockWindowRoot?.let { root -> runCatching { windowManager.removeViewImmediate(root) } }
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        // 主窗口与 Dock 子窗口同步锁定最高刷新率（120Hz）
        if (Build.VERSION.SDK_INT >= 30) {
            val curDisplay = display ?: return
            val bestMode = curDisplay.supportedModes
                ?.filter { it.physicalWidth == curDisplay.mode.physicalWidth && it.physicalHeight == curDisplay.mode.physicalHeight }
                ?.maxByOrNull { it.refreshRate }
            if (bestMode != null) {
                preferredModeId = bestMode.modeId
                preferredModeRefreshRate = bestMode.refreshRate
                window.attributes = window.attributes.apply {
                    preferredDisplayModeId = preferredModeId
                    preferredRefreshRate = preferredModeRefreshRate
                }
            }
        }
        attachDockWindow()
    }

    override fun onDetachedFromWindow() {
        detachDockWindow()
        super.onDetachedFromWindow()
    }

    override fun onDestroy() {
        detachDockWindow()
        dockFrame.value = null
        for (i in dockBuffers.indices) {
            dockBuffers[i] = null
            dockImages[i] = null
        }
        backdropThread?.quitSafely()
        backdropThread = null
        backdropHandler = null
        super.onDestroy()
    }
}
```

---

## 2. WebView JS 桥接与 CSS 配合

### Kotlin `@JavascriptInterface` 方法
```kotlin
@JavascriptInterface
fun supportsNativeDock() = Build.VERSION.SDK_INT >= 33

@JavascriptInterface
fun updateNativeDock(tab: Int, visible: Boolean, glass: Boolean, motion: Boolean) {
    if (!supportsNativeDock() || tab !in 0 until tabsCount) return
    runOnUiThread {
        if (!isDestroyed) {
            val initialCapture = visible && glass && (!dockState.value.visible || !dockState.value.glass)
            dockState.value = dockState.value.copy(tab = tab, visible = visible, glass = glass, motion = motion)
            updateDockWindowLayout()
            if (initialCapture) bumpDockBackdrop(250L)
        }
    }
}

@JavascriptInterface
fun notifyDockBackdropDirty() {
    if (!supportsNativeDock()) return
    runOnUiThread { bumpDockBackdrop(150L) }
}
```

### WebView 侧 JS（接管原生底栏 & 节流通知重绘）
```js
(() => {
  'use strict';
  const bridge = window.AppNative; // 替换为你的 JavascriptInterface 名称
  if (!bridge?.supportsNativeDock?.()) return;

  const root = document.documentElement;
  const nav = document.getElementById('navigation');
  const buttons = [...nav.querySelectorAll('[data-tab]')];
  const sheet = document.getElementById('sheet');
  const content = document.getElementById('content');
  const tablet = matchMedia('(min-width: 720px) and (min-height: 540px)');
  const reducedMotion = matchMedia('(prefers-reduced-motion: reduce)');
  let selected = 0;
  let scrollTimer = 0;

  const markBackdrop = () => bridge.notifyDockBackdropDirty?.();
  const markScrollBackdrop = () => {
    if (scrollTimer) return;
    scrollTimer = window.setTimeout(() => { scrollTimer = 0; markBackdrop(); }, 100);
  };

  function syncDock() {
    const phone = !tablet.matches;
    root.classList.toggle('native-dock', phone);
    bridge.updateNativeDock(
      selected,
      phone && (!sheet || sheet.hidden),
      !root.classList.contains('reduce-glass'),
      !reducedMotion.matches && !root.classList.contains('no-motion'),
    );
    if (phone && (!sheet || sheet.hidden)) markBackdrop();
  }

  window.AppDock = { select(index) { selected = Math.max(0, Math.min(buttons.length - 1, index)); syncDock(); } };
  window.AppSelectDockTab = index => buttons[index]?.click();

  tablet.addEventListener('change', syncDock);
  reducedMotion.addEventListener('change', syncDock);
  document.addEventListener('scroll', markScrollBackdrop, { capture: true, passive: true });
  document.addEventListener('load', e => { if (e.target instanceof HTMLImageElement) markBackdrop(); }, true);

  const observer = new MutationObserver(syncDock);
  if (sheet) observer.observe(sheet, { attributes: true, attributeFilter: ['hidden'] });
  observer.observe(root, { attributes: true, attributeFilter: ['class'] });
  if (content) new MutationObserver(markBackdrop).observe(content, { childList: true, subtree: false });
  syncDock();
})();
```

### WebView 侧 CSS（隐藏回退底栏 + 列表底部预留滚动安全区）
```css
/* 原生底栏激活时彻底隐藏 WebView 回退导航与 CSS 底部遮罩 */
.native-dock #navigation,
.native-dock .bottom-edge-blur {
  display: none !important;
  visibility: hidden !important;
  pointer-events: none !important;
}

/* 滚动容器底部留白，使最后一行内容能滑到悬浮胶囊上方 */
#content,
.scroll-container {
  padding-bottom: calc(104px + var(--safe-bottom, 0px));
}
```
