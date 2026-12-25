#include "factory.h"

#include "codec_object.h"
#include "port_api.h"

namespace port {
namespace {
thread_local Factory* active_factory = nullptr;
}

bool Factory::initialize(void* codecs) {
    Factory* previous = active_factory;
    active_factory = this;
    for (size_t i = 0; i < kMaxCodecs; ++i) collision_[i] = constructed_[i] = false;
    const bool result = callbacks_.initialize_system(codecs);
    active_factory = previous;
    for (size_t i = 0; i < kMaxCodecs; ++i) {
        constructed_[i] = result && constructed_[i];
    }
    return result;
}

bool Factory::supports(int32_t index) {
    const bool supported = callbacks_.system_supports(index);
    const int position = codec_position(index);
    if (position < 0) return supported;
    if (!is_module_enabled() || active_factory != this) {
        note_l2hc_supports(false);
        return supported;
    }
    collision_[position] = supported;
    note_l2hc_supports(true);
    note_l2hc_system_supports(supported);
    return true;
}

void Factory::construct_extension(void* storage, int32_t index, bool source) {
    const int position = codec_position(index);
    if (!is_module_enabled() || active_factory != this || position < 0) {
        note_l2hc_construct(false);
        callbacks_.construct_system_extension(storage, index, source);
        return;
    }
    // Always build our codec for this slot, even when the stock stack reports the index as
    // supported (ColorOS 17 on MTK marks slot 17 as taken; falling back to the stock codec
    // there left L2HC out of the selectable capability list).
    note_l2hc_construct(true);
    callbacks_.construct_base(storage, *codec_at(position));
    *static_cast<const CodecTable**>(storage) = &tables_[position];
    static_cast<uint8_t*>(storage)[codec_object::kIsSource] = 1;
    constructed_[position] = tables_[position].init(storage);
}

bool Factory::constructed(int32_t index) const {
    const int position = codec_position(index);
    return position >= 0 && constructed_[position];
}

}  // namespace port
