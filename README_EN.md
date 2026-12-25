<div align="center">

<img src="docs/public/huaweipods-logo.png" width="120" height="120" alt="HuaweiPods Icon"/>

# HuaweiPods ColorOS · COUI Edition

**An LSPosed module that brings Huawei earphones into ColorOS system UI — COUI (ColorOS 17 "Liquid Glass") fork**

[![Android 15+](https://img.shields.io/badge/Android-15%2B-3DDC84?style=flat-square&logo=android&logoColor=white)](https://www.android.com/)
[![ColorOS](https://img.shields.io/badge/ROM-ColorOS%2016%2F17-1BA784?style=flat-square)](https://www.coloros.com/)
[![LSPosed](https://img.shields.io/badge/Framework-LSPosed-6F42C1?style=flat-square)](https://github.com/LSPosed/LSPosed)
[![License](https://img.shields.io/github/license/ZHAOSHANHE33/HuaweiPods-ColorOS-Coui?style=flat-square)](LICENSE)

[Releases](https://github.com/ZHAOSHANHE33/HuaweiPods-ColorOS-Coui/releases) ·
[Report an issue](https://github.com/ZHAOSHANHE33/HuaweiPods-ColorOS-Coui/issues) ·
[Original upstream](https://github.com/Nshpiter/HuaweiPods) ·
[ColorOS upstream](https://github.com/ByteJuno/HuaweiPods-ColorOS)

**[简体中文](README.md)** · **English**

</div>

> [!IMPORTANT]
> This repository is a third-party **COUI fork** of [ByteJuno/HuaweiPods-ColorOS](https://github.com/ByteJuno/HuaweiPods-ColorOS), which is based on [Nshpiter/HuaweiPods](https://github.com/Nshpiter/HuaweiPods).
> All ColorOS integration, Huawei earphone protocols, L2HC injection and model support come from the original authors. **This fork only changes UI and interaction layers.** Huge thanks to Nshpiter and ByteJuno, and to every referenced open-source project (see "Credits").

## What this fork changes (1.9.14-coui)

- **Synced upstream 1.9.5-rc3**: the collapsed Fluid Cloud chip now uses the current device's notification image (falling back to the COUI D1 ear-clip glyph `ic_stat_pods` on this fork when the image is unavailable); wear detection now also reads in-ear state from other Bluetooth query replies and pre-query backlog, ignoring unknown values; includes the upstream read-only diagnostic script `tools/check-media-route.ps1`.
- **Narrowing down why the earbuds do not advertise L2HC**: the 1.9.13 log showed `sdp=3/3 rdy=1 done=1 try=1 h=65539`, `esym=6 cmd=1 conn=1`, `vcap=6`, yet `vidx=0 vval=0` — the SDP record was created and the SEP was advertised, but the earbuds still sent no L2HC capability. This build adds the SDP attribute results (`cls / atr`) and the Hiecho handshake state (`ereq / ersp / seen / gsdp / neg / caps`) to `stats` to tell an incomplete SDP record apart from a handshake that never started.
- **Why L2HC is selectable but still falls back to AAC**: the 1.9.12 log showed `local=[17, 19, 18, 4, 3, 2, 1, 0]` (L2HC is in the local capability list) and `sysup=0/6 ours=6` (force override works), yet `selectable=[1, 0]` — the earbuds never advertised L2HC. Before AVDTP the earbuds query the phone's SDP for the `0xFE35` Huawei TWS record and only advertise SBC/AAC when it is missing; `l2c_sdp_forge` writes that record. This build exposes the SDP forge / echo hook state in `stats` (`sdp=?/3 rdy=? done=? try=? h=? esym=? cmd=? conn=?`), adds `vcap / vidx / vval` counters for local SEP capability advertisement, and extends the SDP forge retry window from 12 s to 30 s.
- **L2HC no longer skipped by the collision guard inside `A2dpCodecs::init()`**: logs showed `init=6/1 sup=6/6 cons=6 en=1` — `init()` ran 6 times and L2HC passed `supports` and got constructed every time, yet `selectable` still lacked 17. ColorOS 17 on MTK reports slot 17 as already supported (`system_supports(17)=true`), so the `Factory` collision guard fell back to the stock codec and L2HC never entered the list. Now slot 17 is forced to our L2HC codec regardless of collision; added `sysup / ours / sys` counters to `stats` and `local=` to the auto-select skip log.
- **L2HC codec registration vs. `A2dpCodecs::init` timing (MTK)**: the new log showed the native stack is now installed (`installed=1 syms=14 bound=1 tried=1 path=/system/lib64/libbluetooth_jni.so`), yet `selectable` is still `[1, 0]` (AAC/SBC only) — installation happened after the stack's one-shot `A2dpCodecs::init()`, so L2HC never entered the local codec list. Fixed by installing immediately when `libbluetooth_jni.so` is loaded (no longer waiting for `is_module_enabled()`), and, if init was still missed, re-running `init()` on the live `A2dpCodecs` object (Java `init()` first, falling back to a native re-init with the `mNativeCodecs` pointer) at A2DP `CONNECTING` or when auto-select finds no L2HC. Added `init / sup / cons / en / rein` counters to `stats` to show whether `init()` ran and whether L2HC passed `supports` and got constructed.
- **L2HC native stack injection fix (`installed=0 syms=0`)**: logs showed the native layer never registered L2HC into the Bluetooth A2DP stack, so `selectable` only contained `[AAC, SBC]` and auto-select always skipped. Fixed by installing immediately inside `native_init` once the LSPosed native hook API is available (instead of waiting for `nativeSetEnabled`, which can miss the `A2dpCodecs::init` window), removing the `is_module_enabled()` gate from `install()`, retrying installation from Java every 250 ms for up to 10 s after `onHook` plus one fallback at connect time, and relaxing the process-name check to a prefix match. Added `hook / tried / missing / path` diagnostic fields to `stats` and log the actual `*bluetooth*.so` paths loaded in the Bluetooth process to pinpoint vendor symbol differences.
- **L2HC auto-select no longer gets locked out by codec-page display refreshes**: previously any external `setCodecConfigPreference` was treated as a manual codec switch and suppressed auto-L2HC for that device — even merely opening Developer Options (the system re-writes the active AAC codec). Now suppression only applies when the connection was already on L2HC before being switched away; added diagnostic logs for every auto-select skip branch, widened the post-connect retry points to 0.5 / 1.5 / 3.5 / 6 / 9 s, and hooked the real `handleConnectionStateChanged` A2DP callback that ColorOS 17 dispatches (the native entry point is not reliably invoked) so auto-select is always triggered.
- **Synced upstream 1.9.5-rc2**: merges every change from the upstream pre-release — ColorOS official popup with official earphone animation (`com.heytap.accessory`, requires the Quick Device Connect scope), official animation fetching for all models (no longer gated on the bottom-popup toggle; adds FreeClip / FreeBuds Pro 4 / 4E / 5i / 6 / Pro 5 / Eyewear 2 mappings), seamless 7 s animation loop and sharpness improvements (highp EGL, CAS sharpening), full support for the original HUAWEI FreeBuds Pro, and Control Center volume detail state-sync fixes (incl. PR #26); also includes 1.9.4.3-rc1's zero-intrusion L2HC toggle and Android 17 Bluetooth `dlopen` deadlock fix.
- **Fluid Cloud re-popup fix**: periodic background battery refresh (~15 s) re-sends the connected state; only a changed address or a missing connected device is treated as a new session now, and in-window battery updates refresh content without extending the deadline.

- **COUI-Kit A3 bottom sheet**: the case-open / connect bottom popup (`BottomPopupActivity`) is rebuilt with [`io.github.itoseo:coui`](https://github.com/ItosEO/COUI-Kit) `BottomSheet` — 45dp rounded corners, drag handle, centered title + "Done" pill, green "Connected" dot, three-part battery panel (L / R / case); it now plays the upstream `PodConnectionArtwork` official 7 s looping animation (custom artwork wins, static image fallback when animation is unavailable), auto-dismisses after 9 s and follows light / dark themes.
- **Independent Fluid Cloud toggle**: "ColorOS Fluid Cloud" is decoupled from the persistent earphone notification into its own switch (Settings → ColorOS Fluid Cloud), so two cards never show up together; notification delegation, settings and config storage all follow the new switch.
- **Short Fluid Cloud prompts on connect / disconnect**: about 4.5 s on connect and about 4 s on disconnect (card shows "Disconnected · L 84%  R 79%  Case 62%"), then it collapses automatically. `ColorOsLiveAlertService` now works as a timed-dismiss service instead of polling Bluetooth state.
- **Fluid Cloud earphone icon**: the smallIcon of Fluid Cloud connect / disconnect notifications is now a FreeClip C-bridge vector icon (`res/drawable/ic_stat_pods.xml`: acoustic ball + comfort bean + C-bridge).
- **In-app self-update (LumaGA logic ported)**: update check, changelog and release links all point to this repository's Releases; APK download supports public mirror acceleration with direct GitHub fallback, concurrent speed probing, automatic slow-source switching and HTTP Range resume, and the dialog shows the active source and resume state.
- **About page & credits**: developer card, source code, issues and update channel now point to this repository; "Upstream & credits" keeps **Nshpiter** (original project) and **ByteJuno** (ColorOS upstream) as authors, and the references page adds COUI-Kit and LumaGA.

## Version & release conventions

- Current version: `1.9.14-coui` (versionCode `48`, based on upstream `1.9.5-rc2` / versionCode `41`), application ID stays `io.github.artifical0.huaweipods.coloros`.
- This fork is signed with the **debug keystore** (`app/debug.keystore`), which differs from the official / upstream signature: uninstall any other-signed HuaweiPods ColorOS first; later builds of this fork can be installed over each other.
- **Release tags must use `<versionCode>-<versionName>`** (e.g. `48-1.9.14-coui`), otherwise in-app update check / changelog cannot parse them (`GitHubReleaseChecker.parseTag`). Any `.apk` asset name works; `HuaweiPods-ColorOS-COUI-edge.apk` is recommended.
- APKs for this fork are built in the cloud with GitHub Actions (see "Build").

## Features (inherited from upstream)

- Shows earphone images and battery in ColorOS Quick Device Connect, My Devices, Device Space, home-screen widgets, Control Center tiles and seedling cards.
- **ColorOS 17 Control Center volume-slider long-press detail page**: directly shows and switches managed Huawei earphone noise control and spatial audio, synced with the app detail page and Fluid Cloud (requires the `com.android.systemui` scope).
- Publishes left / right / case battery to the ColorOS earphone battery channel.
- Experimentally injects Huawei **L2HC 2.0** audio codec with bitrate / sample-rate settings and adaptive ABR anti-stutter control; manual codec switches in Developer Options (e.g. AAC) are respected instead of being forced back to L2HC.
- Quick ANC, low-latency or wear-detection controls in My Devices, the module popup and Fluid Cloud; model-specific ANC levels, gestures, sound presets and EQ (including FreeBuds 7i four-level ANC / voice enhance and spatial-audio write read-back).
- Low-battery reminders, manual model binding by Bluetooth address, in-app APK updates, release history and scope restart prompt.

Supported models match upstream (21 models including **HUAWEI FreeClip 2**, FreeClip 2 Collector Edition, FreeClip, FreeBuds series (incl. original FreeBuds Pro), FreeArc, Huawei Eyewear). See the [upstream README](https://github.com/Nshpiter/HuaweiPods) and [ColorOS upstream README](https://github.com/ByteJuno/HuaweiPods-ColorOS) for the full matrix.

## Requirements

- OPPO / OnePlus / realme device running ColorOS 16 or 17 (the COUI A3 sheet targets ColorOS 17; older ColorOS falls back to the default style)
- Android 15+
- Root + LSPosed API 101+ (L2HC native hook disables hot reload; restart Bluetooth or reboot after updates or toggling L2HC)
- A paired supported Huawei earphone model

## Quick start

1. Download and install the APK from [GitHub Releases](https://github.com/ZHAOSHANHE33/HuaweiPods-ColorOS-Coui/releases) (uninstall other-signed builds first) and follow the first-run guide to check LSPosed and scopes.
2. Enable the module in LSPosed and select scopes:
   - Required: `com.android.bluetooth`, `com.heytap.mydevices`, `com.heytap.accessory`
   - Optional: `com.oplus.wirelesssettings`, `com.android.settings`, `com.android.systemui`, `com.huawei.smartaudio`
3. Restart the scoped apps from HuaweiPods, or restart system Bluetooth / reboot.
4. **Fluid Cloud**: enable "ColorOS Fluid Cloud" in settings (independent from "persistent earphone notification") and enable "Live alerts" in system notification settings. Prompts collapse after ~4.5 s (connect) / ~4 s (disconnect).
5. **A3 bottom popup**: when "Case-open bottom popup" is enabled (off by default) you get the COUI bottom sheet with the official earphone animation; when disabled, ColorOS' own Quick Device Connect popup is used (requires the `com.heytap.accessory` scope; since 1.9.5-rc2 it also plays the official animation). Unlock the screen and open the case / take out the earphones to establish a new connection (once per connection session; restarting while connected won't show it). If it doesn't show, allow auto-launch and background activity in "ColorOS auto-launch settings".
6. If Fluid Cloud only appears after opening the app, enable auto-launch and allow all background activity for HuaweiPods ColorOS.

## Build

### GitHub Actions (default for this fork)

Workflow [`.github/workflows/build.yml`](.github/workflows/build.yml) (`Build COUI APK`):

- Triggers: push to `main` / `master` or manual `workflow_dispatch`
- Environment: JDK 21, Android SDK `platforms;android-37.1`, `build-tools;37.0.0`, NDK `27.2.12479018`, CMake `3.22.1`
- Steps: `./gradlew :app:testDebugUnitTest` → `./gradlew :app:assembleRelease`
- Artifact: `HuaweiPods-ColorOS-COUI-apk` containing `HuaweiPods-ColorOS-COUI-edge.apk`

> COUI-Kit requires `compileSdk 37` (minor 1), AGP ≥ 9.1 (9.5.2 here) and Compose 1.13.0; `app/build.gradle.kts` excludes `androidx.navigation3` from COUI to avoid duplicate classes with Miuix navigation3.

### Local build

```bash
# Requires JDK 21 and Android SDK platform 37.1
./gradlew :app:testDebugUnitTest
./gradlew :app:assembleRelease
```

Debug and release builds share the same application ID and cannot be installed side by side.

## Credits

**Upstream authors (most important)**

- [HuaweiPods](https://github.com/Nshpiter/HuaweiPods) by **Nshpiter** — original project, Huawei earphone protocol and all model support
- [HuaweiPods ColorOS](https://github.com/ByteJuno/HuaweiPods-ColorOS) by **ByteJuno** (formerly Artifical0) — ColorOS upstream this COUI fork is built on

**Fork references**

- [COUI-Kit](https://github.com/ItosEO/COUI-Kit) by ItosEO — ColorOS 17 "Liquid Glass" Compose component library (A3 bottom sheet)
- [LumaGA](https://github.com/Duzc01/LumaGA) by Duzc01 / BugenZhao — in-app self-update reference (mirrors, speed probing, resumable downloads)

**Upstream credits (kept)**

- [CodecInjectorL2HC](https://github.com/LostMyMind/CodecInjectorL2HC) by LostMyMind
- [CodecInjector](https://github.com/wxxsfxyzm/CodecInjector) by wxxsfxyzm
- [OppoPods](https://github.com/1812z/OppoPods) by 1812z
- [OppoPods](https://github.com/Leaf-lsgtky/OppoPods) by Leaf-lsgtky
- [HyperPods](https://github.com/Art-Chen/HyperPods) by Art_Chen
- [OpenFreebuds](https://github.com/melianmiko/OpenFreebuds) by melianmiko
- [HyperIsland](https://github.com/1812z/HyperIsland) by 1812z
- [HyperLight](https://github.com/KiminonawaResa/HyperLight) by KiminonawaResa
- [Miuix](https://github.com/compose-miuix-ui/miuix) by YuKongA

## License

[GPL-3.0](LICENSE). This fork keeps the original copyright notices and credits.
