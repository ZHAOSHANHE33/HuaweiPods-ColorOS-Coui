<div align="center">

<img src="docs/public/huaweipods-logo.png" width="120" height="120" alt="HuaweiPods Icon"/>

# HuaweiPods ColorOS · COUI 改造版

**让华为耳机接入 ColorOS 系统界面的 LSPosed 模块 —— COUI（凝光视效）改造分支**

[![Android 15+](https://img.shields.io/badge/Android-15%2B-3DDC84?style=flat-square&logo=android&logoColor=white)](https://www.android.com/)
[![ColorOS](https://img.shields.io/badge/ROM-ColorOS%2016%2F17-1BA784?style=flat-square)](https://www.coloros.com/)
[![LSPosed](https://img.shields.io/badge/Framework-LSPosed-6F42C1?style=flat-square)](https://github.com/LSPosed/LSPosed)
[![License](https://img.shields.io/github/license/ZHAOSHANHE33/HuaweiPods-ColorOS-Coui?style=flat-square)](LICENSE)

[下载安装](https://github.com/ZHAOSHANHE33/HuaweiPods-ColorOS-Coui/releases) ·
[问题反馈](https://github.com/ZHAOSHANHE33/HuaweiPods-ColorOS-Coui/issues) ·
[更新记录](https://github.com/ZHAOSHANHE33/HuaweiPods-ColorOS-Coui/releases) ·
[上游原项目](https://github.com/Nshpiter/HuaweiPods) ·
[ColorOS 适配上游](https://github.com/ByteJuno/HuaweiPods-ColorOS)

**简体中文** · **[English](README_EN.md)**

</div>

> [!IMPORTANT]
> 本仓库是 [ByteJuno/HuaweiPods-ColorOS](https://github.com/ByteJuno/HuaweiPods-ColorOS) 的第三方 **COUI 改造分支**，其上游为 [Nshpiter/HuaweiPods](https://github.com/Nshpiter/HuaweiPods)。
> 全部 ColorOS 适配、华为耳机协议、L2HC 注入与机型支持都来自两位原作者，**本分支只做界面与交互层的改造**。感谢 Nshpiter 与 ByteJuno 的开源工作，也感谢所有被参考的开源项目（详见文末「致谢」）。

## 本版改造内容（1.9.14-coui）

- **同步上游 1.9.5-rc3**：合并上游最新测试版改动——流体云收起时的小图标改用当前设备的通知图片（图片不可用时回退；本分支回退保留 COUI D1 耳夹图标 `ic_stat_pods`），佩戴检测除电量查询外也会从其他蓝牙查询回包与查询前积压数据读取摘戴状态并忽略未知值，附带上游只读诊断脚本 `tools/check-media-route.ps1`。
- **继续定位耳机端为何未通告 L2HC**：1.9.13 日志显示 `sdp=3/3 rdy=1 done=1 try=1 h=65539`、`esym=6 cmd=1 conn=1`、`vcap=6`，但 `vidx=0 vval=0`——SDP 记录创建了、SEP 也通告了，耳机却没发 L2HC 能力。本次把 SDP 记录属性添加结果（`cls / atr`）和 Hiecho 握手状态（`ereq / ersp / seen / gsdp / neg / caps`）也加进 `stats`，用于判断是 SDP 记录不完整还是耳机没发起 Hiecho 握手。
- **定位 L2HC 可选中但仍回退 AAC 的原因**：1.9.12 日志显示 `local=[17, 19, 18, 4, 3, 2, 1, 0]`（L2HC 已进本地能力列表）、`sysup=0/6 ours=6`（强制覆盖生效），但 `selectable=[1, 0]`——说明耳机端没有通告 L2HC。耳机在 AVDTP 前会查手机 SDP 的 `0xFE35` 华为 TWS 记录，查不到就只报 SBC/AAC；该记录由 `l2c_sdp_forge` 写入。本次把 SDP 伪造与 echo 挂钩状态暴露到 `stats`（`sdp=?/3 rdy=? done=? try=? h=? esym=? cmd=? conn=?`），并加入 `vcap / vidx / vval` 统计本地 SEP 能力通告调用，同时把 SDP 伪造重试窗口从 12 秒延长到 30 秒，便于定位是 SDP 记录没写入还是 SEP 没通告。
- **修复 L2HC 在 `A2dpCodecs::init()` 中被 collision 保护跳过**：日志显示 `init=6/1 sup=6/6 cons=6 en=1`——`init()` 跑了 6 次、L2HC 每次都被构造且 `is_supported` 为 true，但 `selectable` 仍没有 17。原因是 ColorOS 17 MTK 把槽位 17 标记为系统已支持（`system_supports(17)=true`），`Factory` 的 collision 保护把构造让回给系统自带 codec，我们的 L2HC 实际没进列表。现在强制用 L2HC 覆盖槽位 17（忽略 collision），并在 `stats` 增加 `sysup / ours / sys` 计数、日志打印 `local=` 本地能力列表，便于确认覆盖是否生效。
- **修复 L2HC 注册错过 `A2dpCodecs::init` 的时序问题（MTK 平台）**：新日志显示 native 栈已安装成功（`installed=1 syms=14 bound=1 tried=1 path=/system/lib64/libbluetooth_jni.so`），但 `selectable` 仍是 `[1, 0]`（只有 AAC/SBC）——说明 native 安装发生在蓝牙栈 `A2dpCodecs::init()` 之后，L2HC 没进入本地编码器列表。修复：`library_loaded` 在 `libbluetooth_jni.so` 加载瞬间就安装（不再等 `is_module_enabled()`），尽量赶在 `init()` 之前；若仍错过，在 A2DP `CONNECTING` 或自动选码发现无 L2HC 时，反射拿到存活的 `A2dpCodecs` 对象重新执行 `init()`（优先 Java `init()`，回退 `mNativeCodecs` 指针调 native re-init），把 L2HC 补注册进列表；`stats` 新增 `init / sup / cons / en / rein` 诊断字段，可直接看出 `init()` 是否被调用、L2HC 是否通过 supports 并被构造。
- **修复 L2HC 原生栈注入未生效（`installed=0 syms=0`）**：日志显示 native 层从未把 L2HC 注册进蓝牙 A2DP 栈，导致 `selectable` 只有 `[AAC, SBC]`、自动选码永远跳过。修复：`native_init` 拿到 LSPosed native hook API 后立即尝试安装（不等 `nativeSetEnabled`，避免错过 `A2dpCodecs::init`）；`install()` 不再被 `is_module_enabled()` 挡在 native_init 时机；Java 侧在 `onHook` 后按 250ms 间隔重试安装（最多 10 秒），连接时再兜底一次；进程名判定放宽为前缀匹配。同时在 `stats` 中增加 `hook / tried / missing / path` 诊断字段，并在日志里输出蓝牙进程实际加载的 `*bluetooth*.so` 路径，便于定位 MTK 平台符号差异。
- **修复 L2HC 自动选码被误判为「手动切码」而锁死**：此前任何外部 `setCodecConfigPreference` 都会被记为手动切码并屏蔽该耳机的自动选 L2HC——在开发者选项里只是查看编码（系统回写当前 AAC）也会触发。现在只有在**当前已是 L2HC** 时被外部切走才视为手动切码；同时为自动选码的各跳过分支（suppressed / 无可选 L2HC / 拿不到 codec 状态 / 节流）补充诊断日志，把连接后的重试点扩展到 0.5 / 1.5 / 3.5 / 6 / 9 秒；连接事件改挂 ColorOS / Android 实际派发的 `handleConnectionStateChanged` 回调（原 `onConnectionStateChangedFromNative` 在 ColorOS 17 上不保证被调用），确保自动选码一定被触发。
- **同步上游 1.9.5-rc2**：合并上游测试版全部改动——ColorOS 官方弹窗接入官方耳机动画（`com.heytap.accessory`，需勾选「快速设备连接」作用域）、全机型官方动画拉取适配（解除必须开启「开盖底部弹窗」的限制，补齐 FreeClip / FreeBuds Pro 4 / 4E / 5i / 6 / Pro 5 / Eyewear 2 等映射）、弹窗动画循环衔接与清晰度优化（7 秒循环、EGL 高精度、CAS 锐化）、初代 HUAWEI FreeBuds Pro 完整支持、控制中心音量二级页状态同步修复（含 PR #26）；同时包含 1.9.4.3-rc1 的 L2HC 开关 0 侵入与 Android 17 蓝牙 `dlopen` 死锁修复。
- **修复流体云重复弹出**：连接状态广播在后台电量刷新（约 15 秒）时会重复发送，此前会把已收起的提示窗口重新打开；现在只有地址变化 / 无已连接设备才视为新会话，窗口内电量刷新只更新内容不顺延。

- **A3 底部弹窗改用 COUI-Kit（ColorOS 17 凝光视效）**：开盖 / 连接底部弹窗 `BottomPopupActivity` 使用 [`io.github.itoseo:coui`](https://github.com/ItosEO/COUI-Kit) 的 `BottomSheet` 重绘——45dp 大圆角、拖拽条、居中标题 + 「完成」胶囊、绿点「已连接」、三段式电量面板（左 / 右 / 耳机盒）；并接入上游 `PodConnectionArtwork` 播放官方 7 秒循环动画（自定义主图优先，未缓存动画或解码失败自动回退静态图），自动关闭 9 秒，跟随系统深浅色主题。
- **流体云独立开关**：把「ColorOS 流体云」从「耳机常驻通知」中解耦为独立开关（设置 → ColorOS 流体云），与常驻通知互不影响，不会再出现通知栏两张卡；通知委托、设置应用与配置读写全部按新开关判断。
- **连接 / 断开短时流体云提示**：连接耳机后流体云展示约 4.5 秒、断开后展示约 4 秒（卡片显示「已断开 · L 84%  R 79%  耳机盒 62%」）然后自动收起；`ColorOsLiveAlertService` 改为定时收起模式，不再常驻轮询蓝牙状态。
- **流体云耳机图标**：流体云连接 / 断开通知的 smallIcon 由系统蓝牙标识换成 FreeClip 耳夹 C 形桥矢量图标（`res/drawable/ic_stat_pods.xml`：声学球 + 舒适豆 + C 桥）。
- **应用内自更新（移植 LumaGA 逻辑）**：检查更新、更新记录与发布页全部指向本仓库 Releases；APK 下载支持公共加速镜像 + GitHub 直连兜底、并发测速排序、慢源自动切换、Range 断点续传，并在更新弹窗中显示当前下载源与续传状态。
- **关于页与致谢**：开发者卡片、源码、反馈入口、更新频道改为本仓库；「原项目与致谢」保留 **Nshpiter**（原始项目）与 **ByteJuno**（ColorOS 适配上游）两位原作者，参考与致谢页补充 COUI-Kit、LumaGA 等条目。

## 版本与发布约定

- 当前版本：`1.9.14-coui`（versionCode `48`，基于上游 `1.9.5-rc2` / versionCode `41`），应用 ID 沿用 `io.github.artifical0.huaweipods.coloros`。
- 本分支使用 **debug keystore 签名**（`app/debug.keystore`），与官方版 / 上游签名不同：若手机上已安装其他签名的 HuaweiPods ColorOS，请**先卸载再安装本版**；之后本分支内可直接覆盖升级。
- **Release tag 必须写成 `<versionCode>-<versionName>`**（例如 `48-1.9.14-coui`），否则应用内「检查更新 / 更新记录」无法识别（`GitHubReleaseChecker.parseTag` 约定）。APK 附件名以 `.apk` 结尾即可，推荐 `HuaweiPods-ColorOS-COUI-edge.apk`。
- 本分支的 APK 由 GitHub Actions 云端构建（见「构建」）。

## 主要功能（继承自上游）

- 在 ColorOS 快速设备连接弹窗、「我的设备」、设备空间、桌面小组件、控制中心磁贴与种子卡中显示耳机图片与电量。
- **ColorOS 17 控制中心音量条长按二级页**：直接显示与切换受管华为耳机的噪声控制与空间音频，与 App 详情页 / 流体云双向同步（需勾选 `com.android.systemui` 作用域）。
- 将左耳 / 右耳 / 耳机盒电量写入 ColorOS 系统耳机电量通道，供状态栏、蓝牙设置等系统界面读取。
- 实验性注入华为 **L2HC 2.0 高清音频编码**，支持码率档位与采样率、ABR 自适应防卡顿；开启后可尊重开发者选项手动切码（如切至 AAC 不再被强制弹回 L2HC）。
- 在「我的设备」、模块弹窗和流体云中快速切换降噪、低时延或佩戴检测；按机型提供降噪等级、手势、音效和均衡器设置（含 FreeBuds 7i 四档降噪与人声增强修正、空间音频写入回读确认）。
- 支持低电量提醒、按蓝牙地址手动绑定型号、应用内下载安装更新、查看历史更新记录与作用域重启提示。

支持型号与能力与上游一致（21 个型号，含 **HUAWEI FreeClip 2**、FreeClip 2 典藏版、FreeClip、FreeBuds 系列（含初代 FreeBuds Pro）、FreeArc、华为智能眼镜 / Eyewear 系列等），完整支持矩阵见 [上游 README](https://github.com/Nshpiter/HuaweiPods) 与 [ColorOS 适配上游 README](https://github.com/ByteJuno/HuaweiPods-ColorOS)。

## 使用要求

- OPPO / OnePlus / realme 设备，运行 ColorOS 16 或 17（本版 A3 弹窗的 COUI 样式面向 ColorOS 17 凝光视效，旧版 ColorOS 仍按系统默认样式回退）
- Android 15 及以上
- 已 Root 并安装 LSPosed（API 101 及以上；含 L2HC Native Hook，更新或开关 L2HC 后请重启系统蓝牙或重启手机）
- 已配对支持的华为耳机型号

## 快速开始

1. 从 [GitHub Releases](https://github.com/ZHAOSHANHE33/HuaweiPods-ColorOS-Coui/releases) 下载并安装 APK（若已装官方版 / 上游版，先卸载），按首次引导检查 LSPosed 与作用域。
2. 在 LSPosed 中启用模块，并勾选作用域：
   - 必选：`com.android.bluetooth`、`com.heytap.mydevices`、`com.heytap.accessory`
   - 可选：`com.oplus.wirelesssettings`、`com.android.settings`、`com.android.systemui`、`com.huawei.smartaudio`
3. 在 HuaweiPods 内重启相关作用域，或重启系统蓝牙 / 重启手机。
4. **流体云**：设置页打开「ColorOS 流体云」（已与「耳机常驻通知」拆分，可单独开关），并在系统通知设置中开启「实时提醒」；连接后约 4.5 秒、断开后约 4 秒自动收起。
5. **A3 底部弹窗**：设置页打开「开盖底部弹窗」（默认关闭）时使用 COUI 底部卡片 + 官方耳机动画；关闭时使用 ColorOS 官方「快速设备连接」弹窗（需在 LSPosed 勾选 `com.heytap.accessory` 作用域，1.9.5-rc2 起官方弹窗同样播放官方动画）。亮屏解锁后开盖 / 取出耳机建立一次新连接即可弹出（每个连接会话只弹一次，已连接状态下重启不会弹）；如不弹，请在「ColorOS 自启动管理」放行自启动与后台活动。
6. 如果流体云只在打开应用后出现，请在系统「自启动」中开启 HuaweiPods ColorOS，并在「应用详情 → 耗电管理」中选择「完全允许后台行为」。

## 构建

### GitHub Actions（推荐，本分支默认方式）

仓库自带工作流 [`.github/workflows/build.yml`](.github/workflows/build.yml)（`Build COUI APK`）：

- 触发：推送到 `main` / `master` 或手动 `workflow_dispatch`
- 环境：JDK 21、Android SDK `platforms;android-37.1`、`build-tools;37.0.0`、NDK `27.2.12479018`、CMake `3.22.1`
- 步骤：`./gradlew :app:testDebugUnitTest` → `./gradlew :app:assembleRelease`
- 产物：artifact `HuaweiPods-ColorOS-COUI-apk`，内含 `HuaweiPods-ColorOS-COUI-edge.apk`

> COUI-Kit 要求 `compileSdk 37`（minor 1）、AGP ≥ 9.1（本仓库用 9.5.2）、Compose 1.13.0；`app/build.gradle.kts` 已通过 `exclude(group = "androidx.navigation3")` 避开与 Miuix navigation3 的重复类冲突。

### 本地构建

```bash
# 需 JDK 21 与 Android SDK platform 37.1
./gradlew :app:testDebugUnitTest
./gradlew :app:assembleRelease
```

Debug 与 Release 使用相同应用 ID，不能同时安装。

## 目录与文档

- `docs/`：继承自上游的协议采集、ColorOS 适配与调试文档
- `docs/guide/`：快速开始与使用说明
- `app/src/main/java/moe/chenxy/huaweipods/coloros/`：流体云（连接 / 断开短提示、独立开关）
- `app/src/main/java/moe/chenxy/huaweipods/update/`：更新检查、多源加速下载与安装
- `app/src/main/java/moe/chenxy/huaweipods/ui/pages/AboutPage.kt`：关于页与致谢

## 致谢

**上游作者（最重要）**

- [HuaweiPods](https://github.com/Nshpiter/HuaweiPods) by **Nshpiter** —— 原始项目，提供华为耳机协议与全部机型支持
- [HuaweiPods ColorOS](https://github.com/ByteJuno/HuaweiPods-ColorOS) by **ByteJuno**（曾用名 Artifical0）—— ColorOS 适配上游，本 COUI 改造版的直接基础

**本分支改造参考**

- [COUI-Kit](https://github.com/ItosEO/COUI-Kit) by ItosEO —— ColorOS 17「凝光视效」Compose 组件库（A3 底部弹窗样式）
- [LumaGA](https://github.com/Duzc01/LumaGA) by Duzc01 / BugenZhao —— 应用内自更新逻辑参考（镜像加速、测速排序、断点续传）

**上游致谢（一并保留）**

- [CodecInjectorL2HC](https://github.com/LostMyMind/CodecInjectorL2HC) by LostMyMind（L2HC 2.0 编解码注入参考）
- [CodecInjector](https://github.com/wxxsfxyzm/CodecInjector) by wxxsfxyzm（原始编解码注入框架）
- [OppoPods](https://github.com/1812z/OppoPods) by 1812z（HuaweiPods 直接基于）
- [OppoPods](https://github.com/Leaf-lsgtky/OppoPods) by Leaf-lsgtky（原始项目）
- [HyperPods](https://github.com/Art-Chen/HyperPods) by Art_Chen（耳机系统接入参考）
- [OpenFreebuds](https://github.com/melianmiko/OpenFreebuds) by melianmiko（华为耳机协议参考）
- [HyperIsland](https://github.com/1812z/HyperIsland) by 1812z（关于页、更新与首次引导参考）
- [HyperLight](https://github.com/KiminonawaResa/HyperLight) by KiminonawaResa（材质层次与动效参考）
- [Miuix](https://github.com/compose-miuix-ui/miuix) by YuKongA（Compose 界面组件）

## 许可证

本项目基于 [GPL-3.0](LICENSE) 开源；本分支同样遵循 GPL-3.0，保留原作者版权声明与致谢。
