// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once
#include <stdint.h>
#ifdef __cplusplus
extern "C" {
#endif
// All audio is 16 kHz mono PCM16. A receiver belongs to one serial audio worker.
void *roma_audio_create(int sstv);
void roma_audio_destroy(void *receiver);
// Returns 1 for a decoded frame, 0 otherwise; failures never produce a message.
int roma_audio_feed(void *receiver, const int16_t *samples, int count);
int roma_audio_text(void *receiver, uint8_t *text, int capacity);
int roma_audio_image(void *receiver, uint32_t *argb, int capacity);
int roma_audio_lines(void *receiver);
// Return sample count, or -1 for invalid input/capacity. Leading tone wakes VOX.
int roma_audio_encode_text(const uint8_t *text, int count, int leading_ms, int16_t *pcm, int capacity);
int roma_audio_encode_sstv(const uint32_t *argb, int count, int leading_ms, int16_t *pcm, int capacity);
#ifdef __cplusplus
}
#endif
