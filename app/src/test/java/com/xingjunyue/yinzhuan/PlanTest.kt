package com.xingjunyue.yinzhuan

import org.junit.Assert.*
import org.junit.Test

class PlanTest {
    private fun min(m: Double) = (m * 60_000_000).toLong()

    @Test fun normalSongsStay320() {
        assertEquals(320, Plan.pick(min(5.0), 300_000))
        assertEquals(320, Plan.pick(min(15.0), 2_000_000))
    }

    @Test fun longTracksDropJustEnough() {
        val r = Plan.pick(min(25.0), 500_000)
        assertTrue(r < 320)
        assertTrue(Plan.estimate(r, min(25.0), 500_000) <= Plan.CAP_BYTES)
        val higher = Plan.RATES.filter { it > r }.minOrNull()!!
        assertTrue(Plan.estimate(higher, min(25.0), 500_000) > Plan.CAP_BYTES)
    }

    @Test fun outRate() {
        assertEquals(44100, Plan.outRate(96000))
        assertEquals(44100, Plan.outRate(44100))
        assertEquals(48000, Plan.outRate(48000))
        assertEquals(44100, Plan.outRate(192000))
    }

    @Test fun lower() { assertEquals(256, Plan.lower(320)); assertNull(Plan.lower(32)) }
}
