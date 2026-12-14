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
import java.nio.ByteOrder

class ConvertException(msg: String) : Exception(msg)

data class Result(val file: File, val kbps: Int, val bytes: Long, val durationUs: Long, val hasCover: Boolean)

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

    /** Converts [uri] into an MP3 file in [outDir]. Lowers the bitrate only if 320 kbps would exceed [cap]. */
    fun convert(ctx: Context, uri: Uri, outDir: File, cap: Long = Plan.CAP_BYTES, progress: (Float) -> Unit = {}): Result {
        val (tag, hasCover) = buildTag(ctx, uri)
        val probe = MediaExtractor()
        val durationUs = try {
            probe.setDataSource(ctx, uri, null)
            val t = audioTrack(probe) ?: throw ConvertException("文件里没有可读的音轨")
            val f = probe.getTrackFormat(t)
            if (f.containsKey(MediaFormat.KEY_DURATION)) f.getLong(MediaFormat.KEY_DURATION) else 0L
        } finally { probe.release() }

        var kbps = Plan.pick(durationUs, tag.size, cap)
        outDir.mkdirs()
        val out = File(outDir, "yz_${System.nanoTime()}.mp3")
        while (true) {
            encodeOnce(ctx, uri, out, tag, kbps, durationUs, progress)
            if (out.length() <= cap) return Result(out, kbps, out.length(), durationUs, hasCover)
            kbps = Plan.lower(kbps) ?: throw ConvertException("最低码率也超过大小上限")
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
            val dec = try { MediaCodec.createDecoderByType(mime) } catch (e: Exception) { throw ConvertException("手机不支持解码这个格式（$mime）") }
            codec = dec
            dec.configure(inFmt, null, null, 0)
            dec.start()
            sink.write(tag)

            val info = MediaCodec.BufferInfo()
            var inDone = false
            var outDone = false
            var rate = inFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var srcCh = inFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var enc = AudioFormat.ENCODING_PCM_16BIT
            var pcm = ShortArray(0)
            var mp3 = ByteArray(0)
            var lastP = -1
            var nIn = 0; var nOut = 0; var nEmpty = 0; var firstRead = 0

            fun readFormat(f: MediaFormat) {
                rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                srcCh = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                enc = if (f.containsKey(MediaFormat.KEY_PCM_ENCODING)) f.getInteger(MediaFormat.KEY_PCM_ENCODING) else AudioFormat.ENCODING_PCM_16BIT
            }

            while (!outDone) {
                if (!inDone) {
                    val i = dec.dequeueInputBuffer(10_000)
                    if (i >= 0) {
                        val buf = dec.getInputBuffer(i)!!
                        val n = ex.readSampleData(buf, 0)
                        if (nIn == 0) firstRead = n
                        if (n < 0) {
                            dec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true
                        } else {
                            dec.queueInputBuffer(i, 0, n, ex.sampleTime, 0); ex.advance(); nIn++
                        }
                    }
                }
                val o = dec.dequeueOutputBuffer(info, 10_000)
                when {
                    o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> readFormat(dec.outputFormat)
                    o >= 0 -> {
                        if (info.size > 0) nOut++ else nEmpty++
                        if (info.size > 0) {
                            if (lame == 0L) {
                                readFormat(dec.getOutputFormat(o))
                                val ch = if (srcCh >= 2) 2 else 1
                                lame = Lame.open(rate, ch, Plan.outRate(rate), kbps)
                                if (lame == 0L) throw ConvertException("编码器初始化失败（${rate}Hz）")
                            }
                            val ch = if (srcCh >= 2) 2 else 1
                            val buf = dec.getOutputBuffer(o)!!.order(ByteOrder.LITTLE_ENDIAN)
                            buf.position(info.offset); buf.limit(info.offset + info.size)
                            val bps = when (enc) { AudioFormat.ENCODING_PCM_FLOAT, 22 -> 4; 21 -> 3; AudioFormat.ENCODING_PCM_8BIT -> 1; else -> 2 }
                            val frames = info.size / (bps * srcCh)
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
                        }
                        if (durationUs > 0) {
                            val p = (info.presentationTimeUs * 1000 / durationUs).toInt().coerceIn(0, 1000)
                            if (p != lastP) { lastP = p; progress(p / 1000f) }
                        }
                        dec.releaseOutputBuffer(o, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outDone = true
                    }
                }
            }
            if (lame == 0L) throw ConvertException("没有解码出任何声音（$mime in=$nIn first=$firstRead out=$nOut empty=$nEmpty codec=${dec.name}）")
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
    fun publish(ctx: Context, file: File, name: String): Uri {
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, "$name.mp3")
            put(MediaStore.Audio.Media.MIME_TYPE, "audio/mpeg")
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
