// 作者：LostMyMind
#include "l2c_echo_state.h"

#include <string.h>

namespace l2hc {
namespace echo {

State::State() : has_conn_bd_(false), recent_neg_(nullptr), own_n_(0), req_total_(0), rsp_total_(0) {
    memset(links_, 0, sizeof(links_));
    memset(conn_bd_, 0, sizeof(conn_bd_));
    memset(own_, 0, sizeof(own_));
    for (size_t i = 0; i < kTxRing; ++i) own_[i].crc = 0xFFFF;
}

bool State::bd_eq(const uint8_t* a, const uint8_t* b) {
    return a && b && memcmp(a, b, 6) == 0;
}

void State::note_connected_bd(const uint8_t* bd) {
    if (!bd) return;
    memcpy(conn_bd_, bd, 6);
    has_conn_bd_ = true;
}

const uint8_t* State::resolve_bd(const uint8_t* guess) const {
    return has_conn_bd_ ? conn_bd_ : guess;
}

Link* State::link(const uint8_t* bd, bool create, uint32_t now_ms, void* lcb) {
    if (!bd) return nullptr;
    Link* free_slot = nullptr;
    Link* oldest = nullptr;
    for (size_t i = 0; i < kMaxLinks; ++i) {
        Link* l = &links_[i];
        if (l->used && bd_eq(l->bd, bd)) {
            if (now_ms - l->last_ms > kIdleMs) {
                memset(l, 0, sizeof(*l));
                l->used = true;
                memcpy(l->bd, bd, 6);
                if (recent_neg_ == l) recent_neg_ = nullptr;
            }
            l->last_ms = now_ms;
            if (lcb) l->lcb = lcb;
            return l;
        }
        if (!l->used && !free_slot) free_slot = l;
        if (l->used && (!oldest || l->last_ms < oldest->last_ms)) oldest = l;
    }
    if (!create) return nullptr;
    Link* l = free_slot ? free_slot : oldest;
    if (!l) return nullptr;
    memset(l, 0, sizeof(*l));
    l->used = true;
    memcpy(l->bd, bd, 6);
    l->last_ms = now_ms;
    l->lcb = lcb;
    return l;
}

void State::reset_handshake(const uint8_t* bd) {
    if (!bd) return;
    Link* lk = nullptr;
    for (size_t i = 0; i < kMaxLinks; ++i) {
        if (links_[i].used && bd_eq(links_[i].bd, bd)) {
            lk = &links_[i];
            break;
        }
    }
    if (!lk) return;
    // 保留槽位、bd、last_ms：这不是会话过期，而是同一副耳机的物理重连。
    // 不能调用 link(bd,false,0)，那会被 kIdleMs 判成过期并清掉整个槽位。
    lk->seen = false;
    lk->sent_sdp = false;
    lk->got_sdp = false;
    lk->negotiated = false;
    memset(&lk->peer, 0, sizeof(lk->peer));
    memset(lk->sids, 0, sizeof(lk->sids));
    lk->sid_n = 0;
    lk->cap_asks = 0;
    lk->cap_acked = false;
    lk->sent_desc = false;
    lk->sent_caps = false;
    memset(lk->caps, 0, sizeof(lk->caps));
    lk->has_caps = false;
    lk->req = 0;
    lk->rsp = 0;
    lk->lcb = nullptr;
    if (recent_neg_ == lk) recent_neg_ = nullptr;
}

bool State::negotiated_recent() const {
    return recent_neg_ && recent_neg_->used && recent_neg_->negotiated;
}

bool State::negotiated(const uint8_t* bd) const {
    for (size_t i = 0; i < kMaxLinks; ++i) {
        const Link& l = links_[i];
        if (l.used && l.negotiated && bd_eq(l.bd, bd)) return true;
    }
    return false;
}

bool State::any_seen() const {
    for (size_t i = 0; i < kMaxLinks; ++i)
        if (links_[i].used && links_[i].seen) return true;
    return false;
}
bool State::any_sent_sdp() const {
    for (size_t i = 0; i < kMaxLinks; ++i)
        if (links_[i].used && links_[i].sent_sdp) return true;
    return false;
}
bool State::any_got_sdp() const {
    for (size_t i = 0; i < kMaxLinks; ++i)
        if (links_[i].used && links_[i].got_sdp) return true;
    return false;
}
bool State::any_negotiated() const {
    for (size_t i = 0; i < kMaxLinks; ++i)
        if (links_[i].used && links_[i].negotiated) return true;
    return false;
}
bool State::any_sent_caps() const {
    for (size_t i = 0; i < kMaxLinks; ++i)
        if (links_[i].used && links_[i].sent_caps) return true;
    return false;
}
bool State::any_has_caps() const {
    for (size_t i = 0; i < kMaxLinks; ++i)
        if (links_[i].used && links_[i].has_caps) return true;
    return false;
}

bool State::any_cap_acked() const {
    for (size_t i = 0; i < kMaxLinks; ++i)
        if (links_[i].used && links_[i].cap_acked) return true;
    return false;
}
bool State::any_sent_desc() const {
    for (size_t i = 0; i < kMaxLinks; ++i)
        if (links_[i].used && links_[i].sent_desc) return true;
    return false;
}
bool State::any_sid9() const {
    for (size_t i = 0; i < kMaxLinks; ++i) {
        if (!links_[i].used) continue;
        for (uint8_t j = 0; j < links_[i].sid_n; ++j)
            if (links_[i].sids[j] == 9) return true;
    }
    return false;
}
bool State::any_sid9_with_ack() const {
    for (size_t i = 0; i < kMaxLinks; ++i) {
        if (!links_[i].used || !links_[i].cap_acked) continue;
        for (uint8_t j = 0; j < links_[i].sid_n; ++j)
            if (links_[i].sids[j] == 9) return true;
    }
    return false;
}
unsigned State::active_links() const {
    unsigned n = 0;
    for (size_t i = 0; i < kMaxLinks; ++i)
        if (links_[i].used) ++n;
    return n;
}
Link* State::find_desc_pending() {
    for (size_t i = 0; i < kMaxLinks; ++i) {
        if (!links_[i].used || links_[i].sent_desc) continue;
        for (uint8_t j = 0; j < links_[i].sid_n; ++j)
            if (links_[i].sids[j] == 9) return &links_[i];
    }
    return nullptr;
}
unsigned State::max_cap_asks() const {
    unsigned m = 0;
    for (size_t i = 0; i < kMaxLinks; ++i)
        if (links_[i].used && links_[i].cap_asks > m) m = links_[i].cap_asks;
    return m;
}
int State::caps_hex(char* out, size_t cap) const {
    if (!out || cap < 3) return 0;
    static const char kHex[] = "0123456789abcdef";
    for (size_t i = 0; i < kMaxLinks; ++i) {
        if (!links_[i].used || !links_[i].has_caps) continue;
        int pos = 0;
        for (size_t b = 0; b < sizeof(links_[i].caps) && static_cast<size_t>(pos + 2) < cap; ++b) {
            out[pos++] = kHex[(links_[i].caps[b] >> 4) & 0xF];
            out[pos++] = kHex[links_[i].caps[b] & 0xF];
        }
        out[pos] = '\0';
        return pos;
    }
    out[0] = '\0';
    return 0;
}

void State::note_tx(const uint8_t* frame, size_t len) {
    if (!frame || len == 0) return;
    size_t slot = own_n_ % kTxRing;
    own_[slot].crc = crc16(frame, len);
    own_[slot].len = static_cast<uint16_t>(len);
    ++own_n_;
}

bool State::is_own_echo(const uint8_t* frame, size_t len) {
    if (!frame || len == 0) return false;
    uint16_t c = crc16(frame, len);
    size_t limit = own_n_ < kTxRing ? own_n_ : kTxRing;
    for (size_t i = 0; i < limit; ++i) {
        size_t slot = i % kTxRing;
        if (own_[slot].len == len && own_[slot].crc == c) {
            own_[slot].len = 0;
            own_[slot].crc = 0xFFFF;  // 消费掉：绝不重复吞
            return true;
        }
    }
    return false;
}

void State::note_negotiated(Link* lk) {
    if (lk) recent_neg_ = lk;
}

bool note_sids(Link* lk, const uint8_t* value, size_t vl) {
    if (!lk || !value || vl == 0 || vl > 10) return false;
    memcpy(lk->sids, value, vl);
    lk->sid_n = static_cast<uint8_t>(vl);
    for (size_t i = 0; i < vl; ++i) {
        if (value[i] == 9) return true;
    }
    return false;
}

}  // namespace echo
}  // namespace l2hc
