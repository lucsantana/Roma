// SPDX-License-Identifier: GPL-3.0-or-later
// Robot 36 timing and FM demodulation adapted from Ahmet Inan's CC0 robot36 (2011).
#pragma once
#include <array>
#include <algorithm>
#include <complex>
#include <cmath>
#include <cstdint>
#include <vector>

namespace Roma {
constexpr int rate = 16000, width = 320, height = 240;
constexpr double pi = 3.14159265358979323846;
inline int clamp(float v) { return std::clamp(int(std::lround(v)), 0, 255); }

inline std::vector<int16_t> robot36(const uint32_t *pixels, int lead) {
    std::vector<int16_t> pcm;
    pcm.reserve(rate * 40);
    double phase = 0;
    auto tone = [&](double hz, int samples) {
        for (int i = 0; i < samples; ++i) {
            pcm.push_back(int16_t(18000 * std::sin(phase)));
            phase = std::fmod(phase + 2 * pi * hz / rate, 2 * pi);
        }
    };
    if (lead) tone(1900, lead * rate / 1000);
    tone(1900, 4800); tone(1200, 160); tone(1900, 4800);
    tone(1200, 480);
    // VIS 8, LSB first, with even parity.
    for (int bit = 0; bit < 8; ++bit) tone((0x88 >> bit) & 1 ? 1100 : 1300, 480);
    tone(1200, 480);
    auto component = [&](int x, int y, int which) {
        auto p = pixels[y * width + x];
        float r = (p >> 16) & 255, g = (p >> 8) & 255, b = p & 255;
        if (!which) return 16 + .256788f*r + .504129f*g + .097906f*b;
        if (which == 1) return 128 + .439216f*r - .367788f*g - .071427f*b;
        return 128 - .148223f*r - .290993f*g + .439216f*b;
    };
    for (int y = 0; y < height; ++y) {
        tone(1200, 144); tone(1500, 48);
        for (int s = 0; s < 1408; ++s)
            tone(1500 + 800 * component(s * width / 1408, y, 0) / 255, 1);
        tone(y % 2 ? 2300 : 1500, 72); tone(1900, 24);
        for (int s = 0; s < 704; ++s) {
            int x = 2 * (s * 160 / 704), even = y & ~1, which = y % 2 ? 2 : 1;
            float c = 0;
            for (int dy = 0; dy < 2; ++dy)
                for (int dx = 0; dx < 2; ++dx) c += component(x + dx, even + dy, which);
            tone(1500 + 800 * c / (4 * 255), 1);
        }
    }
    pcm.insert(pcm.end(), rate / 5, 0);
    return pcm;
}

class Robot36 {
    using C = std::complex<float>;
    std::array<float, 128> ring{};
    std::array<C, 65> control{};
    std::array<C, 33> data{};
    C prevControl{}, prevData{};
    uint64_t position = 0;
    int syncTicks = 0, visTicks = -1, visBits = 0;
    int row = -1, ticks = 0, separator = 0;
    bool armed = false, syncLatch = false, complete = false;
    std::array<std::array<float, width>, 2> luminance{};
    std::array<std::array<float, 160>, 2> chroma{};
    std::array<uint32_t, width * height> image{};

    template<size_t N> static void filter(std::array<C,N>& taps, float carrier, float bandwidth) {
        float sum = 0;
        for (size_t j = 0; j < N; ++j) {
            float x = float(j) - (N - 1) / 2.f;
            float h = x == 0 ? 2 * bandwidth / rate : std::sin(2*pi*bandwidth*x/rate)/(pi*x);
            h *= .54f - .46f * std::cos(2*pi*j/(N-1));
            float phase = 2*pi*carrier*j/rate;
            taps[j] = C(h*std::cos(phase), h*std::sin(phase)); sum += h;
        }
        for (auto& t : taps) t /= sum;
    }
    template<size_t N> C apply(const std::array<C,N>& taps, int delay) {
        C v{};
        for (size_t j = 0; j < N; ++j) v += ring[(position - delay - int(j)) & 127] * taps[j];
        return v;
    }
    void drawPair() {
        if (row < 1 || !(row & 1) || row >= height) return;
        for (int y = row-1; y <= row; ++y) for (int x = 0; x < width; ++x) {
            float l = luminance[y & 1][x] - 16;
            float v = chroma[0][x/2] - 128, u = chroma[1][x/2] - 128;
            image[y*width+x] = 0xff000000u | (clamp(1.164383f*l + 1.596027f*v) << 16)
                | (clamp(1.164383f*l - .391762f*u - .812968f*v) << 8) | clamp(1.164383f*l + 2.017232f*u);
        }
    }
public:
    Robot36() { filter(control, 1200, 200); filter(data, 1900, 800); image.fill(0xff000000); }
    int lines() const { return complete ? height : (row < 0 ? 0 : std::min(row & ~1, height)); }
    const uint32_t *pixels() const { return image.data(); }
    bool feed(int16_t sample) {
        ring[position & 127] = sample / 32768.f;
        C c = apply(control, 0), d = apply(data, 16);
        ++position;
        float cf = std::arg(c * std::conj(prevControl)) * rate / (2*pi);
        float df = std::arg(d * std::conj(prevData)) * rate / (2*pi);
        prevControl = c; prevData = d;
        bool sync = std::abs(c) > .003f && std::abs(c) > std::abs(d) && std::abs(cf-1200) < 55;
        syncTicks = sync ? std::min(syncTicks + 1, 1000) : 0;
        // Detect VIS start, sample its eight bits at their centers, then require VIS 8/parity.
        if (!armed && row < 0) {
            if (syncTicks > 320) { visTicks = 0; visBits = 0; complete = false; }
            if (visTicks >= 0) {
                ++visTicks;
                for (int bit=0; bit<8; ++bit)
                    if (visTicks == 240 + bit*480 && cf < 1200) visBits |= 1 << bit;
                if (visTicks >= 8*480) { armed = visBits == 0x88; visTicks = -1; }
            }
        }
        bool edge = !sync && syncLatch;
        if (syncTicks >= 96) syncLatch = true;
        if (edge) syncLatch = false;
        if (edge && armed && (row < 0 || ticks > 2300)) {
            if (row >= 0) drawPair();
            if (++row == height) { complete = true; armed = false; row = -1; return true; }
            ticks = 0; separator = 0;
        }
        if (row >= 0) {
            if (ticks >= 48 && ticks < 1456) {
                int x = (ticks - 48) * width / 1408;
                luminance[row & 1][x] = std::clamp(255.f * (df-1500)/800, 0.f, 255.f);
            }
            if (ticks >= 1456 && ticks < 1528) separator += df < 1900 ? 1 : -1;
            if (ticks >= 1552 && ticks < 2256) {
                int x = (ticks-1552)*160/704;
                chroma[separator < 0 ? 1 : 0][x] = std::clamp(255.f*(df-1500)/800, 0.f, 255.f);
            }
            // Standard transmitters need not send another sync after the final chroma scan.
            if (row == height - 1 && ticks >= 2256) {
                drawPair(); complete = true; armed = false; row = -1; return true;
            }
            if (++ticks > 2800) { row = -1; armed = false; }
        }
        return false;
    }
};
}
