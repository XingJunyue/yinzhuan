package com.xingjunyue.yinzhuan

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class NcmTest {
    private fun res(n: String) = javaClass.classLoader!!.getResourceAsStream(n)!!.readBytes()

    @Test fun flacWithCoverPadding() {
        val out = ByteArrayOutputStream()
        val info = Ncm.decrypt(ByteArrayInputStream(res("test_flac.ncm")), out)
        assertArrayEquals(res("a.flac"), out.toByteArray())
        assertArrayEquals(res("c.jpg"), info.cover)
        assertEquals("测试歌曲", info.meta.title)
        assertEquals(listOf("音转", "第二人"), info.meta.artists)
        assertEquals("测试专辑", info.meta.album)
        assertEquals("flac", info.meta.format)
    }

    @Test fun noCover() {
        val out = ByteArrayOutputStream()
        val info = Ncm.decrypt(ByteArrayInputStream(res("test_nocover.ncm")), out)
        assertArrayEquals(res("a.flac"), out.toByteArray())
        assertNull(info.cover)
    }

    @Test fun mp3Inside() {
        val out = ByteArrayOutputStream()
        val info = Ncm.decrypt(ByteArrayInputStream(res("test_mp3.ncm")), out)
        val b = out.toByteArray()
        assertTrue(Id3.tagLength(b) > 0 || (b[0].toInt() and 0xFF) == 0xFF)
        assertEquals("mp3", info.meta.format)
    }

    @Test fun rejectsOtherFiles() {
        assertFalse(Ncm.isNcm(res("a.flac")))
        assertTrue(Ncm.isNcm(res("test_flac.ncm")))
    }

    @Test fun flacRetagKeepsAudio() {
        val src = res("a.flac")
        val out = ByteArrayOutputStream()
        FlacTag.retag(ByteArrayInputStream(src), out, listOf("TITLE" to "测试歌曲", "ARTIST" to "音转/第二人"), res("c.jpg"))
        val b = out.toByteArray()
        assertEquals("fLaC", String(b, 0, 4, Charsets.ISO_8859_1))
        val s = String(b, Charsets.UTF_8)
        assertTrue(s.contains("TITLE=测试歌曲"))
        assertTrue(s.contains("image/jpeg"))
        assertArrayEquals(src.copyOfRange(audioStart(src), src.size), b.copyOfRange(audioStart(b), b.size))
    }

    private fun audioStart(b: ByteArray): Int {
        var p = 4
        while (true) {
            val last = (b[p].toInt() and 0x80) != 0
            val len = ((b[p + 1].toInt() and 0xFF) shl 16) or ((b[p + 2].toInt() and 0xFF) shl 8) or (b[p + 3].toInt() and 0xFF)
            p += 4 + len
            if (last) return p
        }
    }
}
