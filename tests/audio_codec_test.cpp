// SPDX-License-Identifier: GPL-3.0-or-later
#include "../shared/audio/include/RomaAudio.h"
#include <array>
#include <cassert>
#include <cstdio>
#include <cstring>
#include <vector>
#include <string>
#include <cmath>

int main() {
    std::vector<int16_t> pcm(42*16000);
    const char *message = "ROMA: ola mundo!";
    int n = roma_audio_encode_text((const uint8_t *)message, int(strlen(message)), 0, pcm.data(), int(pcm.size()));
    assert(n == 20160);
    void *rx = roma_audio_create(0); assert(rx);
    bool got = false;
    // Independent chunk sizes exercise streaming boundaries; include receive latency tail.
    for (int i=0; i<n+16000; i+=137) got |= roma_audio_feed(rx, pcm.data()+i, 137);
    std::array<uint8_t,170> out{};
    assert(got && roma_audio_text(rx, out.data(), out.size()) == strlen(message));
    assert(memcmp(out.data(),message,strlen(message)) == 0);
    roma_audio_destroy(rx);
    // Long payload uses a different upstream FEC mode; test noise and arbitrary chunking.
    std::string full(170, 'x');
    n=roma_audio_encode_text(reinterpret_cast<const uint8_t*>(full.data()),170,1080,pcm.data(),pcm.size());
    assert(n==37440);
    uint32_t random=42;
    for(int i=0;i<n;++i) {
        random=random*1664525u+1013904223u;
        pcm[i]=int16_t(pcm[i]+int((random>>24)&255)-128);
    }
    std::fill(pcm.begin()+n,pcm.end(),0);
    rx=roma_audio_create(0); got=false;
    for(int i=0;i<n+8000;i+=137) got|=roma_audio_feed(rx,pcm.data()+i,137);
    assert(got && roma_audio_text(rx,out.data(),170)==170);
    assert(std::memcmp(out.data(),full.data(),170)==0);
    roma_audio_destroy(rx);
    // One receiver must deliver five consecutive native messages in order.
    for (int vox : {0, 1080}) {
        rx = roma_audio_create(0);
        assert(rx);
        std::vector<std::string> parts;
        std::vector<int16_t> stream(431, 0);
        for (int i = 1; i <= 5; ++i) {
            parts.push_back(std::to_string(i) + "/5 " + std::string(155, char('a' + i)));
            const auto &part = parts.back();
            n = roma_audio_encode_text(reinterpret_cast<const uint8_t*>(part.data()), part.size(), vox, pcm.data(), pcm.size());
            assert(n > 0);
            stream.insert(stream.end(), pcm.begin(), pcm.begin() + n);
        }
        stream.resize(stream.size() + 16000);
        std::vector<std::string> received;
        for (size_t i = 0; i < stream.size(); i += 137) {
            if (roma_audio_feed(rx, stream.data() + i, std::min<size_t>(137, stream.size() - i))) {
                const int length = roma_audio_text(rx, out.data(), out.size());
                received.emplace_back(reinterpret_cast<const char*>(out.data()), length);
            }
        }
        assert(received == parts);
        roma_audio_destroy(rx);
    }
    assert(roma_audio_encode_text((const uint8_t *)"a\0b",3,0,pcm.data(),pcm.size()) == -1);
    assert(roma_audio_encode_text((const uint8_t *)message,171,0,pcm.data(),pcm.size()) == -1);
    assert(roma_audio_encode_sstv(nullptr,0,0,pcm.data(),pcm.size()) == -1);

    std::vector<uint32_t> image(320*240);
    for(int y=0;y<240;++y) for(int x=0;x<320;++x)
        image[y*320+x]=0xff000000u | ((x<160?220u:40u)<<16) | ((y<120?180u:60u)<<8) | 90u;
    n=roma_audio_encode_sstv(image.data(),image.size(),0,pcm.data(),pcm.size());
    assert(n == 593760); // VIS header + 36 seconds of image + 200 ms tail; no extra line sync.
    std::fill(pcm.begin()+n,pcm.end(),0);
    rx=roma_audio_create(1); assert(rx); got=false;
    for(int i=0;i<n+8000;i+=137) got |= roma_audio_feed(rx,pcm.data()+i,137);
    std::vector<uint32_t> decoded(image.size());
    assert(got && roma_audio_image(rx,decoded.data(),decoded.size()) == image.size());
    double error=0;
    for(int y=8;y<232;++y) for(int x=8;x<312;++x) for(int shift: {0,8,16})
        error+=std::abs(int((image[y*320+x]>>shift)&255)-int((decoded[y*320+x]>>shift)&255));
    error/=224*304*3;
    printf("Robot36 mean channel error: %.2f\n",error);
    assert(error < 18);
    roma_audio_destroy(rx);
    rx=roma_audio_create(1); got=false;
    std::fill(pcm.begin(),pcm.end(),0);
    for(int i=0;i<16000;i+=137) got|=roma_audio_feed(rx,pcm.data()+i,137);
    assert(!got && roma_audio_lines(rx)==0);
    roma_audio_destroy(rx);
    puts("Audio codec streaming checks passed");
}
