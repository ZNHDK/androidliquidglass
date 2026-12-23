# Android Liquid Glass Dock — Agent Skill

[![License: Apache-2.0](https://img.shields.io/badge/License-Apache--2.0-blue.svg)](./LICENSE)
[![Platform: Android 8.0+ / Full Glass 13+](https://img.shields.io/badge/Android-8.0%2B%20(Full%20Glass%2013%2B)-green.svg)]()

一个可直接交给 AI Agent（**Antigravity / Claude Code / Codex / Cursor** 等）安装并一键复刻的跨平台 Skill，用于在 Android 应用中实现 **iOS / 酷安风格液态玻璃悬浮底栏**（基于 [`Kyant0/AndroidLiquidGlass`](https://github.com/Kyant0/AndroidLiquidGlass) 的 `backdrop:2.0.2` 与 `shapes:1.2.1`）。

A ready-to-use Agent Skill for replicating an iOS / Coolapk-style **Android Liquid Glass floating bottom navigation dock** in both pure **Jetpack Compose** apps and hybrid **WebView / View** Android hosts.

---

## 核心特性 / Features

- **三层光学折射模型**：高透亮 `Capsule` 玻璃底托（`vibrancy + blur(8.dp) + lens(24.dp)`）+ 离屏主题色高亮层（`tabsBackdrop`）+ 动态色散折射选中胶囊（`chromaticAberration = true`）。
- **物理阻尼与追光交互**：位置/速度/按压/XY 缩放解耦弹簧（`DampedDragAnimation`）、速度耦合拉伸形变、AGSL 径向 `BlendMode.Plus` 追光（`InteractiveHighlight`）与 `KEYBOARD_TAP` / `CLOCK_TICK` 原生触感反馈。
- **单遍 AGSL 底部渐进模糊**：配合沉浸式透明导航栏，让列表内容自然延伸至屏幕底端并呈柔和虚化薄雾过渡。
- **双宿主模式 & 120Hz 零拦截透传**：
  - **Mode A（纯 Jetpack Compose）**：直接使用 `LiquidBottomDockScaffold(...)`，零 `PixelCopy` 开销。
  - **Mode B（WebView / 原生 View 混合宿主）**：底部窄条 `TYPE_APPLICATION_PANEL` 子窗口 + 1/4 分辨率双缓冲异步 `PixelCopy` + 900ms 按需唤醒 + 双窗口同锁 120Hz，主页面触控零劫持、静止 0 CPU。
- **完整降级方案**：Android 13+ 开启完整 AGSL 液态玻璃折射，Android 8.0–12 或关闭玻璃/动效开关时自动降级为 `StaticGlassDock` / `StaticDock`。

---

## 快速安装与 Agent 接入 / Quick Install

### 方式一：使用 `skills` CLI 一键安装（推荐）

支持 Antigravity、Claude Code、Codex、Cursor 等主流 Agent：

```bash
npx skills add ZNHDK/androidliquidglass
```

### 方式二：Git 手动安装到全局 Skill 目录

**Windows (PowerShell)**：

```powershell
git clone https://github.com/ZNHDK/androidliquidglass.git "$env:TEMP\androidliquidglass"
New-Item -ItemType Directory -Force "$env:USERPROFILE\.agents\skills" | Out-Null
Copy-Item -Recurse -Force "$env:TEMP\androidliquidglass\skills\android-liquid-glass-dock" "$env:USERPROFILE\.agents\skills\android-liquid-glass-dock"
Remove-Item -Recurse -Force "$env:TEMP\androidliquidglass"
```

> 如使用 Claude Code，可将同一目录联接到 `~/.claude/skills/android-liquid-glass-dock`：
> ```powershell
> New-Item -ItemType Directory -Force "$env:USERPROFILE\.claude\skills" | Out-Null
> New-Item -ItemType Junction -Path "$env:USERPROFILE\.claude\skills\android-liquid-glass-dock" -Target "$env:USERPROFILE\.agents\skills\android-liquid-glass-dock"
> ```

**macOS / Linux**：

```bash
git clone https://github.com/ZNHDK/androidliquidglass.git /tmp/androidliquidglass
mkdir -p ~/.agents/skills
cp -r /tmp/androidliquidglass/skills/android-liquid-glass-dock ~/.agents/skills/
rm -rf /tmp/androidliquidglass
```

### 方式三：安装到单个项目（随仓库共享）

将仓库内的 `skills/android-liquid-glass-dock` 复制到你的 Android 项目根目录下的 `.agents/skills/android-liquid-glass-dock/` 即可自动被 Agent 发现。

---

## 让 Agent 直接使用 / Usage Prompt

安装好 Skill 后，在你的 Android 项目中直接向 Agent 发送类似指令即可：

> 请使用 `android-liquid-glass-dock` skill，把当前项目的底部导航栏复刻成酷安风格的液态玻璃悬浮底栏（纯 Compose / WebView 混合宿主），替换成我自己的 4 个 Tab 图标和主题色，并验证编译通过。

Or paste the repository URL directly even without pre-installing:

> Read `https://github.com/ZNHDK/androidliquidglass/blob/main/skills/android-liquid-glass-dock/SKILL.md` and its `references/` templates, then replicate the liquid glass bottom navigation dock in this Android project.

---

## 仓库结构 / Repository Structure

```text
androidliquidglass/
├── README.md
├── LICENSE
└── skills/
    └── android-liquid-glass-dock/
        ├── SKILL.md                               # Agent 执行规范、参数表、避坑红线与验证清单
        └── references/
            ├── LiquidBottomDock.kt                # Compose 三层光学底栏（支持纯 Compose 与 Overlay 双模式）
            ├── DockInteractions.kt                # 物理阻尼拖拽动画与 AGSL 径向追光
            └── HybridWebViewDockBridge.md         # WebView / View 子窗口、1/4x PixelCopy 与 120Hz 桥接模板
```

| 文件 | 说明 |
| --- | --- |
| [`SKILL.md`](./skills/android-liquid-glass-dock/SKILL.md) | 完整的复刻流程、Gradle 依赖（`backdrop:2.0.2` / `shapes:1.2.1`）、光学参数与 6 条避坑红线 |
| [`LiquidBottomDock.kt`](./skills/android-liquid-glass-dock/references/LiquidBottomDock.kt) | 参数化即用组件（`LiquidBottomDockScaffold` & `LiquidBottomDockOverlay`） |
| [`DockInteractions.kt`](./skills/android-liquid-glass-dock/references/DockInteractions.kt) | `inspectDragGestures`、`DampedDragAnimation`、`InteractiveHighlight` |
| [`HybridWebViewDockBridge.md`](./skills/android-liquid-glass-dock/references/HybridWebViewDockBridge.md) | 混合宿主 `MainActivity` + JS 桥接 + CSS 隐藏回退底栏完整样板代码 |

---

## 致谢与协议 / Acknowledgements & License

- 光学玻璃渲染与物理手势设计基于 [`Kyant0/AndroidLiquidGlass`](https://github.com/Kyant0/AndroidLiquidGlass)（Apache-2.0 License）。
- 本仓库采用 **Apache-2.0** 协议开源，详见 [`LICENSE`](./LICENSE)。
