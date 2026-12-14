package com.xingjunyue.yinzhuan

/** Picks the MP3 bitrate: 320 kbps unless that would push the file over the size cap. */
object Plan {
    const val CAP_BYTES: Long = 45L * 1024 * 1024
    val RATES = intArrayOf(320, 256, 224, 192, 160, 128, 112, 96, 80, 64, 48, 32)

    /** Estimated file size for [kbps] over [durationUs], plus the ID3 tag. 2% headroom for frame padding/rounding. */
    fun estimate(kbps: Int, durationUs: Long, tagBytes: Int): Long =
        (kbps * 1000L / 8 * durationUs / 1_000_000 * 1.02).toLong() + tagBytes + 4096

    fun pick(durationUs: Long, tagBytes: Int, cap: Long = CAP_BYTES, start: Int = 320): Int {
        for (r in RATES) if (r <= start && estimate(r, durationUs, tagBytes) <= cap) return r
        return RATES.last()
    }

    /** Next lower rate after [kbps], or null. */
    fun lower(kbps: Int): Int? = RATES.firstOrNull { it < kbps }

    /** MP3 at these bitrates is 32/44.1/48 kHz. Keep a 48 kHz source as is; everything else (96k, 192k, 88.2k...) becomes 44.1 kHz. */
    fun outRate(inRate: Int): Int = if (inRate == 48000) 48000 else 44100
}
