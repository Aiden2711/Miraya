<p align="center">
  <img src="app/src/main/res/drawable-nodpi/banner.png" alt="Miraya — La Atalaya de Níjar" width="560">
</p>

<h1 align="center">Miraya</h1>

<p align="center">
  <b>Stremio for the living room — tuned for Fire TV Stick 4K Max (2nd Gen) &amp; eARC soundbars.</b>
</p>

<p align="center">
  <img alt="Platform" src="https://img.shields.io/badge/Fire%20OS%208%20%2F%20Android%20TV-API%2030%2B-0E0C0A?labelColor=F3D9B1">
  <img alt="Architecture" src="https://img.shields.io/badge/ABI-armeabi--v7a%20(12%20MB)-0E0C0A?labelColor=F3EEE6">
  <img alt="Tests" src="https://img.shields.io/badge/Unit%20Tests-291%20passing-0E0C0A?labelColor=F3D9B1">
  <a href="LICENSE"><img alt="GPL-3.0 License" src="https://img.shields.io/badge/License-GPL--3.0-0E0C0A?labelColor=F3EEE6"></a>
</p>

---

**Miraya** is a specialized fork of [Alder](https://github.com/aradhyas8/Alder) built specifically for **2 GB / 32-bit Fire TV** hardware (**Fire TV Stick 4K Max 2nd Gen, `AFTKRT`**) paired with an **eARC Atmos/DTS-HD soundbar** (tested on **LG S90TR 7.1.3**).

It keeps Alder's quiet *House Lights* interface (`#0E0C0A` obsidian, `#F3EEE6` alabaster, `#F3D9B1` tungsten) and Stremio sync while cutting APK size in half, slashing 4K playback memory usage, fixing Fire OS audio/Alexa/keyboard quirks, and adding power-user stream controls.

---

## Why Miraya?

| Area | Upstream Alder (`dev.alder`) | Miraya (`dev.miraya`) |
| :--- | :--- | :--- |
| **Package & Size** | `24.02 MB` (32-bit + 64-bit) | **`12.04 MB`** (`armeabi-v7a` only, **-49.9%**), installs side-by-side |
| **4K DV Playback Memory** | ~300 MB PSS / 134 MB buffer cliff | **`223.9 MB` PSS (-25%)**, **`-67%` native heap**, **`-73%` views** |
| **Image & Frost Blur** | Unbounded bitmap retention during playback | `28 MB` / `16 MB` fixed caches, `trimForPlayback()`, **2.5× faster** `O(W·H)` blur |
| **DTS-HD over eARC** | Silent direct passthrough on `AFTKRT` | **Lossless PCM decode** on Fire TV + **Settings toggle** (*Picture & sound*) |
| **Cached Streams Only** | Plays or retries uncached torrents | **Cached streams only** toggle in *Settings › Sources* (Hold OK still shows all) |
| **Dolby Vision Profile 7** | Can stall/black-screen on `AFTKRT` | Demoted in auto-pick in favor of P5 / P8 / HDR10 |
| **Alexa Voice Controls** | Basic remote keys only | Full `MediaSession` + `voicecommandcontrol` (seek, jump to minute, restart, speed) |
| **Search Keyboard** | Custom on-screen QWERTY grid | Native **Fire OS keyboard** with voice dictation + inline **Mic button** |
| **Privacy & Telemetry** | GitHub update & worker crash endpoints | **Disabled** — zero external update/crash calls |

---

## Features & Hardware Optimizations

- **Press Play, it plays:** Automatically picks the best cached Debrid stream for your TV and audio chain, demoting incompatible Dolby Vision Profile 7 releases. Hold **OK** anytime to inspect and pick any source manually (including P2P torrents via `libnuvio_engine.so`).
- **Cached Streams Only (`Solo fuentes en caché`):** Filter out uncached torrents and P2P links from automatic playback under *Settings › Sources*.
- **Decode DTS-HD to PCM (`Decodificar DTS-HD a PCM`):** Defaults to **ON** on Fire TV so DTS-HD / DTS:X tracks decode cleanly to lossless multichannel PCM instead of playing silently, while keeping **Dolby TrueHD Atmos** (`7.1 DIRECT`) and **E-AC-3 JOC** passthrough untouched.
- **2 GB RAM Discipline:** Caps image caches (`cards = 28 MB`, `screens = 16 MB`), clamps decode width to `1280 px`, trims caches on `PlayerActivity` launch and `onTrimMemory`, releases background posters/frost bitmaps on `onStop()`, and sets explicit `48 MB` / `64 MB` player buffers.
- **Fire OS Integration:**
  - `MediaSession` + `AudioFocus` + `com.amazon.permission.media.session.voicecommandcontrol` for Alexa hands-free playback, minute jumps, and *Start over*.
  - `KEYCODE_MENU` remote button opens player options and long-press actions.
  - Native Fire OS IME + dedicated voice search button in `SearchActivity`.
  - Disables dead Google TV `WatchNext` EPG writes on Amazon devices.
  - Hardware-accelerated decoder filtering (`isHardwareAccelerated` on API 29+) with automatic software fallback and two-tier refresh-rate matching (`Surface.setFrameRate` + `DisplayManager`).

---

## Measured On-Device Impact (`AFTKRT` + LG S90TR)

Measured during live **4K Dolby Vision + TrueHD Atmos** playback (`46.6 Mbps`) on Fire OS 8.0 (`RS8186.3977N`, 1,669 MB usable RAM):

| Metric | Before (M1) | After (M2) | Delta |
| :--- | ---: | ---: | ---: |
| **Total PSS** | 299.5 MB | **223.9 MB** | **-25%** |
| **RSS** | 341.3 MB | **232.9 MB** | **-32%** |
| **Graphics** | 111.3 MB | **65.6 MB** | **-41%** |
| **Native Heap** | 57.7 MB | **19.0 MB** | **-67%** |
| **Views** | 3,476 | **937** | **-73%** |

---

## Building from Source

### Requirements
- JDK 21, Android SDK (`compileSdk = 36`, `minSdk = 23`, `targetSdk = 36`)
- Gradle downloads `nuvio-engine-android-0.1.6.aar` automatically on first online build (SHA-256 verified).

### Fire TV Release APK (`armeabi-v7a` only)

```bash
./gradlew assembleRelease
```
Output: `app/build/outputs/apk/release/app-release.apk` (~12.0 MB)

### Android TV Emulator Debug APK (`x86`)

Pass `-Pemu` to include `x86` native libraries for local Android TV emulator testing without bloating the Fire TV release build:

```bash
./gradlew assembleDebug -Pemu
```
Output: `app/build/outputs/apk/debug/app-debug.apk` (~20.1 MB)

### Unit Tests

```bash
JAVA_TOOL_OPTIONS="-Duser.language=en -Duser.country=US" ./gradlew testDebugUnitTest
```

### Sideloading via ADB

```bash
adb connect <FIRE_TV_IP>:5555
adb install -r app/build/outputs/apk/release/app-release.apk
```

> **Note on Fire OS home screen icons:** Amazon's stock Fire TV launcher ignores `android:banner` for sideloaded APKs and displays `android:icon` inside a square tile. Android TV and third-party launchers (e.g., Projectivy) display the full `1280×720` **Miraya** banner.

---

## Credits & License

**Miraya** is licensed under the **GNU General Public License v3.0** ([LICENSE](LICENSE)).

- Forked from [Alder](https://github.com/aradhyas8/Alder) (GPL-3.0)
- [NuvioTV](https://github.com/tapframe/NuvioTV) (GPL-3.0): player setup, profiles, Watch Next, skip intro
- [Just Player](https://github.com/moneytoo/Player) (Unlicense): frame-rate matching, audio passthrough, subtitle styling
- **Almería 4K profile backdrops** (Wikimedia Commons): *Cabo de Gata Nocturna 2* by Fernando Mejido (CC BY-SA 3.0 es), *Sunset, Huércal-Overa* by Phillip Mitchell (CC BY 2.0), *A Sunrise in the Tabernas Desert* by Colin C Wheeler (CC BY-SA 3.0 es), and *Ensenada de Genoveses* by Dgalan (CC BY-SA 4.0)
