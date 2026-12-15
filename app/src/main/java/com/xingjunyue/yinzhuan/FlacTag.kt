package com.xingjunyue.yinzhuan

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.InputStream
import java.io.OutputStream

/** Rewrites a FLAC stream's tags: replaces VORBIS_COMMENT (and PICTURE when a cover is given), keeps the audio untouched. */
object FlacTag {
    fun retag(input: InputStream, out: OutputStream, fields: List<Pair<String, String>>, cover: ByteArray?) {
        val ins = DataInputStream(input.buffered(1 shl 16))
        var head = ByteArray(4); ins.readFully(head)
        if (head[0] == 'I'.code.toByte() && head[1] == 'D'.code.toByte() && head[2] == '3'.code.toByte()) {
            val rest = ByteArray(6); ins.readFully(rest)
            val len = Id3.tagLength(head + rest) - 10
            ins.readFully(ByteArray(len))
            head = ByteArray(4); ins.readFully(head)
        }
        if (String(head, Charsets.ISO_8859_1) != "fLaC") throw ConvertException("不是有效的 FLAC")
        val keep = mutableListOf<Pair<Int, ByteArray>>()
        var oldComment: ByteArray? = null
        while (true) {
            val h = ins.readInt()
            val last = (h ushr 31) == 1
            val type = (h ushr 24) and 0x7F
            val len = h and 0xFFFFFF
            val body = ByteArray(len); ins.readFully(body)
            when (type) {
                4 -> oldComment = body
                6 -> if (cover == null) keep += type to body
                1 -> {}
                else -> keep += type to body
            }
            if (last) break
        }
        if (keep.isEmpty() || keep[0].first != 0) throw ConvertException("FLAC 缺少 STREAMINFO")
        val blocks = keep.toMutableList()
        blocks.add(1, 4 to comment(fields, oldComment))
        if (cover != null) blocks += 6 to picture(cover)
        blocks += 1 to ByteArray(1024)
        out.write("fLaC".toByteArray(Charsets.ISO_8859_1))
        blocks.forEachIndexed { i, (type, body) ->
            val lastBit = if (i == blocks.size - 1) 0x80 else 0
            out.write(lastBit or type)
            out.write(byteArrayOf((body.size ushr 16).toByte(), (body.size ushr 8).toByte(), body.size.toByte()))
            out.write(body)
        }
        ins.copyTo(out, 1 shl 16)
    }

    private fun le32(o: ByteArrayOutputStream, v: Int) { o.write(v); o.write(v ushr 8); o.write(v ushr 16); o.write(v ushr 24) }
    private fun be32(o: ByteArrayOutputStream, v: Int) { o.write(v ushr 24); o.write(v ushr 16); o.write(v ushr 8); o.write(v) }

    /** New fields win; old fields with other keys are kept. */
    private fun comment(fields: List<Pair<String, String>>, old: ByteArray?): ByteArray {
        val newKeys = fields.map { it.first.uppercase() }.toSet()
        val all = mutableListOf<String>()
        old?.let { runCatching {
            var p = 0
            fun r32(): Int { val v = (old[p].toInt() and 0xFF) or ((old[p + 1].toInt() and 0xFF) shl 8) or ((old[p + 2].toInt() and 0xFF) shl 16) or ((old[p + 3].toInt() and 0xFF) shl 24); p += 4; return v }
            p += r32()
            repeat(r32()) {
                val n = r32(); val s = String(old, p, n, Charsets.UTF_8); p += n
                if (s.substringBefore('=').uppercase() !in newKeys) all += s
            }
        } }
        fields.forEach { (k, v) -> if (v.isNotBlank()) all += "${k.uppercase()}=${v.trim()}" }
        val o = ByteArrayOutputStream()
        val vendor = "yinzhuan".toByteArray()
        le32(o, vendor.size); o.write(vendor)
        le32(o, all.size)
        all.forEach { val b = it.toByteArray(Charsets.UTF_8); le32(o, b.size); o.write(b) }
        return o.toByteArray()
    }

    private fun picture(img: ByteArray): ByteArray {
        val o = ByteArrayOutputStream()
        val mime = Id3.mimeOf(img).toByteArray(Charsets.ISO_8859_1)
        be32(o, 3)
        be32(o, mime.size); o.write(mime)
        be32(o, 0)
        be32(o, 0); be32(o, 0); be32(o, 0); be32(o, 0)
        be32(o, img.size); o.write(img)
        return o.toByteArray()
    }
}
