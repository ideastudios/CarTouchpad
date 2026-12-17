<div align="center">

# 车屏触控 (Car Touchpad)

**将你的安卓手机变成车机投屏的高精度触控板、陀螺仪飞鼠、同屏直控器与无线输入键盘 —— 无需 Root、无需 ADB、无需额外硬件。**

[![Android](https://img.shields.io/badge/Android-11%2B%20(API%2030%2B)-3DDC84?logo=android&logoColor=white)](https://developer.android.com)
[![Kotlin](https://img.shields.io/badge/Kotlin-1.9%2B-7F52FF?logo=kotlin&logoColor=white)](https://kotlinlang.org)
[![No Root](https://img.shields.io/badge/Root-无需%20Root-brightgreen)](#工作原理与隐私说明)
[![Version](https://img.shields.io/badge/Version-2.0.0-blue)](#)

简体中文 | [English](README_en.md)

<br/>

<img src="docs/images/hero_demo.svg" alt="车屏触控交互动效演示" width="100%" />

</div>

---

## 为什么做「车屏触控」？

很多车机中控屏距离驾驶员或副驾较远、仰角别扭，直接伸手戳屏非常累；而在车机屏幕上打字搜导航更是折磨。

**车屏触控（Car Touchpad）** 基于安卓原生无障碍服务（Accessibility API），将你的手机变成符合人体工学的低延迟车机遥控器，全面适配 **小米 CarWith、OPPO Car+、vivo Jovi InCar、荣耀车联、三星车联、百度 CarLife** 等主流车机投屏方案。

---

## 真机实拍截图

<div align="center">
<table>
  <tr>
    <td align="center"><img src="docs/images/screen_touchpad.png" alt="OLED 触控板" width="210" /></td>
    <td align="center"><img src="docs/images/screen_air_mouse.png" alt="陀螺仪飞鼠" width="210" /></td>
    <td align="center"><img src="docs/images/screen_mirror.png" alt="同屏直控" width="210" /></td>
    <td align="center"><img src="docs/images/screen_settings.png" alt="设置与多品牌车联识别" width="210" /></td>
  </tr>
  <tr>
    <td align="center"><b>OLED 触控板</b></td>
    <td align="center"><b>陀螺仪飞鼠</b></td>
    <td align="center"><b>同屏直控（车机实景）</b></td>
    <td align="center"><b>设置与车联诊断</b></td>
  </tr>
</table>
</div>

---

## 核心特性

<div align="center">
  <img src="docs/images/modes_showcase.svg" alt="车屏触控三大核心模式" width="100%" />
</div>

### 1. 类 Mac 高精度触控板
- **硬件自适应指针加速**：将手机滑动像素自动换算为真实物理毫米（不受手机分辨率与 DPI 差异影响），并自适应任意车机分辨率（`1920×1080`、`1280×720`、带鱼屏等）——慢速微调指哪打哪，快速轻扫横跨全屏。
- **完整多指手势**：单指移动光标、轻点点击、双指连续拖拽/滚动（支持自然滚动开关）、双指捏合缩放（地图缩放丝滑跟手）。
- **OLED 夜间纯黑模式**：深色主题采用纯黑 OLED 触控区搭配极简点阵纹理，夜间行车不反光、更省电。

### 2. 陀螺仪体感飞鼠（Air Mouse）
- **任意握持角度重力投影**：融合重力矢量与陀螺仪角速度，无论平放、45° 自然握持还是竖屏握持，左右转动手机都能自然指向。
- **车载防抖与点击稳像**：内置软死区低通滤波过滤路面/发动机震动，手指轻点瞬间自动触发短时稳像窗口，防止按压抖动导致光标偏离目标。
- **按住转动即可拖拽滚动**：飞鼠模式下按住触控板并转动手机，即可直接拖拽地图或滚动列表。

### 3. 同屏直控（Live Mirror）
- **实时画面回传与直接触控**：将车机副屏画面实时同步到手机屏幕上，支持竖屏与沉浸式横屏全屏，直接在画面上点击、长按、拖拽和双指缩放。
- **按需挂载与低内存优化**：未点击同屏时不创建、不渲染同屏视图；切回触控板或退到后台时立即停止截屏并卸载视图；运行期间采用 N-2 帧安全回收与交互自适应帧率（操作期 ~20 FPS，静置后自动降至 ~10 FPS），显著降低显存与 CPU 占用。

### 4. 手机键盘无缝接管车机输入
- **智能自动接管**：当你通过手机端点击车机搜索框时，自动在手机端弹出输入法并收回车机键盘；而在车机屏幕上直接手动点击输入框时则完全不打扰。
- **一键发送与语义触发搜索**：在手机上打完字一键通过原生 `ACTION_SET_TEXT`（失败时自动降级剪贴板粘贴）注入车机输入框，并支持自动触发车机“搜索”按钮或回车确认。

### 5. 多品牌车联与平行视窗（超分子屏）适配
- **自动识别原厂车联**：自动检测并匹配小米、OPPO/一加/真我、vivo/iQOO、荣耀、三星等原厂车联组件，也支持在设置中手动切换方案。
- **超分子屏双光标与坐标路由**：针对小米 CarWith 等支持嵌入式子应用屏的场景（例如 `1920×1080` 主车机屏内嵌 `2916×1800` 微信子屏），自动计算偏移与缩放比例，实现无缝光标同步与精准手势路由。

---

## 支持的车联投屏方案

| 手机品牌 | 车联投屏组件 | 适配情况 |
| :--- | :--- | :--- |
| **小米 / Redmi / POCO** | 小米 CarWith (`com.miui.carlink`) | 自动识别 · 完整支持（含平行视窗/超分子屏） |
| **OPPO / 一加 / 真我** | OPPO Car+ 车联 (`com.oplus.ocar`) | 自动识别 · 完整支持 |
| **vivo / iQOO** | vivo Jovi InCar (`com.vivo.car.networking` / `com.vivo.carlauncher`) | 自动识别 · 完整支持 |
| **荣耀** | 荣耀车联 (`com.hihonor.auto`) | 自动识别 · 完整支持 |
| **三星** | 三星车联 (`com.samsung.android.carlink`) | 自动识别 · 完整支持 |
| **其他安卓机型** | 百度 CarLife / 通用安卓虚拟副屏 | 自动兜底 · 支持通用非默认副屏 |

---

## 手势操作速查

| 模式 | 手势 | 效果 |
| :--- | :--- | :--- |
| **触控板** | 单指滑动 | 移动车机光标（带非线性速度加速） |
| **触控板** | 单指轻点 | 在光标处执行点击 |
| **触控板** | 双指滑动 | 连续拖拽 / 列表滚动（光标锁定） |
| **触控板** | 双指捏合 / 张开 | 连续捏合缩放（光标锁定） |
| **陀螺仪飞鼠** | 转动 / 俯仰手机 | 体感瞄准移动光标 |
| **陀螺仪飞鼠** | 轻点触控区 | 点击目标（带点击瞬间防抖稳像） |
| **陀螺仪飞鼠** | 按住并转动手机 | 连续拖拽 / 滚动页面 |
| **同屏直控** | 轻点 / 长按 | 在对应车机坐标直接点击 / 长按 |
| **同屏直控** | 单指拖动 | 直接连续拖拽 |
| **同屏直控** | 双指操作 | 直接双指平移 / 缩放 |

---

## 快速上手

### 环境要求
- **Android 11（API 30）及以上**（跨屏无障碍手势注入与 `takeScreenshot` 所需最低版本）。
- 手机已连接车机投屏（有线或无线均可，系统存在车机虚拟副屏）。

### 配置步骤
1. **安装 APK** 到手机。
2. **开启无障碍服务**：
   - 打开「车屏触控」→ 点击右上角 **设置** → 点击 **开启无障碍服务**。
   - **Android 13 及以上“受限设置”解锁**：如系统提示“出于安全考虑，此设置目前不可用”，请点击应用内教程中的 **打开应用信息** → 点击右上角 `⋮` 菜单（或页面底部）→ 选择 **允许受限设置** 并验证锁屏密码，随后返回无障碍设置开启 **车屏触控服务**。
3. **后台清理与按需开启说明**：
   - 在多任务页面上滑划掉本应用后，系统会出于安全与省电机制自动关闭无障碍权限，这是正常现象——平时可按需使用，**下次使用时再开启即可**。
   - 如希望免去每次重新开启，可在应用信息中将省电策略设为 **无限制**，并在最近任务卡片中锁定本应用，用完直接返回桌面而不划掉卡片。
4. **连接车机即可使用**：
   - 正常连接 CarWith / Car+ / Jovi InCar / CarLife，左上角状态胶囊变为绿色 **已连接**，车机屏幕即出现悬浮光标。

---

## 从源码构建

### 构建环境
- **JDK 17**
- **Android SDK**（`compileSdk 35`，`minSdk 30`）

### 编译命令

```bash
# 克隆仓库
git clone https://github.com/ideastudios/CarTouchpad.git
cd CarTouchpad

# 编译 Debug APK
./gradlew assembleDebug

# 直接安装 Debug APK 到已连接的手机
./gradlew installDebug

# 编译开启混淆与资源压缩的 Release APK
./gradlew assembleRelease
```

> Windows PowerShell 下请将 `./gradlew` 替换为 `.\gradlew.bat`。

---

## 项目结构

```text
app/src/main/java/com/carassistant/touchpad/
├── MainActivity.kt                     # 主界面：触控板、按需挂载同屏直控、手机输入栏
├── SettingsActivity.kt                 # 设置页：偏好配置、车联方案切换、环境诊断与实时日志
├── CarTouchpadAccessibilityService.kt  # 核心无障碍服务：紧凑光标窗口、跨屏手势注入、同屏截屏流
├── TouchpadView.kt                     # 多指手势状态机与物理毫米自适应指针加速
├── MirrorControlView.kt                # 同屏画面渲染器（N-2 帧安全回收）与直控坐标映射
├── AirMouseController.kt               # 陀螺仪 + 重力投影体感飞鼠控制器
├── CursorOverlayView.kt                # 悬浮光标自定义 View（多状态配色与点击脉冲动效）
├── DisplayHelper.kt                    # 多层级车机副屏发现与子应用屏匹配
├── CarVendorProfile.kt                 # 多品牌车联配置档案（小米/OPPO/vivo/荣耀/三星）
├── DeviceCompatibilityChecker.kt       # 运行环境与原厂车联组件就绪状态检测
├── AppPreferences.kt                   # SharedPreferences 配置封装与主题切换
├── TouchpadLogger.kt                   # 轻量级内存环形诊断日志
└── CarTouchpadApp.kt                   # Application 入口
```

---

## 工作原理与隐私说明

```mermaid
flowchart LR
    subgraph Phone["手机主屏 (Display #0)"]
        TP["TouchpadView<br/>多指手势与速度加速"]
        AM["AirMouseController<br/>陀螺仪 + 重力投影"]
        MV["MirrorControlView<br/>按需挂载 · N-2 帧回收"]
        IME["手机键盘输入栏"]
    end

    subgraph Service["CarTouchpadAccessibilityService"]
        CUR["紧凑型悬浮光标<br/>(77×77 px · 60Hz 节流)"]
        INJ["跨屏手势注入<br/>(dispatchGesture)"]
        CAP["自适应截屏流<br/>(10–20 FPS)"]
        TXT["ACTION_SET_TEXT<br/>输入框接管"]
    end

    subgraph Car["车机投屏虚拟副屏"]
        D1["车机主副屏<br/>(如 1920×1080)"]
        D2["平行视窗/超分子屏<br/>(如 2916×1800)"]
    end

    TP & AM --> CUR
    TP & AM & MV --> INJ
    IME --> TXT
    CUR & INJ & TXT --> D1 & D2
    D1 -. "仅同屏模式开启" .-> CAP --> MV
```

本应用申请无障碍服务（`AccessibilityService`）**仅用于以下本地交互功能**：
- 在车机虚拟副屏上绘制紧凑型悬浮光标（`TYPE_ACCESSIBILITY_OVERLAY`）；
- 向车机副屏注入跨屏触控手势（`dispatchGesture`）；
- **仅在用户主动打开“同屏直控”页面时**，抓取车机副屏画面（`takeScreenshot`）；
- 在手机端点击车机输入框后，自动识别副屏输入框并弹出手机键盘。

**极简联网权限**：本应用仅在用户于设置页**手动点击「检查更新」时**访问 GitHub Releases API；不做后台静默联网、不收集任何用户数据、不上传日志、无任何第三方统计 SDK，所有核心触控与同屏处理 100% 在手机本地完成。

---

## 安全提示

> **请务必注意行车安全！** 本应用仅建议由**副驾/乘客**使用，或在**车辆安全驻车**时操作，切勿在驾驶过程中低头操作手机。

---

## 开源协议

本项目准备开源发布，推送至 GitHub 前建议补充对应协议文件（如 [MIT License](LICENSE) 或 [Apache-2.0 License](LICENSE)）。
