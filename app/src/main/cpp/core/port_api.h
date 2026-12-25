#pragma once

#include <stddef.h>
#include <stdint.h>

#include "codec_plugin.h"

namespace port {

// Module log line (tag HuaweiPods-L2HC).
void info(const char* event, int a, int b);

void note_encoder_rate(uint32_t rate);
void note_preferred_rate(uint32_t rate);
uint32_t preferred_rate();
uint32_t write_req_fail_count();

void set_module_enabled(bool enabled);
bool is_module_enabled();
void try_install();
bool is_stack_installed();
int resolved_symbol_count();
bool is_encoder_bound();
bool install_attempted();
unsigned missing_symbol_mask();
bool hook_api_ready();
const char* image_path();
bool reinitialize_codecs(void* codecs);
void note_l2hc_supports(bool supported);
void note_l2hc_system_supports(bool supported);
void note_l2hc_construct(bool ours);
unsigned init_calls();
int init_last_result();
unsigned l2hc_supports_calls();
unsigned l2hc_supports_true();
unsigned l2hc_sys_supports_calls();
unsigned l2hc_sys_supports_true();
unsigned l2hc_construct_ours();
unsigned l2hc_construct_system();
unsigned l2hc_constructs();
int l2hc_enabled();
unsigned reinit_calls();
unsigned vendor_init_calls();
unsigned vendor_index_calls();
unsigned vendor_valid_calls();

using HookFn = int (*)(void*, void*, void**);
using UnhookFn = int (*)(void*);
int add_hook(void* target, void* replacement, void** backup);
int remove_hook(void* target);

}  // namespace port

void port_codecs(const port::CodecPlugin* const** codecs, size_t* count);
