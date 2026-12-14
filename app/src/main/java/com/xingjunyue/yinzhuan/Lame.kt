package com.xingjunyue.yinzhuan

/** JNI bridge to LAME (libmp3lame 3.100, LGPL). */
object Lame {
    init { System.loadLibrary("yzlame") }
    @JvmStatic external fun open(inRate: Int, channels: Int, outRate: Int, kbps: Int): Long
    /** pcm = interleaved 16-bit; frames = samples per channel. Returns bytes in out, < 0 on error. */
    @JvmStatic external fun encode(handle: Long, pcm: ShortArray, frames: Int, channels: Int, out: ByteArray): Int
    @JvmStatic external fun flush(handle: Long, out: ByteArray): Int
    @JvmStatic external fun close(handle: Long)
}
