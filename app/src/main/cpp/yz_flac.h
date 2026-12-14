#pragma once
#include "lame.h"
typedef struct yz_flac_s yz_flac_opaque;
void *yz_flac_open(int fd);
int yz_flac_rate(void *h);
int yz_flac_channels(void *h);
long long yz_flac_frames(void *h);
int yz_flac_bits(void *h);
long yz_flac_read(void *h, float *out, long maxFrames);
void yz_flac_close(void *h);
int yz_encode_float(lame_t g, const float *pcm, int frames, int channels, unsigned char *out, int out_cap);
