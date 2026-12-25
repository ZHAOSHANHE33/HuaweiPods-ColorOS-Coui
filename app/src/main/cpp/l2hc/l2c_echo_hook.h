// 作者：LostMyMind
// 把 Hiecho 握手挂钩装进蓝牙栈。
//
// 挂钩点（全部在运行时按符号名解析，不用偏移、不用 map 文件）：
//   oplus_l2c_main_handle_echo_command - ColorOS 17 统一 L2CAP echo 入口
//   l2cu_send_peer_echo_rsp            - 应答对端请求
//   l2cu_build_header / l2c_link_check_send_pkts - 用回调给的活 lcb 直发请求
//   bta_av_conn_cback                  - 获取真实 RawAddress，记录连接地址
//
// 链路地址来自 AVDTP 连接回调，主动发包直接复用 echo 回调传入的活 lcb，
// 不再依赖从 LCB 结构体偏移猜地址再反查。
// 符号解析或挂钩失败只会禁用握手，绝不会让 codec bind 失败。
#ifndef L2HC_L2C_ECHO_HOOK_H
#define L2HC_L2C_ECHO_HOOK_H

#include <stdint.h>

#include "codec_plugin.h"

namespace l2hc {
namespace echo {

// 返回挂钩是否安装成功。每个进程调用一次是安全的。
bool install(const port::StackApi& stack);
// 在 A2dpCodecs::init 完成后再启动 SDP 伪造，避免在 dlopen 回调内调用蓝牙栈内部 API。
void start_sdp_forge();

// 来自 Java feature 的运行时开关（默认开）。原子变量。
void set_enabled(bool enabled);
bool is_enabled();

// Diagnostics for the module stats line.
bool echo_installed();
int echo_symbols_found();
bool echo_cmd_hooked();
bool echo_conn_hooked();
bool echo_any_negotiated();
bool echo_any_sent_desc();
unsigned echo_audio_cap_sent();
unsigned echo_desc_sent();

}  // namespace echo
}  // namespace l2hc

#endif  // L2HC_L2C_ECHO_HOOK_H
