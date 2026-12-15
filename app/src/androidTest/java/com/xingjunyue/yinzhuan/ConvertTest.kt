package com.xingjunyue.yinzhuan

import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class ConvertTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val testCtx = InstrumentationRegistry.getInstrumentation().context

    private fun asset(name: String): Uri {
        val f = File(ctx.cacheDir, name)
        testCtx.assets.open(name).use { i -> f.outputStream().use { i.copyTo(it) } }
        return Uri.fromFile(f)
    }

    private fun check(r: Result): ByteArray {
        val b = r.file.readBytes()
        assertEquals(b.size.toLong(), r.bytes)
        val tagLen = Id3.tagLength(b)
        assertTrue("has ID3", tagLen > 0)
        val head = String(b, 0, tagLen, Charsets.ISO_8859_1)
        assertTrue("cover kept", head.contains("APIC"))
        assertTrue("title kept", indexOf(b, "测试歌曲".toByteArray(Charsets.UTF_16LE)) in 0 until tagLen)
        // first audio frame right after the tag: MPEG-1 Layer III sync
        assertEquals(0xFF, b[tagLen].toInt() and 0xFF)
        assertEquals(0xFA, b[tagLen + 1].toInt() and 0xFE)
        // Android itself can read it back as MP3 with the right length
        val ex = MediaExtractor()
        ex.setDataSource(r.file.path)
        val f = ex.getTrackFormat(0)
        assertEquals("audio/mpeg", f.getString(MediaFormat.KEY_MIME))
        assertEquals(44100, f.getInteger(MediaFormat.KEY_SAMPLE_RATE))
        val dur = f.getLong(MediaFormat.KEY_DURATION)
        assertTrue("duration $dur", dur in 5_800_000..6_300_000)
        ex.release()
        return b
    }

    @Test fun flac96k24bitTo320WithCover() {
        val r = Converter.convert(ctx, asset("test.flac"), File(ctx.cacheDir, "o1"))
        assertEquals(320, r.kbps)
        assertTrue(r.hasCover)
        val b = check(r)
        // 320 kbps, 44.1 kHz: header byte 2 = 0xE0 | pad bit
        assertEquals(0xE0, b[Id3.tagLength(b) + 2].toInt() and 0xFC)
        // ~6 s at 320 kbps ≈ 240 KB of audio
        assertTrue("size ${r.bytes}", r.bytes in 200_000L..300_000L)
        r.file.delete()
    }

    @Test fun flac16bit44k() {
        val r = Converter.convert(ctx, asset("test16.flac"), File(ctx.cacheDir, "o4"))
        assertEquals(320, r.kbps)
        assertTrue("size ${r.bytes}", r.bytes in 200_000L..300_000L)
        r.file.delete()
    }

    @Test fun wav24bit48k() {
        val r = Converter.convert(ctx, asset("test24.wav"), File(ctx.cacheDir, "o5"))
        assertEquals(320, r.kbps)
        val b = r.file.readBytes()
        val t = Id3.tagLength(b)
        assertEquals(0xFF, b[t].toInt() and 0xFF)
        assertTrue("size ${r.bytes}", r.bytes in 200_000L..300_000L)
        r.file.delete()
    }

    private fun meta(f: File): Triple<String?, String?, Boolean> {
        val r = android.media.MediaMetadataRetriever()
        try {
            r.setDataSource(f.absolutePath)
            return Triple(r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_TITLE),
                r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_ARTIST), r.embeddedPicture != null)
        } finally { r.release() }
    }

    @Test fun ncmFlacToLossless() {
        val r = Converter.convertAny(ctx, asset("test_flac.ncm"), File(ctx.cacheDir, "n1"), OutMode.LOSSLESS)
        assertEquals("flac", r.ext); assertEquals("lossless", r.kind)
        assertTrue("dur ${r.durationUs}", r.durationUs in 5_900_000L..6_100_000L)
        val (t, a, pic) = meta(r.file)
        assertEquals("测试歌曲", t); assertTrue("artist $a", a!!.contains("音转")); assertTrue(pic)
        r.file.delete()
    }

    @Test fun ncmFlacToMp3() {
        val r = Converter.convertAny(ctx, asset("test_flac.ncm"), File(ctx.cacheDir, "n2"), OutMode.MP3)
        assertEquals("mp3", r.ext); assertEquals("encoded", r.kind); assertEquals(320, r.kbps)
        val (t, _, pic) = meta(r.file)
        assertEquals("测试歌曲", t); assertTrue(pic)
        r.file.delete()
    }

    @Test fun ncmMp3IsCopied() {
        val r = Converter.convertAny(ctx, asset("test_mp3.ncm"), File(ctx.cacheDir, "n3"), OutMode.LOSSLESS)
        assertEquals("mp3", r.ext); assertEquals("copied", r.kind)
        assertTrue("dur ${r.durationUs}", r.durationUs in 5_800_000L..6_200_000L)
        val (t, _, pic) = meta(r.file)
        assertEquals("测试歌曲", t); assertTrue(pic)
        r.file.delete()
    }

    @Test fun lowersBitrateToFitCap() {
        val cap = 150_000L
        val r = Converter.convert(ctx, asset("test.flac"), File(ctx.cacheDir, "o2"), cap)
        assertTrue("kbps ${r.kbps}", r.kbps < 320)
        assertTrue(r.bytes <= cap)
        check(r)
        r.file.delete()
    }

    @Test fun publishToMusicFolder() {
        val r = Converter.convert(ctx, asset("test.flac"), File(ctx.cacheDir, "o3"))
        val uri = Converter.publish(ctx, r.file, "音转测试")
        ctx.contentResolver.openInputStream(uri)!!.use { assertEquals(r.bytes, it.readBytes().size.toLong()) }
        ctx.contentResolver.delete(uri, null, null)
        r.file.delete()
    }

    private fun indexOf(a: ByteArray, b: ByteArray): Int {
        outer@ for (i in 0..a.size - b.size) { for (j in b.indices) if (a[i + j] != b[j]) continue@outer; return i }
        return -1
    }
}
