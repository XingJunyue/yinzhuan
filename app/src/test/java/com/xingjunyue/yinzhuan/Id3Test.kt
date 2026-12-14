package com.xingjunyue.yinzhuan

import org.junit.Assert.*
import org.junit.Test

class Id3Test {
    @Test fun headerAndSize() {
        val cover = ByteArray(5000) { (it % 251).toByte() }.also { it[0] = 0xFF.toByte(); it[1] = 0xD8.toByte() }
        val tag = Id3().text("TIT2", "灰白色").text("TPE1", "泽玥").cover(cover).build()
        assertEquals("ID3", String(tag, 0, 3, Charsets.ISO_8859_1))
        assertEquals(3, tag[3].toInt())
        assertEquals(tag.size, Id3.tagLength(tag))
        val s = String(tag, Charsets.ISO_8859_1)
        assertTrue(s.contains("TIT2")); assertTrue(s.contains("APIC")); assertTrue(s.contains("image/jpeg"))
        // title stored as UTF-16LE with BOM
        val title = "灰白色".toByteArray(Charsets.UTF_16LE)
        assertTrue(indexOf(tag, byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + title) > 0)
        // syncsafe bytes never have the high bit set
        for (i in 6..9) assertEquals(0, tag[i].toInt() and 0x80)
    }

    @Test fun emptyTagIsEmpty() { assertEquals(0, Id3().text("TIT2", "  ").cover(null).build().size) }

    @Test fun mime() {
        assertEquals("image/png", Id3.mimeOf(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 0, 0, 0, 0, 0)))
        assertEquals("image/jpeg", Id3.mimeOf(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0, 0)))
    }

    private fun indexOf(a: ByteArray, b: ByteArray): Int {
        outer@ for (i in 0..a.size - b.size) { for (j in b.indices) if (a[i + j] != b[j]) continue@outer; return i }
        return -1
    }
}
