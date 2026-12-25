# FreeClip 2 在 ColorOS 17 上启用 L2HC：排障经验总结

> 适用机型：Find X9 Pro / ColorOS 17 / Android 17（root + LSPosed）；耳机：HUAWEI FreeClip 2。
> 结论版本：`51-1.9.17-coui`（versionCode 51）；`52-1.9.18-coui` 为清理版（删除死代码与试错埋点，成功链路不变）。
> 文中 `stats` 字段为 43→51 排障期的历史读数，52 版已精简到核心字段集。
> 日志判据：`select skipped ... already L2HC`，
> 即 `BluetoothCodecStatus.codecConfig` 已命中 L2HC（当前实际生效的 A2DP 编码），而非仅「可选列表里出现 17」。

## 1. 一句话结论

`selectable=[1, 0]`（只有 AAC/SBC）是**多因一果**：native 注入时机、slot 17 覆盖、
SDP 记录、Hiecho 握手、以及最后的 **native 发包路径**，任何一环断了都会落到同一个症状。
最后一环最隐蔽：协议条件全部满足后，代码仍因为「从 LCB 偏移猜蓝牙地址再反查 LCB」失败，
导致设备描述帧一次都没发出去；改成直接用 echo 回调传进来的活 `lcb` 发包后立刻成功。

## 2. 必须打通的五个环节（按依赖顺序）

| # | 环节 | 关键实现 | 断掉时的日志特征 |
|---|---|---|---|
| 1 | native 栈注入 | `native_init` + `library_loaded` 在 `libbluetooth_jni.so` 加载瞬间安装；Java 250ms 重试最多 10s；进程名前缀匹配 | `installed=0 syms=0` |
| 2 | 强制占用 slot 17 | `factory.cpp` 忽略 collision，强制用本模块 codec 构造 slot 17（ColorOS 17 MTK 把 17 标记为系统已支持，默认 collision 保护会让回系统 codec） | `sup=6/6 cons=6` 但 `ours=0` |
| 3 | 补注册进 `A2dpCodecs` | 若安装错过 `A2dpCodecs::init()`，在 `CONNECTING` / 自动选码时反射 re-init | `local=` 不含 17 |
| 4 | SDP `0xFE35` 记录 | `l2c_sdp_forge` 在蓝牙进程启动初期写入华为 TWS 服务记录与 `0xFFFF` 属性，重试窗口 30s；耳机查不到就只报 SBC/AAC | `sdp=0/3`、`cls=0`、`atr<3` |
| 5 | Hiecho 握手后半段 + **发包路径** | 收到 SID 9 → 发 msgid 35 设备描述 → 发 msgid 45 音频能力；**发包必须用 echo 回调的活 `lcb` 直发，地址用 `bta_av_conn_cback` 的真实 `RawAddress`** | `sdesc=0 asent=0 dtry>0 dsent=0` |

第 5 环是整条链路里最容易误判的一处：`desc_tick` 的门控（`SID 9` + `cap_acked`）
原本要求同一链路同时满足，而跨链路汇总的 `ack=1 sid9=1` 看着像已经通过；放宽门控后
`both=1 dtry=7 dsent=0` 才把真因暴露出来——**不是条件没过，是 7 次发包全失败**。

## 3. 逐轮诊断读数与结论（43 → 51）

| 版本 | 关键读数 | 当时结论 / 改动 |
|---|---|---|
| 43/44 | `installed=0 syms=0` | native 安装时序与进程名判定；改为 `native_init` 立即装 + 重试 |
| 45 | `installed=1 syms=14`，但 `selectable=[1,0]` | 安装已成功，错过 `A2dpCodecs::init()`；加 library_loaded 与 re-init |
| 46 | `init=6/1 sup=6/6 cons=6 ours=0` | slot 17 被 collision 保护让回系统；强制覆盖 slot 17 |
| 47 | `local=[17,...]` 但 `vidx=0 vval=0` | L2HC 已进本地列表，耳机端没通告 vendor codec；加 SDP 伪造与 SEP 诊断 |
| 48 | `sdp=3/3 rdy=1 cls=1 atr=3` | SDP 记录写完整；补 Hiecho 握手状态字段 |
| 49 | `ereq=6 ersp=3 neg=1 caps=1 ack=1 sid9=1 sdesc=0 asent=0 chex=13000000010401400140014001` | 耳机回了真实能力值，但 msgid 35/45 没发；放宽门控并串接 35→45 |
| 50 | `lnk=2 both=1 dtry=7 dsent=0 atry=1` | 门控已过、发包全失败；锁定 native 发包路径 |
| **51** | `already L2HC`（×4，conn+500/1500/3500/6000） | 直接用活 `lcb` 发包 + 真实 `RawAddress`；**L2HC 生效** |

## 4. 三条可复用的经验

1. **别只看症状层**：`selectable=[1,0]` 一直指向「耳机不支持 L2HC」，实际上前四环全在手机侧。
   只有把每一环都变成可观测计数，才能逐层排除。
2. **「条件满足」≠「动作成功」**：`both=1`（门控成立）配 `dtry=7 dsent=0`（零成功）是典型的
   「协议层已通、传输层失败」指纹。加 `try/sent` 成对计数比只加状态位有用得多。
3. **厂商高版本 ROM 上不要靠结构体偏移猜地址**：`lcb + 0x38` 在旧版本上验证过，但 ColorOS 17
   上不可靠，导致 `find_lcb_by_bd()` 找不到 LCB、分裂出 `lnk=2` 两条槽位。回调已经把活的 `lcb`
   递到手边时，直接复用它比反查更安全。

## 5. 关于「听感没区别」

成功判据是系统侧 `codecConfig` 命中 L2HC，不是主观听感。本配置默认目标码率 320 kbps
（`stats` 中 `bitrate=320`），而 FreeClip 2 的单元尺寸与调音、以及音源本身码率，都会让
L2HC 与 AAC 的差别很轻微；在嘈杂环境或低码率音源下几乎听不出来属于正常现象。
如需确认，可在开发者选项的蓝牙音频解码器 / 系统蓝牙详情里查看当前编码格式。
