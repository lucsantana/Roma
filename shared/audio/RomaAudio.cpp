// SPDX-License-Identifier: GPL-3.0-or-later
#include "include/RomaAudio.h"
#include <algorithm>
#include <cassert>
#include <cstring>
#include <memory>
#include <new>
#include "vendor/rattlegram/encoder.hh"
#include "vendor/rattlegram/decoder.hh"
#include "Robot36.hh"

namespace {
constexpr int block = 2880;
struct Receiver {
    std::unique_ptr<Decoder<16000>> text;
    std::unique_ptr<Roma::Robot36> image;
    std::array<int16_t, block> buffer{};
    std::array<uint8_t, 170> message{};
    int used = 0, length = 0;
    explicit Receiver(bool sstv) {
        if (sstv) image = std::make_unique<Roma::Robot36>();
        else text = std::make_unique<Decoder<16000>>();
    }
};
}
extern "C" {
void *roma_audio_create(int sstv) { try { return new Receiver(sstv != 0); } catch (...) { return nullptr; } }
void roma_audio_destroy(void *p) { delete static_cast<Receiver *>(p); }
int roma_audio_feed(void *p, const int16_t *samples, int count) {
    if (!p || !samples || count < 0 || count > 16000) return 0;
    auto& r = *static_cast<Receiver *>(p);
    bool received = false;
    for (int i = 0; i < count; ++i) {
        if (r.image) { received |= r.image->feed(samples[i]); continue; }
        r.buffer[r.used++] = samples[i];
        if (r.used != block) continue;
        r.used = 0;
        if (!r.text->feed(r.buffer.data(), block, 0)) continue;
        if (r.text->process() == STATUS_DONE && r.text->fetch(r.message.data()) >= 0) {
            r.length = 170;
            while (r.length && r.message[r.length - 1] == 0) --r.length;
            received = r.length > 0;
        }
    }
    return received;
}
int roma_audio_text(void *p, uint8_t *out, int capacity) {
    if (!p || !out) return 0;
    auto& r = *static_cast<Receiver *>(p);
    if (!r.text || capacity < r.length) return 0;
    std::memcpy(out, r.message.data(), r.length);
    return r.length;
}
int roma_audio_image(void *p, uint32_t *out, int capacity) {
    if (!p || !out || capacity < Roma::width * Roma::height) return 0;
    auto& r = *static_cast<Receiver *>(p);
    if (!r.image) return 0;
    std::memcpy(out, r.image->pixels(), Roma::width * Roma::height * sizeof(uint32_t));
    return Roma::width * Roma::height;
}
int roma_audio_lines(void *p) {
    if (!p) return 0;
    auto& r = *static_cast<Receiver *>(p);
    return r.image ? r.image->lines() : 0;
}
int roma_audio_encode_text(const uint8_t *text, int count, int leading, int16_t *pcm, int capacity) {
    if (!text || !pcm || count < 1 || count > 170 || leading < 0 || leading > 2000 ||
        std::find(text, text + count, 0) != text + count) return -1;
    try {
        auto encoder = std::make_unique<Encoder<16000>>();
        std::array<uint8_t, 170> payload{};
        std::copy(text, text + count, payload.begin());
        int noise = (leading + 179) / 180;
        if (capacity < (7 + noise) * block) return -1;
        encoder->configure(payload.data(), reinterpret_cast<const int8_t *>("ROMA"), 1500, noise, false);
        std::array<int16_t, block> buffer{};
        int n = 0;
        while (encoder->produce(buffer.data(), 0)) {
            if (n + block > capacity) return -1;
            std::copy(buffer.begin(), buffer.end(), pcm + n); n += block;
        }
        return n;
    } catch (...) { return -1; }
}
int roma_audio_encode_sstv(const uint32_t *argb, int count, int leading, int16_t *pcm, int capacity) {
    if (!argb || !pcm || count != Roma::width * Roma::height || leading < 0 || leading > 2000 || capacity < 40 * Roma::rate) return -1;
    try {
        auto audio = Roma::robot36(argb, leading);
        if (audio.size() > size_t(capacity)) return -1;
        std::copy(audio.begin(), audio.end(), pcm);
        return int(audio.size());
    } catch (...) { return -1; }
}
}
