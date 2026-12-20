package com.filmarchive

import org.junit.Assert.*
import org.junit.Test

class FrameClockTest {
    private fun run(mode: FrameClock.Mode, src: Float, seconds: Int, seed: Long = 1): List<Long> {
        val c = FrameClock(mode, 24f, src, seed)
        val out = ArrayList<Long>()
        val step = (1e9 / src).toLong()
        var t = 5_000_000_000L
        repeat((seconds * src).toInt()) { val p = c.accept(t); if (p >= 0) out.add(p); t += step }
        return out
    }

    @Test fun variableAverageStaysNear24() {
        val o = run(FrameClock.Mode.VARIABLE, 30f, 120)
        val fps = (o.size - 1) * 1e9 / o.last()
        assertEquals(24.0, fps, 0.4)
    }

    @Test fun variableIsMonotonicAndDeterministic() {
        val a = run(FrameClock.Mode.VARIABLE, 30f, 30, 7); val b = run(FrameClock.Mode.VARIABLE, 30f, 30, 7)
        assertEquals(a, b)
        for (i in 1 until a.size) assertTrue(a[i] > a[i - 1])
    }

    @Test fun fixedGridIsExact() {
        val o = run(FrameClock.Mode.FIXED, 30f, 10)
        for (i in 1 until o.size) assertEquals(41_666_666.0, (o[i] - o[i - 1]).toDouble(), 2.0)
    }
}
