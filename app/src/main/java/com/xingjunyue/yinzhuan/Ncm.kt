package com.xingjunyue.yinzhuan

import org.json.JSONObject
import java.io.DataInputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

/**
 * NetEase Cloud Music .ncm container: an AES-wrapped RC4-style key, AES-wrapped JSON metadata,
 * an embedded cover image, then the original FLAC/MP3 bytes XOR-ed with a 256-byte key stream.
 */
object Ncm {
    private val MAGIC = "CTENFDAM".toByteArray(Charsets.ISO_8859_1)
    private val CORE_KEY = hex("687A4852416D736F356B496E62617857")
    private val META_KEY = hex("2331346C6A6B5F215C5D2630553C2728")

    class Meta(val title: String?, val artists: List<String>, val album: String?, val format: String?)
    class Info(val meta: Meta, val cover: ByteArray?, val audioBytes: Long)

    fun isNcm(head: ByteArray): Boolean = head.size >= 8 && (0 until 8).all { head[it] == MAGIC[it] }

    /** Reads an .ncm stream and writes the decrypted original audio to [out]. */
    fun decrypt(input: InputStream, out: OutputStream): Info {
        val ins = DataInputStream(input.buffered(1 shl 16))
        val magic = ByteArray(8); ins.readFully(magic)
        if (!isNcm(magic)) throw ConvertException("不是有效的 NCM 文件")
        ins.readFully(ByteArray(2))

        // Key
        val keyData = ByteArray(u32(ins).also { if (it <= 0 || it > 4096) throw ConvertException("NCM 密钥长度异常") })
        ins.readFully(keyData)
        for (i in keyData.indices) keyData[i] = (keyData[i].toInt() xor 0x64).toByte()
        val keyPlain = aes(CORE_KEY, keyData)
        if (keyPlain.size <= 17) throw ConvertException("NCM 密钥解不开")
        val key = keyPlain.copyOfRange(17, keyPlain.size) // drop "neteasecloudmusic"
        val stream = keyStream(key)

        // Metadata (optional)
        var meta = Meta(null, emptyList(), null, null)
        val metaLen = u32(ins)
        if (metaLen > 0) {
            val m = ByteArray(metaLen); ins.readFully(m)
            meta = runCatching { parseMeta(m) }.getOrDefault(meta)
        }

        ins.readFully(ByteArray(5))
        // [cover frame length][cover length][cover][frame padding]
        val frame = u32(ins)
        val coverLen = u32(ins)
        if (coverLen > 64 shl 20) throw ConvertException("NCM 封面长度异常")
        val cover = ByteArray(coverLen).also { ins.readFully(it) }
        val head = ByteArray(4)
        val headN = readUpTo(ins, head)
        val pad = frame.toLong() - coverLen
        val src: InputStream = if (pad > 0 && !(headN == 4 && looksAudio(head, stream))) {
            skipFully(ins, pad - headN)
            ins
        } else java.io.SequenceInputStream(head.copyOf(headN).inputStream(), ins)

        // Audio
        val buf = ByteArray(1 shl 16)
        var pos = 0L
        while (true) {
            val r = src.read(buf)
            if (r < 0) break
            for (i in 0 until r) buf[i] = (buf[i].toInt() xor stream[((pos + i) and 0xFF).toInt()].toInt()).toByte()
            out.write(buf, 0, r)
            pos += r
        }
        if (pos == 0L) throw ConvertException("NCM 里没有音频数据")
        return Info(meta, cover.takeIf { it.isNotEmpty() }, pos)
    }

    private fun looksAudio(h: ByteArray, ks: ByteArray): Boolean {
        val d = ByteArray(4) { (h[it].toInt() xor ks[it].toInt()).toByte() }
        val t = String(d, Charsets.ISO_8859_1)
        return t == "fLaC" || t.startsWith("ID3") || ((d[0].toInt() and 0xFF) == 0xFF && (d[1].toInt() and 0xE0) == 0xE0)
    }

    private fun readUpTo(ins: InputStream, b: ByteArray): Int {
        var n = 0
        while (n < b.size) { val r = ins.read(b, n, b.size - n); if (r < 0) break; n += r }
        return n
    }

    /** Key stream byte for audio offset k is ks[k and 0xFF]. */
    fun keyStream(key: ByteArray): ByteArray {
        val box = IntArray(256) { it }
        var j = 0
        for (i in 0 until 256) {
            j = (box[i] + j + (key[i % key.size].toInt() and 0xFF)) and 0xFF
            val t = box[i]; box[i] = box[j]; box[j] = t
        }
        return ByteArray(256) { k ->
            val jj = (k + 1) and 0xFF
            box[(box[jj] + box[(box[jj] + jj) and 0xFF]) and 0xFF].toByte()
        }
    }

    private fun parseMeta(m: ByteArray): Meta {
        for (i in m.indices) m[i] = (m[i].toInt() xor 0x63).toByte()
        val b64 = String(m, Charsets.ISO_8859_1).substringAfter(":") // "163 key(Don't modify):"
        val plain = String(aes(META_KEY, Base64.getDecoder().decode(b64.trim())), Charsets.UTF_8)
        val o = JSONObject(plain.substringAfter(":")) // "music:" or "dj:"
        val music = if (o.has("mainMusic")) o.getJSONObject("mainMusic") else o
        val artists = mutableListOf<String>()
        music.optJSONArray("artist")?.let { arr ->
            for (i in 0 until arr.length()) {
                val e = arr.opt(i)
                val name = when (e) {
                    is org.json.JSONArray -> e.optString(0)
                    is JSONObject -> e.optString("name")
                    else -> e?.toString()
                }
                if (!name.isNullOrBlank()) artists += name
            }
        }
        return Meta(music.optString("musicName").ifBlank { null }, artists, music.optString("album").ifBlank { null },
            music.optString("format").ifBlank { null })
    }

    private fun aes(key: ByteArray, data: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/ECB/PKCS5Padding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"))
        return c.doFinal(data)
    }

    private fun u32(ins: DataInputStream): Int = Integer.reverseBytes(ins.readInt()).also {
        if (it < 0) throw ConvertException("NCM 结构异常")
    }

    private fun skipFully(ins: InputStream, n: Long) {
        var left = n
        while (left > 0) {
            val k = ins.skip(left)
            if (k <= 0) { if (ins.read() < 0) throw EOFException(); left-- } else left -= k
        }
    }

    private fun hex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}
