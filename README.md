# ExDP WorkStation

**Android External Display WorkStation** — by `pku.axtonji`

[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)
[![Package](https://img.shields.io/badge/Package-pku.axtonji.exdp.workstation-1E3A8A.svg)](#)
[![Android](https://img.shields.io/badge/Android-8.0%2B%20(API%2026%2B)-3DDC84.svg)](https://developer.android.com/)
[![Compatibility](https://img.shields.io/badge/Modes-Root%20%7C%20Shizuku%20ADB%20%7C%20ADB%20%7C%20Accessibility-6750A4.svg)](#权限兼容矩阵)
[![Version](https://img.shields.io/badge/Version-v1.4.9-orange.svg)](https://github.com/AxtonJi/ExDP-WorkStation/releases/latest)

**ExDP WorkStation（Android External Display WorkStation）** 是由 `pku.axtonji` 维护的 Android 外接显示器、桌面模式（Desktop Mode）与 AR 眼镜一体化工作站控制端（包名：`pku.axtonji.exdp.workstation`）。它将**多屏显示参数管理**、**笔记本级多指触控板**、**陀螺仪空鼠遥控**、**60fps 实时直触透传**以及**手机原生键盘中继**整合在同一个 Material Design 3 界面中，并完整支持从 **Root** 向下兼容至 **Shizuku（ADB）**、**直连 ADB 授权**与**纯无障碍模式**。

---

## 桌面模式实拍预览

> 以下画面均通过 **ExDP WorkStation** 驱动小米 14 外接 4K 显示器桌面模式并由内置「截外接屏」直接捕获。搭配同作者开源的 **[ExTerm WorkStation](https://github.com/AxtonJi/ExTerm-WorkStation)**（Win11 风格多窗口终端 / 原生 Ubuntu 24.04 / Claude Code / 内置 CC Switch），一根 USB-C 线即可把 Android 手机变成完整的 Linux + AI 桌面电脑！

### 4K 外接屏多窗口工作站：双开终端运行 Claude Code 与 Chrome 同屏协作

![ExDP WorkStation 4K 桌面模式多窗口实拍](./docs/screenshots/desktop-multiwindow.png)

### 4K 外接屏多任务生产力：多环境终端 + AI 线路管理 + 浏览器同屏联动

![ExDP WorkStation 4K 桌面模式多环境实拍](./docs/screenshots/desktop-ccswitch.png)

---

## 核心特性

### 1. 多屏工作站管理
- **全参数调节**：按显示器独立配置分辨率、整体缩放比例、DPI 显示密度（内置 160 / 240 / 280 / 320 标准桌面 DPI 快捷档位）、刷新率模式（FPS）与屏幕旋转，并支持一键还原默认配置。
- **内置桌面窗口修复与原生系统鼠标指针（无需 LSPosed）**：
  - **内核级虚拟 USB HID 鼠标（真正原生系统指针）**：在 Root / Shizuku 具备 `/dev/uhid` 权限时，自动注册虚拟 USB HID 鼠标并绑定至外接显示器，直接驱动 Android 原生 `PointerController` 渲染系统指针 —— 悬浮文本自动变 `I` 形指针、悬浮链接变手型、悬浮窗口边缘变缩放双箭头，同时自动隐藏自绘叠加光标（免 Root 兜底模式下自动使用全新黑底白边桌面细箭头）。
  - **外接屏断连四重自动拔除保护**：外接显示器拔出、退出触控板或应用进程被杀时，客户端与特权服务侧守护线程会自动卸载虚拟 HID 键盘与鼠标并清理端口绑定，绝不残留手机端光标或挡住手机软键盘。
  - **按应用桌面窗口修复**：通过 Android 原生 `platform_compat` 框架一键按应用配置跨屏切换自动重启防 DPI 错乱（推荐 WPS / Bilibili）、标题栏兼容边界、解除竖屏锁定与强制允许自由缩放。
- **桌面模式增强**：集中管理强制外屏桌面模式、自由窗口（Freeform）、应用强制可缩放、解除投屏黑屏保护、禁用 USB 自动音频路由与内容帧率匹配策略。
- **外屏应用启动与任务切换**：直接在外接屏幕启动任意应用，或在触控板内通过底部弹窗查看并切换当前外屏正在运行的任务。
- **托管虚拟屏与实体外设绑定**：支持在旧版 Android 上创建托管虚拟屏，并可将外接实体键盘/鼠标绑定路由至指定屏幕。

### 2. 三合一外屏控制端（触控板 / 空鼠 / 直触）
- **多指精密触控板（默认横屏）**：
  - 内置自适应指针加速曲线（慢移精准微调、快划一挥跨屏），支持自由切换线性灵敏度。
  - **纯净全屏触控板模式**：隐藏所有按钮与系统栏、拦截返回手势，整块手机屏幕化为无干扰实体触控板，**仅按音量键退出**。
- **陀螺仪空鼠（默认竖屏）**：
  - 结合角速度积分与防抖滤波，晃动手机即可隔空指向光标；支持音量键作为实体左键/返回，并支持 OLED 暗屏与硬件息屏遥控。
- **所见即所点直触（默认横屏全屏）**：
  - 将外接屏幕画面以 1:1 比例实时渲染至手机画布，手指点击与多指操作直接映射到外屏对应坐标，左上角提供可自由拖动的半透明悬浮工具点。
- **内核级 MD3 物理键盘与外屏快捷工具**：
  - 随时在触控板内呼出 Material Design 3 全尺寸实体键位面板，通过 `/dev/uhid` 虚拟 USB HID 键盘驱动外接屏原生外设输入法候选栏（支持 `Shift` 中英切换、`Ctrl+Space` 切输入法与全套功能/方向键），并支持免 Root 回退。
  - 触控板工具栏内置一键「截外接屏」（原生 `screencap` 直出 4K 外接屏无损截图至相册）与「状态栏」快捷展开，并在保护触控板防误触退出的同时保留外接屏状态栏正常下拉。

---

## 手势与快捷键速查

### 触控板模式（含纯净全屏触控板）

| 手势 / 按键 | 触发功能 |
| --- | --- |
| 单指移动 | 移动外屏光标（支持自适应指针加速） |
| 单指轻点 | 鼠标左键点击 |
| 单指按住约 0.32s（震动提示）+ 滑动 | 进入拖拽模式，平滑拖移窗口 / 选中文本 |
| 单指按住约 0.32s（震动提示）后原地松手 | 保留完整原生**长按**手势 |
| 双指滑动 | 平滑滚轮滚动（支持自然滚动开关） |
| 双指轻点 | 鼠标右键（纯无障碍模式自动回退为长按） |
| 双指捏合 / 张开 | 以当前光标为中心缩放网页、地图与图片 |
| 三指左滑 | 外屏返回（Back） |
| 三指张开 | 回到外屏桌面（Home） |
| 三指从底部向上滑 | 打开手机控制端虚拟键盘中继 |
| 音量上 / 下键（纯净全屏模式下） | 退出纯净全屏触控板 |

### 陀螺仪空鼠模式

| 操作 / 按键 | 触发功能 |
| --- | --- |
| 晃动手机 | 隔空移动光标（支持一键归中） |
| 轻点画布 / 音量上键 | 鼠标左键点击 |
| 按住画布并移动 | 拖拽 |
| 双指轻点 | 鼠标右键 |
| 音量下键 | 外屏返回 |
| 硬件息屏空鼠下双击音量下 / 电源键 | 唤醒手机屏幕 |

---

## 权限兼容矩阵

ExDP WorkStation 采用**四级向下兼容架构**，自动检测当前设备可用权限并无缝切换底层驱动，无 Root 设备也能开箱即用：

| 功能模块 | Root + Shizuku (UID 0) | Shizuku ADB (UID 2000) | 直连 ADB (`WRITE_SECURE_SETTINGS`) | 纯无障碍模式 (免 Root / 免 ADB) |
| --- | :---: | :---: | :---: | :---: |
| 触控板移动 / 点击 / 拖拽 / 长按 | 底层注入 | 底层注入 | 无障碍手势 | 无障碍手势 |
| 双指滚动 / 双指捏合缩放 | 原生滚轮与多点触控 | 原生滚轮与多点触控 | 无障碍手势模拟 | 无障碍手势模拟 |
| 三指导航（返回 / 主页 / 多任务） | 底层按键注入 | 底层按键注入 | 无障碍全局导航 | 无障碍全局导航 |
| 陀螺仪空鼠 + 音量键点击/返回 | 完整支持 | 完整支持 | 完整支持 | 完整支持 |
| 纯净全屏触控板（音量键退出） | 完整支持 | 完整支持 | 完整支持 | 完整支持 |
| 手机键盘中继（文本输入 / 复制粘贴 / 退格 / 回车） | 全按键 + 剪贴板注入 | 全按键 + 剪贴板注入 | 无障碍输入 + 剪贴板回退 | 无障碍输入 + 剪贴板回退 |
| 直触 1:1 坐标触控 | 底层多点触控 | 底层多点触控 | 无障碍多指回放 | 无障碍多指回放 |
| 直触 60fps 外屏实时画面预览 | 完整支持 | 视系统 ROM 权限而定 | 盲触模式 | 盲触模式 |
| 桌面模式 / 自由窗口 / USB 音频 / 帧率系统开关 | 完整支持 | 完整支持 | 完整支持 | 需 ADB 或 Shizuku |
| 修改外屏 DPI / 分辨率 / 刷新率 / 旋转 | 完整支持 | 完整支持 | 需 Shizuku | 需 Shizuku |
| 外接实体键鼠按屏绑定 | 完整支持 | 完整支持 | 需 Shizuku | 需 Shizuku |
| OLED 暗屏省电 | 完整支持 | 完整支持 | 完整支持 | 完整支持 |
| 硬件息屏 + 息屏物理音量键遥控 | 完整支持 | 硬件息屏视 ROM 而定，自动回退暗屏 | 自动回退暗屏 | 自动回退暗屏 |

> **说明**：纯无障碍模式基于 Android 11+（API 30+）的 `AccessibilityService` 多屏 `GestureDescription` 与 `TYPE_ACCESSIBILITY_OVERLAY` 运行，无需授予「悬浮窗」权限即可在外接屏绘制光标与操控。

---

## 快速开始

### 方案一：纯无障碍模式（最简单，免电脑、免 Root）
1. 安装 `ExDP WorkStation` APK 并打开应用。
2. 在首页点击**无障碍服务 -> 开启**，在系统无障碍列表中启用 **ExDP WorkStation**。
3. 接入 USB-C 外接显示器（DP Alt Mode）、AR 眼镜或开启系统无线投屏。
4. 点击首页的**触控板**或**空鼠**即可直接操控外接屏幕。

### 方案二：直连 ADB 授权模式（免 Root、免常驻 Shizuku）
在电脑连接手机后执行一条 ADB 命令，即可解锁所有桌面模式与系统级显示开关，同时免去手动开启无障碍：

```bash
adb shell pm grant pku.axtonji.exdp.workstation android.permission.WRITE_SECURE_SETTINGS
```

如需同时通过 ADB 直接启用无障碍服务，可选执行：

```bash
adb shell settings put secure enabled_accessibility_services "$(adb shell settings get secure enabled_accessibility_services):pku.axtonji.exdp.workstation/pku.axtonji.exdp.workstation.TouchpadAccessibilityService"
adb shell settings put secure accessibility_enabled 1
```

### 方案三：Shizuku 模式（无线调试 ADB 或 Root，推荐完整体验）
1. 安装并启动 Shizuku（支持免 Root 无线调试 `UID 2000`，或 Magisk / KernelSU Root `UID 0`）。
2. 在 ExDP WorkStation 首页点击 **Shizuku 权限 -> 授权**。
3. 建议同时开启无障碍服务，以确保光标在系统设置、授权弹窗等受保护界面上方依然常显。

### 4K 外接显示器 DPI 建议
部分 Android 桌面模式设备在接入 27 寸 4K（`3840×2160`）显示器时，系统默认按物理 EDID 分配非标准密度（如 `223 dpi`），可能导致部分桌面移植应用（如 Qt 引擎或手机版应用）缩放异常。可在 **ExDP WorkStation -> 外屏详情 -> DPI** 中调整为标准倍率：
- **`240 dpi`**（等效 2K `2560×1440 dp`，150% 缩放，兼顾视野与清晰度）
- **`320 dpi`**（等效 1080p `1920×1080 dp`，200% 标准 `xhdpi` 整数倍缩放）

修改 DPI 后建议重启对应外屏应用以应用新密度。

---

## 从源码构建

### 环境要求
- JDK 17 或 JDK 21
- Android SDK（`compileSdk 36`，Build-Tools 35+）

### 构建步骤
```bash
# 克隆或进入项目目录后构建 Release APK
./gradlew assembleRelease

# 构建产物位于：
# app/build/outputs/apk/release/app-release.apk
```

---

## 开源协议与合规说明

本项目严格遵循 **[GNU General Public License v3.0 (GPL-3.0)](LICENSE)** 强传染性开源协议发布：
- 任何个人、团队或商业机构在修改并对外分发本项目或衍生作品时，**必须完整保留版权与许可声明，并以同等 GPL-3.0 协议开放全部衍生源码**，严禁闭源二次打包或违背 GPL-3.0 条款进行分发。
- 如需企业级定制开发、品牌定制或专属技术支持服务，请联系维护者 `pku.axtonji` 洽谈合作。

详细许可与组件说明请参见 [NOTICE.md](NOTICE.md)。

---

## 致谢 (Acknowledgments)

**ExDP WorkStation（Android External Display WorkStation）** 的诞生离不开以下优秀开源项目的奠基与启发，特此致谢：

- **[android-display-extend](https://github.com/jqssun/android-display-extend)**（by `jqssun`，GPL-3.0）：提供核心多屏显示管理、分辨率/DPI/刷新率/旋转配置、物理输入设备绑定与系统服务调用架构。
- **[GlassPad](https://github.com/joe2643/glasspad)** / **DeskPad**（by `joe2643`，MIT）：提供基于 `libinput` 的自适应指针加速曲线、多指触控手势识别与防误触锁机制参考。
- **[Shizuku](https://github.com/RikkaApps/Shizuku)**（by `RikkaApps`，Apache-2.0）：提供安全可靠的 ADB / Root 跨进程系统服务调用桥梁。
- **[SecondScreen](https://github.com/farmerbb/SecondScreen)**（by Braden Farmer）、**connect-screen**（by Tao Wen）与 **[scrcpy](https://github.com/Genymobile/scrcpy)**（by Genymobile）：为 Android `IWindowManager`、`IDisplayManager` 与 `SurfaceControl` 硬件息屏控制提供了重要技术参考。
