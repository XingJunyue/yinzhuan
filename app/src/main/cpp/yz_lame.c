// Thin wrapper over LAME for the app: 16-bit interleaved PCM in, MP3 bytes out.
#include <stdlib.h>
#include <string.h>
#include "lame.h"
#include "yz_lame.h"

lame_t yz_open(int in_rate, int channels, int out_rate, int kbps) {
    lame_t g = lame_init();
    if (!g) return NULL;
    lame_set_in_samplerate(g, in_rate);
    lame_set_num_channels(g, channels);
    lame_set_out_samplerate(g, out_rate);
    lame_set_mode(g, channels == 1 ? MONO : JOINT_STEREO);
    lame_set_VBR(g, vbr_off);
    lame_set_brate(g, kbps);
    lame_set_quality(g, 2);            // high quality (0 best/slowest, 2 recommended "high")
    lame_set_bWriteVbrTag(g, 0);       // CBR, streamed: no Xing/Info header
    lame_set_write_id3tag_automatic(g, 0); // we write ID3v2.3 ourselves
    if (lame_init_params(g) < 0) { lame_close(g); return NULL; }
    return g;
}

int yz_encode(lame_t g, const short *pcm, int frames, int channels, unsigned char *out, int out_cap) {
    if (channels == 1) return lame_encode_buffer(g, pcm, NULL, frames, out, out_cap);
    return lame_encode_buffer_interleaved(g, (short *)pcm, frames, out, out_cap);
}

int yz_flush(lame_t g, unsigned char *out, int out_cap) { return lame_encode_flush(g, out, out_cap); }

void yz_close(lame_t g) { if (g) lame_close(g); }
