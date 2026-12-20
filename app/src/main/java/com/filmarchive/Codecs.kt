package com.filmarchive

import android.media.MediaCodecList

object Codecs {
    const val HEVC = "video/hevc"
    const val AVC = "video/avc"

    private fun supports(mime: String, w: Int, h: Int, fps: Int): Boolean = try {
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { ci ->
            ci.isEncoder && ci.supportedTypes.any { it.equals(mime, true) } &&
                runCatching {
                    ci.getCapabilitiesForType(mime).videoCapabilities.areSizeAndRateSupported(w, h, fps.toDouble())
                }.getOrDefault(false)
        }
    } catch (e: Exception) { false }

    fun pick(w: Int, h: Int, fps: Int, preferHevc: Boolean): String? {
        val order = if (preferHevc) listOf(HEVC, AVC) else listOf(AVC, HEVC)
        return order.firstOrNull { supports(it, w, h, fps) }
    }
}
