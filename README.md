<div align="center">

# Car Touchpad

**Turn your Android phone into a precision touchpad, gyroscope air mouse, live mirror controller, and wireless keyboard for your car projection display — no root, no ADB, no extra hardware.**

[![Android](https://img.shields.io/badge/Android-11%2B%20(API%2030%2B)-3DDC84?logo=android&logoColor=white)](https://developer.android.com)
[![Kotlin](https://img.shields.io/badge/Kotlin-1.9%2B-7F52FF?logo=kotlin&logoColor=white)](https://kotlinlang.org)
[![No Root](https://img.shields.io/badge/Root-Not%20Required-brightgreen)](#how-it-works--privacy)
[![Version](https://img.shields.io/badge/Version-2.0.0-blue)](#)

English | [简体中文](README_zh.md)

<br/>

<img src="docs/images/hero_demo.svg" alt="Car Touchpad Animated Demo" width="100%" />

</div>

---

## Why Car Touchpad?

Many in-car screens are mounted far from the driver/passenger seat, have awkward viewing angles, or lack comfortable touch ergonomics — and typing destinations on a car screen is painfully slow.

**Car Touchpad** turns your phone into an ergonomic, low-latency remote controller for Android car projection displays (such as **Xiaomi CarWith**, **OPPO Car+**, **vivo Jovi InCar**, **Honor Auto**, **Samsung CarLink**, and **Baidu CarLife**), powered purely by native Android Accessibility APIs.

---

## Screenshots

<div align="center">
<table>
  <tr>
    <td align="center"><img src="docs/images/screen_touchpad.png" alt="Precision Touchpad" width="210" /></td>
    <td align="center"><img src="docs/images/screen_air_mouse.png" alt="Gyroscope Air Mouse" width="210" /></td>
    <td align="center"><img src="docs/images/screen_mirror.png" alt="Live Car Screen Mirroring" width="210" /></td>
    <td align="center"><img src="docs/images/screen_settings.png" alt="Settings & OEM Detection" width="210" /></td>
  </tr>
  <tr>
    <td align="center"><b>OLED Touchpad</b></td>
    <td align="center"><b>Gyro Air Mouse</b></td>
    <td align="center"><b>Live Mirror Control</b></td>
    <td align="center"><b>Settings &amp; Multi-OEM</b></td>
  </tr>
</table>
</div>

---

## Key Features

<div align="center">
  <img src="docs/images/modes_showcase.svg" alt="Car Touchpad 3 Core Modes" width="100%" />
</div>

### 1. Mac-Style Precision Touchpad
- **Hardware-Adaptive Pointer Acceleration**: Converts touch deltas into physical millimeters (DPI-independent) and scales smoothly to any car screen resolution (`1920×1080`, `1280×720`, ultra-wide, etc.) — pinpoint precision at slow speeds, effortless full-screen traversal on brisk flicks.
- **Full Multi-Touch Gestures**: Single-finger move, tap to click, two-finger continuous drag/scroll (with optional natural scroll), and two-finger pinch-to-zoom for maps.
- **OLED Dark Mode**: Pure-black OLED-friendly touchpad surface with subtle dot-matrix texture to minimize glare and save battery during night drives.

### 2. Gyroscope Air Mouse ("飞鼠")
- **Any-Angle Gravity-Projected Yaw**: Point and aim naturally regardless of whether you hold your phone flat, at 45°, or upright.
- **In-Car Vibration Filtering & Tap Stabilization**: Soft-knee deadzone filters out road/engine vibration, while a brief tap-jolt freeze window prevents thumb impact from knocking the cursor off target.
- **Hold & Tilt to Drag/Scroll**: Press and hold on the touchpad, then tilt your phone to smoothly scroll lists or pan maps.

### 3. Live Mirror & Direct Touch Control
- **Real-Time Car Screen Mirroring**: Stream the car projection display directly to your phone screen (supports both portrait and immersive edge-to-edge landscape mode) and tap, drag, or two-finger pinch directly on the mirrored UI.
- **On-Demand & Low-Memory Rendering**: The mirror surface is dynamically mounted only when entering Mirror mode and completely detached upon returning to Touchpad mode; N-2 deferred `HardwareBitmap` recycling and adaptive FPS (~20 FPS active / ~10 FPS idle) keep GPU memory and CPU usage minimal.

### 4. Seamless Phone Keyboard Input
- **Smart Auto-Takeover**: When you tap a search box on the car screen from your phone, Car Touchpad automatically pops up your phone's keyboard and dismisses the car-side IME. Native taps directly on the car screen remain untouched.
- **One-Tap Send & Search**: Type comfortably on your phone and inject text directly into the car input box via native `ACTION_SET_TEXT` (with clipboard-paste fallback), plus semantic search-button triggering.

### 5. Multi-OEM & Parallel-Window Support
- **Automatic OEM Detection**: Automatically detects and adapts to Xiaomi, OPPO/OnePlus/realme, vivo/iQOO, Honor, Samsung, and generic car projection displays, with manual profile override in Settings.
- **Super-Resolution Child Display Routing**: Correctly maps both cursor overlays and touch coordinates across embedded/parallel-window child displays (e.g., Xiaomi CarWith hosting a `2916×1800` WeChat child display inside a `1920×1080` car screen).

---

## Supported Car Projection Systems

| OEM / Brand | Car Projection Platform | Detection & Support |
| :--- | :--- | :--- |
| **Xiaomi / Redmi / POCO** | Xiaomi CarWith (`com.miui.carlink`) | Auto-detect · Full support (incl. parallel-window child displays) |
| **OPPO / OnePlus / realme** | OPPO Car+ (`com.oplus.ocar`) | Auto-detect · Full support |
| **vivo / iQOO** | vivo Jovi InCar (`com.vivo.car.networking` / `com.vivo.carlauncher`) | Auto-detect · Full support |
| **Honor** | Honor Auto (`com.hihonor.auto`) | Auto-detect · Full support |
| **Samsung** | Samsung CarLink (`com.samsung.android.carlink`) | Auto-detect · Full support |
| **Other Android Devices** | Baidu CarLife / Generic Android Virtual Displays | Auto fallback · Generic secondary display support |

---

## Gesture Reference

| Mode | Gesture | Action |
| :--- | :--- | :--- |
| **Touchpad** | 1-finger move | Move car cursor (with pointer acceleration) |
| **Touchpad** | 1-finger tap | Click at cursor position |
| **Touchpad** | 2-finger drag | Continuous drag / scroll (cursor locked) |
| **Touchpad** | 2-finger pinch | Continuous pinch-to-zoom (cursor locked) |
| **Air Mouse** | Tilt / turn phone | Aim cursor via gyroscope |
| **Air Mouse** | Tap screen | Click at cursor (with tap-jolt stabilization) |
| **Air Mouse** | Hold & tilt phone | Continuous drag / scroll |
| **Mirror** | Tap / Long-press | Direct tap / long-press at touched coordinate |
| **Mirror** | 1-finger drag | Direct continuous drag |
| **Mirror** | 2-finger gesture | Direct two-finger pan / pinch zoom |

---

## Quick Start

### Requirements
- **Android 11 (API 30) or higher** (required for cross-display Accessibility gesture injection and `takeScreenshot`).
- An active car projection connection (wired or wireless) that creates a secondary virtual display on your phone.

### Setup Steps
1. **Install the APK** on your phone.
2. **Enable Accessibility Service**:
   - Open **Car Touchpad** → tap the **Settings** icon (top-right) → tap **Open Accessibility**.
   - **Android 13+ Restricted Settings**: If Android blocks enabling the service with *"Restricted setting"*, tap **Open App Info** in the in-app guide → tap the top-right `⋮` menu (or scroll to the bottom) → select **Allow restricted settings**, then return to Accessibility settings and enable **Car Touchpad Service**.
3. **Background Kill & On-Demand Usage**:
   - Swiping Car Touchpad away from Recents causes Android/OEM systems to automatically turn off its Accessibility Service for security and battery saving. This is expected — simply **re-enable it whenever you need to use it**.
   - If you prefer not to re-enable it each time, set Battery Usage to **Unrestricted** in App Info, lock Car Touchpad in Recents, and return to the Home screen instead of swiping it away.
4. **Connect to Your Car**:
   - Connect CarWith / Car+ / Jovi InCar / CarLife as usual. The top-left status pill turns green (**Connected**) and the floating cursor appears on the car screen.

---

## Building from Source

### Prerequisites
- **JDK 17**
- **Android SDK** (`compileSdk 35`, `minSdk 30`)

### Build Commands

```bash
# Clone the repository
git clone https://github.com/ideastudios/CarTouchpad.git
cd CarTouchpad

# Build Debug APK
./gradlew assembleDebug

# Install Debug APK directly to a connected device
./gradlew installDebug

# Build minified Release APK
./gradlew assembleRelease
```

> On Windows PowerShell, replace `./gradlew` with `.\gradlew.bat`.

---

## Project Structure

```text
app/src/main/java/com/carassistant/touchpad/
├── MainActivity.kt                     # Main UI: Touchpad, on-demand Mirror mode, Phone IME bar
├── SettingsActivity.kt                 # Preferences, OEM profile switcher, diagnostics & live log
├── CarTouchpadAccessibilityService.kt  # Core service: compact cursor overlays, gesture injection, mirroring
├── TouchpadView.kt                     # Multi-touch state machine & hardware-adaptive pointer acceleration
├── MirrorControlView.kt                # Live mirror renderer (N-2 HardwareBitmap recycling) & direct touch
├── AirMouseController.kt               # Gyroscope + gravity-projected Air Mouse controller
├── CursorOverlayView.kt                # Custom floating cursor view with mode colors & click pulse
├── DisplayHelper.kt                    # Multi-tier car display discovery & child-display matching
├── CarVendorProfile.kt                 # Multi-OEM car projection profiles (Xiaomi/OPPO/vivo/Honor/Samsung)
├── DeviceCompatibilityChecker.kt       # Runtime environment & OEM component diagnostics
├── AppPreferences.kt                   # SharedPreferences wrapper & theme controller
├── TouchpadLogger.kt                   # Lightweight in-memory ring-buffer diagnostic logger
└── CarTouchpadApp.kt                   # Application entry point
```

---

## How It Works & Privacy

```mermaid
flowchart LR
    subgraph Phone["Phone (Display #0)"]
        TP["TouchpadView<br/>(Multi-Touch & Accel)"]
        AM["AirMouseController<br/>(Gyro + Gravity)"]
        MV["MirrorControlView<br/>(On-Demand · N-2 Recycle)"]
        IME["Phone IME Bar"]
    end

    subgraph Service["CarTouchpadAccessibilityService"]
        CUR["Compact Cursor Overlay<br/>(77×77 px · 60Hz Throttled)"]
        INJ["Cross-Display Gesture<br/>Injection (dispatchGesture)"]
        CAP["Adaptive Screenshot<br/>Stream (10–20 FPS)"]
        TXT["ACTION_SET_TEXT<br/>Input Takeover"]
    end

    subgraph Car["Car Projection Virtual Displays"]
        D1["Primary Car Display<br/>(e.g. 1920×1080)"]
        D2["Child / Parallel Display<br/>(e.g. 2916×1800)"]
    end

    TP & AM --> CUR
    TP & AM & MV --> INJ
    IME --> TXT
    CUR & INJ & TXT --> D1 & D2
    D1 -. "Only in Mirror Mode" .-> CAP --> MV
```

Car Touchpad uses Android's `AccessibilityService` exclusively for:
- Drawing a compact floating cursor overlay (`TYPE_ACCESSIBILITY_OVERLAY`) on the car virtual display.
- Injecting touch gestures (`dispatchGesture`) onto the car display.
- Capturing the car display (`takeScreenshot`) **only while Mirror mode is actively open**.
- Detecting focused input fields on the car display after a phone-initiated tap to open the phone keyboard.

**Minimal Network Access**: `INTERNET` permission is **only used when you manually tap "Check for Updates" in Settings** to query GitHub Releases. The app collects **zero analytics or telemetry**, makes no background network requests, and performs all core touch/mirror processing 100% locally on your device.

---

## Safety Disclaimer

> **Drive safely!** This application is designed for **passengers** or for use **only while the vehicle is safely parked**. Never operate your phone while driving.

---

## License

This project is open source. You may choose a license (e.g., [MIT License](LICENSE) or [Apache-2.0 License](LICENSE)) before publishing to GitHub.
