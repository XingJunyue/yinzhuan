// FLAC decoding with dr_flac (public domain / MIT-0), reading from a file descriptor.
#define DR_FLAC_IMPLEMENTATION
#define DR_FLAC_NO_STDIO
#define DR_FLAC_NO_OGG
#include <stdlib.h>
#include <unistd.h>
#include <sys/types.h>
#include "dr_flac.h"
#include "yz_lame.h"

typedef struct { int fd; drflac *f; float *tmp; size_t tmpFrames; } yz_flac;

static size_t on_read(void *u, void *buf, size_t n) {
    yz_flac *h = (yz_flac *)u; size_t got = 0;
    while (got < n) {
        ssize_t r = read(h->fd, (char *)buf + got, n - got);
        if (r <= 0) break;
        got += (size_t)r;
    }
    return got;
}
static drflac_bool32 on_seek(void *u, int off, drflac_seek_origin o) {
    yz_flac *h = (yz_flac *)u;
    return lseek(h->fd, off, o == drflac_seek_origin_start ? SEEK_SET : SEEK_CUR) >= 0;
}

yz_flac *yz_flac_open(int fd) {
    yz_flac *h = calloc(1, sizeof *h);
    if (!h) return NULL;
    h->fd = dup(fd);
    lseek(h->fd, 0, SEEK_SET);
    h->f = drflac_open(on_read, on_seek, h, NULL);
    if (!h->f) { close(h->fd); free(h); return NULL; }
    return h;
}
int yz_flac_rate(yz_flac *h) { return (int)h->f->sampleRate; }
int yz_flac_channels(yz_flac *h) { return (int)h->f->channels; }
long long yz_flac_frames(yz_flac *h) { return (long long)h->f->totalPCMFrameCount; }
int yz_flac_bits(yz_flac *h) { return (int)h->f->bitsPerSample; }

/* Reads up to maxFrames frames, keeps at most 2 channels, writes interleaved floats to out (outCh = min(ch,2)). */
long yz_flac_read(yz_flac *h, float *out, long maxFrames) {
    int ch = h->f->channels;
    if (ch <= 2) return (long)drflac_read_pcm_frames_f32(h->f, (drflac_uint64)maxFrames, out);
    if (h->tmpFrames < (size_t)maxFrames) {
        free(h->tmp); h->tmp = malloc(sizeof(float) * ch * maxFrames); h->tmpFrames = h->tmp ? maxFrames : 0;
        if (!h->tmp) return -1;
    }
    long n = (long)drflac_read_pcm_frames_f32(h->f, (drflac_uint64)maxFrames, h->tmp);
    for (long i = 0; i < n; i++) { out[2 * i] = h->tmp[ch * i]; out[2 * i + 1] = h->tmp[ch * i + 1]; }
    return n;
}

void yz_flac_close(yz_flac *h) {
    if (!h) return;
    drflac_close(h->f); close(h->fd); free(h->tmp); free(h);
}

int yz_encode_float(lame_t g, const float *pcm, int frames, int channels, unsigned char *out, int out_cap) {
    if (channels == 1) return lame_encode_buffer_ieee_float(g, pcm, pcm, frames, out, out_cap);
    return lame_encode_buffer_interleaved_ieee_float(g, pcm, frames, out, out_cap);
}
