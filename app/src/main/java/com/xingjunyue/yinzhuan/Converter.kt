package com.xingjunyue.yinzhuan

import android.content.ContentValues
import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class ConvertException(msg: String) : Exception(msg)

data class Result(
    val file: File, val kbps: Int, val bytes: Long, val durationUs: Long, val hasCover: Boolean,
    val ext: String = "mp3",
    /** "encoded" = made by LAME, "copied" = original MP3 kept, "lossless" = original FLAC kept */
    val kind: String = "encoded",
    val fromNcm: Boolean = false,
)

enum class OutMode { MP3, LOSSLESS }

/** Decodes any audio Android can read (FLAC, WAV, ALAC/M4A, OGG, MP3...) and encodes MP3 with LAME. */
object Converter {

    fun displayName(ctx: Context, uri: Uri): String {
        var name: String? = null
        if (uri.scheme == "content") runCatching {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) name = c.getString(0)
            }
        }
        if (name == null) name = uri.lastPathSegment?.substringAfterLast('/')
        return name ?: "audio"
    }

    fun baseName(display: String): String {
        val dot = display.lastIndexOf('.')
        return (if (dot > 0) display.substring(0, dot) else display).replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "audio" }
    }

    private fun buildTag(ctx: Context, uri: Uri): Pair<ByteArray, Boolean> {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(ctx, uri)
            val pic = runCatching { r.embeddedPicture }.getOrNull()
            fun m(k: Int) = runCatching { r.extractMetadata(k) }.getOrNull()
            val year = (m(MediaMetadataRetriever.METADATA_KEY_YEAR) ?: m(MediaMetadataRetriever.METADATA_KEY_DATE))?.take(4)
                ?.takeIf { it.all(Char::isDigit) }
            val tag = Id3()
                .text("TIT2", m(MediaMetadataRetriever.METADATA_KEY_TITLE))
                .text("TPE1", m(MediaMetadataRetriever.METADATA_KEY_ARTIST))
                .text("TALB", m(MediaMetadataRetriever.METADATA_KEY_ALBUM))
                .text("TPE2", m(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST))
                .text("TCON", m(MediaMetadataRetriever.METADATA_KEY_GENRE))
                .text("TRCK", m(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER))
                .text("TPOS", m(MediaMetadataRetriever.METADATA_KEY_DISC_NUMBER))
                .text("TYER", year)
                .cover(pic)
                .build()
            tag to (pic != null && pic.isNotEmpty())
        } catch (e: Exception) {
            ByteArray(0) to false
        } finally {
            runCatching { r.release() }
        }
    }

    /** True if the file is FLAC (optionally behind an ID3v2 tag). */
    fun isFlac(ctx: Context, uri: Uri): Boolean = runCatching {
        ctx.contentResolver.openInputStream(uri)!!.use { ins ->
            val head = ByteArray(10)
            if (ins.readNBytesCompat(head) < 4) return@use false
            var skip = Id3.tagLength(head)
            if (skip > 0) {
                var left = (skip - 10).toLong()
                while (left > 0) { val k = ins.skip(left); if (k <= 0) break; left -= k }
                val m = ByteArray(4)
                ins.readNBytesCompat(m) == 4 && String(m, Charsets.ISO_8859_1) == "fLaC"
            } else String(head, 0, 4, Charsets.ISO_8859_1) == "fLaC"
        }
    }.getOrDefault(false)

    private fun java.io.InputStream.readNBytesCompat(b: ByteArray): Int {
        var n = 0
        while (n < b.size) { val r = read(b, n, b.size - n); if (r < 0) break; n += r }
        return n
    }

    private class FlacInfo(val rate: Int, val channels: Int, val bits: Int, val frames: Long)

    private fun <T> withFlac(ctx: Context, uri: Uri, block: (Long, FlacInfo) -> T): T {
        val pfd = ctx.contentResolver.openFileDescriptor(uri, "r") ?: throw ConvertException("打不开文件")
        pfd.use {
            val h = Lame.flacOpen(it.fd)
            if (h == 0L) throw ConvertException("FLAC 文件损坏或不支持")
            try {
                val a = LongArray(4); Lame.flacInfo(h, a)
                return block(h, FlacInfo(a[0].toInt(), a[1].toInt(), a[2].toInt(), a[3]))
            } finally { Lame.flacClose(h) }
        }
    }

    /** Converts [uri] into an MP3 file in [outDir]. Lowers the bitrate only if 320 kbps would exceed [cap]. */
    fun convert(ctx: Context, uri: Uri, outDir: File, cap: Long = Plan.CAP_BYTES, tagOverride: Pair<ByteArray, Boolean>? = null,
                progress: (Float) -> Unit = {}): Result {
        val (tag, hasCover) = tagOverride ?: buildTag(ctx, uri)
        val flac = isFlac(ctx, uri)
        val durationUs = if (flac) withFlac(ctx, uri) { _, i -> if (i.rate > 0) i.frames * 1_000_000 / i.rate else 0L }
        else {
            val probe = MediaExtractor()
            try {
                probe.setDataSource(ctx, uri, null)
                val t = audioTrack(probe) ?: throw ConvertException("文件里没有可读的音轨")
                val f = probe.getTrackFormat(t)
                if (f.containsKey(MediaFormat.KEY_DURATION)) f.getLong(MediaFormat.KEY_DURATION) else 0L
            } finally { probe.release() }
        }

        var kbps = Plan.pick(durationUs, tag.size, cap)
        outDir.mkdirs()
        val out = File(outDir, "yz_${System.nanoTime()}.mp3")
        while (true) {
            if (flac) encodeFlac(ctx, uri, out, tag, kbps, progress)
            else encodeOnce(ctx, uri, out, tag, kbps, durationUs, progress)
            if (out.length() <= cap) return Result(out, kbps, out.length(), durationUs, hasCover)
            kbps = Plan.lower(kbps) ?: throw ConvertException("最低码率也超过大小上限")
        }
    }

    private fun encodeFlac(ctx: Context, uri: Uri, out: File, tag: ByteArray, kbps: Int, progress: (Float) -> Unit) =
        withFlac(ctx, uri) { h, info ->
            if (info.rate <= 0 || info.channels <= 0) throw ConvertException("FLAC 信息不完整")
            val ch = if (info.channels >= 2) 2 else 1
            val lame = Lame.open(info.rate, ch, Plan.outRate(info.rate), kbps)
            if (lame == 0L) throw ConvertException("编码器初始化失败（${info.rate}Hz）")
            val block = 8192
            val pcm = FloatArray(block * 2)
            val mp3 = ByteArray((block * 1.25 + 7200).toInt())
            var done = 0L
            var lastP = -1
            try {
                BufferedOutputStream(FileOutputStream(out), 1 shl 16).use { sink ->
                    sink.write(tag)
                    while (true) {
                        val n = Lame.flacRead(h, pcm, block)
                        if (n <= 0) break
                        val m = Lame.encodeFloat(lame, pcm, n, ch, mp3)
                        if (m < 0) throw ConvertException("编码出错（$m）")
                        sink.write(mp3, 0, m)
                        done += n
                        if (info.frames > 0) {
                            val p = (done * 1000 / info.frames).toInt().coerceIn(0, 1000)
                            if (p != lastP) { lastP = p; progress(p / 1000f) }
                        }
                    }
                    if (done == 0L) throw ConvertException("没有解码出任何声音")
                    val m = Lame.flush(lame, mp3)
                    if (m > 0) sink.write(mp3, 0, m)
                }
            } finally { Lame.close(lame) }
            progress(1f)
        }

    fun isNcm(ctx: Context, uri: Uri): Boolean = runCatching {
        ctx.contentResolver.openInputStream(uri)!!.use { val h = ByteArray(8); it.readNBytesCompat(h) == 8 && Ncm.isNcm(h) }
    }.getOrDefault(false)

    /** Any input: .ncm is unwrapped first; everything else goes to MP3. */
    fun convertAny(ctx: Context, uri: Uri, outDir: File, mode: OutMode, cap: Long = Plan.CAP_BYTES, progress: (Float) -> Unit = {}): Result =
        if (isNcm(ctx, uri)) convertNcm(ctx, uri, outDir, mode, cap, progress) else convert(ctx, uri, outDir, cap, null, progress)

    fun convertNcm(ctx: Context, uri: Uri, outDir: File, mode: OutMode, cap: Long = Plan.CAP_BYTES, progress: (Float) -> Unit = {}): Result {
        outDir.mkdirs()
        val raw = File(outDir, "ncm_${System.nanoTime()}.raw")
        try {
            val info = (ctx.contentResolver.openInputStream(uri) ?: throw ConvertException("打不开文件")).use { ins ->
                BufferedOutputStream(FileOutputStream(raw), 1 shl 16).use { Ncm.decrypt(ins, it) }
            }
            progress(0.05f)
            val head = ByteArray(10)
            raw.inputStream().use { it.readNBytesCompat(head) }
            val innerFlac = isFlac(ctx, Uri.fromFile(raw))
            val looksMp3 = Id3.tagLength(head) > 0 || ((head[0].toInt() and 0xFF) == 0xFF && (head[1].toInt() and 0xE0) == 0xE0)
            if (!innerFlac && !looksMp3) throw ConvertException("NCM 解出来的不是 FLAC 或 MP3")
            val m = info.meta
            val artist = m.artists.joinToString("/")
            val cover = info.cover

            if (innerFlac && mode == OutMode.LOSSLESS) {
                val out = File(outDir, "yz_${System.nanoTime()}.flac")
                raw.inputStream().use { ins -> BufferedOutputStream(FileOutputStream(out), 1 shl 16).use { o ->
                    FlacTag.retag(ins, o, listOf("TITLE" to (m.title ?: ""), "ARTIST" to artist, "ALBUM" to (m.album ?: "")), cover)
                } }
                val dur = withFlac(ctx, Uri.fromFile(out)) { _, i -> if (i.rate > 0) i.frames * 1_000_000 / i.rate else 0L }
                progress(1f)
                return Result(out, 0, out.length(), dur, cover != null, "flac", "lossless", true)
            }

            val tag = Id3().text("TIT2", m.title).text("TPE1", artist).text("TALB", m.album).cover(cover).build()
            if (innerFlac) {
                return convert(ctx, Uri.fromFile(raw), outDir, cap, tag to (cover != null)) { p -> progress(0.05f + p * 0.95f) }
                    .copy(fromNcm = true)
            }
            // Inner MP3: keep the original audio, just swap in our tag.
            val out = File(outDir, "yz_${System.nanoTime()}.mp3")
            raw.inputStream().use { ins ->
                val skip = Id3.tagLength(head).toLong()
                var left = skip
                while (left > 0) { val k = ins.skip(left); if (k <= 0) break; left -= k }
                BufferedOutputStream(FileOutputStream(out), 1 shl 16).use { o -> o.write(tag); ins.copyTo(o, 1 shl 16) }
            }
            val r = MediaMetadataRetriever()
            val (dur, kbps) = try {
                r.setDataSource(out.absolutePath)
                val d = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                val b = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toIntOrNull() ?: 0
                (d * 1000) to ((b + 500) / 1000)
            } catch (e: Exception) { 0L to 0 } finally { runCatching { r.release() } }
            if (mode == OutMode.MP3 && out.length() > cap) {
                try {
                    return convert(ctx, Uri.fromFile(out), outDir, cap, tag to (cover != null)) { p -> progress(0.05f + p * 0.95f) }
                        .copy(fromNcm = true)
                } finally { out.delete() }
            }
            progress(1f)
            return Result(out, kbps, out.length(), dur, cover != null, "mp3", "copied", true)
        } finally {
            raw.delete()
        }
    }

    private fun audioTrack(ex: MediaExtractor): Int? {
        for (i in 0 until ex.trackCount) {
            if (ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) return i
        }
        return null
    }

    private fun encodeOnce(ctx: Context, uri: Uri, out: File, tag: ByteArray, kbps: Int, durationUs: Long, progress: (Float) -> Unit) {
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
        var lame = 0L
        val sink = BufferedOutputStream(FileOutputStream(out), 1 shl 16)
        try {
            ex.setDataSource(ctx, uri, null)
            val track = audioTrack(ex) ?: throw ConvertException("文件里没有可读的音轨")
            ex.selectTrack(track)
            val inFmt = ex.getTrackFormat(track)
            val mime = inFmt.getString(MediaFormat.KEY_MIME)!!
            sink.write(tag)

            var rate = inFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var srcCh = inFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var enc = if (inFmt.containsKey(MediaFormat.KEY_PCM_ENCODING)) inFmt.getInteger(MediaFormat.KEY_PCM_ENCODING) else AudioFormat.ENCODING_PCM_16BIT
            var pcm = ShortArray(0)
            var mp3 = ByteArray(0)
            var lastP = -1

            fun readFormat(f: MediaFormat) {
                rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                srcCh = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                enc = if (f.containsKey(MediaFormat.KEY_PCM_ENCODING)) f.getInteger(MediaFormat.KEY_PCM_ENCODING) else AudioFormat.ENCODING_PCM_16BIT
            }

            fun emit(buf: ByteBuffer, size: Int, timeUs: Long) {
                if (size <= 0) return
                buf.order(ByteOrder.LITTLE_ENDIAN)
                val ch = if (srcCh >= 2) 2 else 1
                if (lame == 0L) {
                    lame = Lame.open(rate, ch, Plan.outRate(rate), kbps)
                    if (lame == 0L) throw ConvertException("编码器初始化失败（${rate}Hz）")
                }
                val bps = when (enc) { AudioFormat.ENCODING_PCM_FLOAT, 22 -> 4; 21 -> 3; AudioFormat.ENCODING_PCM_8BIT -> 1; else -> 2 }
                val frames = size / (bps * srcCh)
                if (pcm.size < frames * ch) pcm = ShortArray(frames * ch)
                var w = 0
                for (fIdx in 0 until frames) {
                    for (c in 0 until srcCh) {
                        val s: Int = when (enc) {
                            AudioFormat.ENCODING_PCM_FLOAT -> (buf.float.coerceIn(-1f, 1f) * 32767f).toInt()
                            22 -> buf.int shr 16
                            21 -> { buf.get(); val b1 = buf.get().toInt() and 0xFF; val b2 = buf.get().toInt(); (b2 shl 8) or b1 }
                            AudioFormat.ENCODING_PCM_8BIT -> ((buf.get().toInt() and 0xFF) - 128) shl 8
                            else -> buf.short.toInt()
                        }
                        if (c < ch) pcm[w++] = s.toShort()
                    }
                }
                val need = (frames * 1.25 + 7200).toInt()
                if (mp3.size < need) mp3 = ByteArray(need)
                val n = Lame.encode(lame, pcm, frames, ch, mp3)
                if (n < 0) throw ConvertException("编码出错（$n）")
                sink.write(mp3, 0, n)
                if (durationUs > 0) {
                    val p = (timeUs * 1000 / durationUs).toInt().coerceIn(0, 1000)
                    if (p != lastP) { lastP = p; progress(p / 1000f) }
                }
            }

            if (mime == MediaFormat.MIMETYPE_AUDIO_RAW) {
                // Already PCM (e.g. WAV): read straight from the extractor, no decoder needed.
                val cap = maxOf(if (inFmt.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) inFmt.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) else 0, 1 shl 20)
                val buf = ByteBuffer.allocateDirect(cap)
                while (true) {
                    buf.clear()
                    val n = ex.readSampleData(buf, 0)
                    if (n < 0) break
                    buf.position(0); buf.limit(n)
                    emit(buf, n, ex.sampleTime)
                    ex.advance()
                }
            } else {
                val dec = try { MediaCodec.createDecoderByType(mime) } catch (e: Exception) { throw ConvertException("手机不支持解码这个格式（$mime）") }
                codec = dec
                dec.configure(inFmt, null, null, 0)
                dec.start()
                val info = MediaCodec.BufferInfo()
                var inDone = false
                var outDone = false
                while (!outDone) {
                    if (!inDone) {
                        val i = dec.dequeueInputBuffer(10_000)
                        if (i >= 0) {
                            val buf = dec.getInputBuffer(i)!!
                            val n = ex.readSampleData(buf, 0)
                            if (n < 0) {
                                dec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true
                            } else {
                                dec.queueInputBuffer(i, 0, n, ex.sampleTime, 0); ex.advance()
                            }
                        }
                    }
                    val o = dec.dequeueOutputBuffer(info, 10_000)
                    when {
                        o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> readFormat(dec.outputFormat)
                        o >= 0 -> {
                            if (info.size > 0) {
                                if (lame == 0L) readFormat(dec.getOutputFormat(o))
                                val buf = dec.getOutputBuffer(o)!!
                                buf.position(info.offset); buf.limit(info.offset + info.size)
                                emit(buf, info.size, info.presentationTimeUs)
                            }
                            dec.releaseOutputBuffer(o, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outDone = true
                        }
                    }
                }
            }
            if (lame == 0L) throw ConvertException("没有解码出任何声音")
            if (mp3.size < 7200) mp3 = ByteArray(7200)
            val n = Lame.flush(lame, mp3)
            if (n > 0) sink.write(mp3, 0, n)
            progress(1f)
        } finally {
            runCatching { sink.close() }
            if (lame != 0L) Lame.close(lame)
            runCatching { codec?.stop() }; runCatching { codec?.release() }
            ex.release()
        }
    }

    /** Copies a finished MP3 into Music/音转 so music players see it. Returns its content Uri. */
    fun publish(ctx: Context, file: File, name: String, ext: String = "mp3"): Uri {
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, "$name.$ext")
            put(MediaStore.Audio.Media.MIME_TYPE, if (ext == "flac") "audio/flac" else "audio/mpeg")
            put(MediaStore.Audio.Media.RELATIVE_PATH, Environment.DIRECTORY_MUSIC + "/音转")
            put(MediaStore.Audio.Media.IS_PENDING, 1)
        }
        val cr = ctx.contentResolver
        val uri = cr.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values) ?: throw ConvertException("无法写入音乐文件夹")
        try {
            cr.openOutputStream(uri)!!.use { o -> file.inputStream().use { it.copyTo(o, 1 shl 16) } }
            cr.update(uri, ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            cr.delete(uri, null, null); throw e
        }
        return uri
    }
}
