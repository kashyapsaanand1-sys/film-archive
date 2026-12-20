package com.filmarchive

import java.util.Random

/**
 * Decides which camera frames are encoded and with what presentation timestamp (ns, relative to the first frame).
 * PASSTHROUGH: camera already runs at the target rate; PTS = real sensor time.
 * FIXED: select frames nearest to a fixed grid; PTS = grid time (no duplication).
 * VARIABLE: like FIXED but the grid spacing follows a seeded, mean-reverting random walk in [23,25] fps around 24.
 */
class FrameClock(private val mode: Mode, private val targetFps: Float, private val srcFps: Float, seed: Long) {
    enum class Mode { PASSTHROUGH, FIXED, VARIABLE }

    private val rnd = Random(seed)
    private var start = -1L
    private var next = 0L
    private var last = -1L
    private var cur = targetFps
    var emitted = 0L
        private set
    val startNs: Long get() = start

    private fun interval(): Long {
        if (mode == Mode.VARIABLE) {
            val avg = if (next > 0) emitted * 1e9f / next else targetFps
            cur += (rnd.nextGaussian() * 0.18 - 0.08 * (cur - targetFps)).toFloat() + (targetFps - avg) * 0.05f
            cur = cur.coerceIn(23f, 25f)
        }
        return (1e9 / cur).toLong()
    }

    /** @return PTS in ns to encode this frame with, or -1 to skip it. */
    fun accept(tsNs: Long): Long {
        if (start < 0) {
            start = tsNs; last = 0; emitted = 1
            if (mode != Mode.PASSTHROUGH) next = interval()
            return 0
        }
        val rel = tsNs - start
        if (mode == Mode.PASSTHROUGH) {
            val p = if (rel <= last) last + 1000 else rel
            last = p; emitted++; return p
        }
        val tol = (0.5e9 / srcFps).toLong()
        if (rel + tol < next) return -1
        val pts = next
        val step = interval()
        next += step
        if (rel - pts > 3 * step) next = rel + step // source stalled: resync, never burst-duplicate
        last = pts; emitted++
        return pts
    }
}
