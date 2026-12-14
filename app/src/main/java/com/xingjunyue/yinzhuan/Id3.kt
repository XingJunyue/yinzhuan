package com.xingjunyue.yinzhuan

import java.io.ByteArrayOutputStream

/** Minimal ID3v2.3 writer: text frames in UTF-16 (so Chinese/Japanese titles survive) and front cover (APIC). */
class Id3 {
    private val frames = ByteArrayOutputStream()

    fun text(id: String, value: String?): Id3 {
        val v = value?.trim().orEmpty()
        if (v.isEmpty()) return this
        val body = ByteArrayOutputStream()
        body.write(1) // UTF-16 with BOM
        body.write(byteArrayOf(0xFF.toByte(), 0xFE.toByte()))
        body.write(v.toByteArray(Charsets.UTF_16LE))
        body.write(byteArrayOf(0, 0))
        frame(id, body.toByteArray())
        return this
    }

    fun cover(image: ByteArray?): Id3 {
        if (image == null || image.isEmpty()) return this
        val mime = mimeOf(image)
        val body = ByteArrayOutputStream()
        body.write(0) // ISO-8859-1 for mime/description
        body.write(mime.toByteArray(Charsets.ISO_8859_1)); body.write(0)
        body.write(3) // front cover
        body.write(0) // empty description
        body.write(image)
        frame("APIC", body.toByteArray())
        return this
    }

    private fun frame(id: String, body: ByteArray) {
        frames.write(id.toByteArray(Charsets.ISO_8859_1))
        val n = body.size
        frames.write(byteArrayOf((n ushr 24).toByte(), (n ushr 16).toByte(), (n ushr 8).toByte(), n.toByte()))
        frames.write(byteArrayOf(0, 0))
        frames.write(body)
    }

    fun build(): ByteArray {
        val f = frames.toByteArray()
        if (f.isEmpty()) return ByteArray(0)
        val pad = 512
        val size = f.size + pad
        val out = ByteArrayOutputStream()
        out.write("ID3".toByteArray(Charsets.ISO_8859_1))
        out.write(byteArrayOf(3, 0, 0))
        out.write(byteArrayOf(((size shr 21) and 0x7F).toByte(), ((size shr 14) and 0x7F).toByte(),
            ((size shr 7) and 0x7F).toByte(), (size and 0x7F).toByte()))
        out.write(f)
        out.write(ByteArray(pad))
        return out.toByteArray()
    }

    companion object {
        fun mimeOf(b: ByteArray): String = when {
            b.size > 8 && b[0] == 0x89.toByte() && b[1] == 'P'.code.toByte() -> "image/png"
            b.size > 3 && b[0] == 'G'.code.toByte() && b[1] == 'I'.code.toByte() -> "image/gif"
            b.size > 12 && b[8] == 'W'.code.toByte() && b[9] == 'E'.code.toByte() -> "image/webp"
            else -> "image/jpeg"
        }

        /** Size of the whole tag (header + body) if [b] starts with an ID3v2 header, else 0. */
        fun tagLength(b: ByteArray): Int {
            if (b.size < 10 || b[0] != 'I'.code.toByte() || b[1] != 'D'.code.toByte() || b[2] != '3'.code.toByte()) return 0
            val s = ((b[6].toInt() and 0x7F) shl 21) or ((b[7].toInt() and 0x7F) shl 14) or
                ((b[8].toInt() and 0x7F) shl 7) or (b[9].toInt() and 0x7F)
            return s + 10
        }
    }
}
