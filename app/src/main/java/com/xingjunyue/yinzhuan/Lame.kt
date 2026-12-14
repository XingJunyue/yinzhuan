package com.xingjunyue.yinzhuan

/** JNI bridge to LAME (libmp3lame 3.100, LGPL). */
object Lame {
    init { System.loadLibrary("yzlame") }
    @JvmStatic external fun open(inRate: Int, channels: Int, outRate: Int, kbps: Int): Long
    /** pcm = interleaved 16-bit; frames = samples per channel. Returns bytes in out, < 0 on error. */
    @JvmStatic external fun encode(handle: Long, pcm: ShortArray, frames: Int, channels: Int, out: ByteArray): Int
    @JvmStatic external fun flush(handle: Long, out: ByteArray): Int
    @JvmStatic external fun close(handle: Long)
    /** pcm = interleaved float in [-1, 1]. */
    @JvmStatic external fun encodeFloat(handle: Long, pcm: FloatArray, frames: Int, channels: Int, out: ByteArray): Int

    // FLAC via dr_flac. The fd is dup'ed natively; the caller may close its own copy.
    @JvmStatic external fun flacOpen(fd: Int): Long
    /** info = [rate, channels, bits, totalFrames] */
    @JvmStatic external fun flacInfo(handle: Long, info: LongArray)
    /** Reads up to maxFrames frames as interleaved float, at most 2 channels. Returns frames read (0 at end). */
    @JvmStatic external fun flacRead(handle: Long, out: FloatArray, maxFrames: Int): Int
    @JvmStatic external fun flacClose(handle: Long)
}
