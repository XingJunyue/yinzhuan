#pragma once
#include "lame.h"
lame_t yz_open(int in_rate, int channels, int out_rate, int kbps);
int yz_encode(lame_t g, const short *pcm, int frames, int channels, unsigned char *out, int out_cap);
int yz_flush(lame_t g, unsigned char *out, int out_cap);
void yz_close(lame_t g);
