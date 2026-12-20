package com.filmarchive

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.SurfaceTexture
import android.hardware.camera2.*
import android.os.Handler
import android.os.HandlerThread
import android.util.Range
import android.util.Size
import android.view.Surface

class LensInfo(val id: String, val chars: CameraCharacteristics, val label: String) {
    val orientation: Int = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
    private val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
    val sizes: List<Size> = map?.getOutputSizes(SurfaceTexture::class.java)?.toList() ?: emptyList()
    val fpsRanges: List<Range<Int>> = chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)?.toList() ?: emptyList()
    private val caps: Set<Int> = chars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)?.toSet() ?: emptySet()
    val manualSensor = caps.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR)
    val rawCapable = caps.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_RAW)
    val isoRange: Range<Int>? = chars.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
    val expRange: Range<Long>? = chars.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
    val minFocus: Float = chars.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
    val wbModes: IntArray = chars.get(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES) ?: intArrayOf()
    val ois: Boolean = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)
        ?.contains(CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON) == true
    val realtimeTimestamps: Boolean = chars.get(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE) ==
        CameraMetadata.SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME

    fun supports(w: Int, h: Int, fps: Int): Boolean {
        val s = sizes.firstOrNull { it.width == w && it.height == h } ?: return false
        val d = map?.getOutputMinFrameDuration(SurfaceTexture::class.java, s) ?: 0L
        return d <= 0 || d <= 1_000_000_000L / fps + 1_000_000L
    }
}

class Plan(val key: String, val fps: Float, val src: Range<Int>, val mode: FrameClock.Mode, val native: Boolean)

class CamSettings(
    val plan: Plan, val shutterAngle: Float = 0f, val iso: Int = 0, val wb: Int = 0,
    val focusManual: Boolean = false, val focus: Float = 0f
)

class Meta(val exposureNs: Long?, val iso: Int?, val focusDiopters: Float?, val frameDurNs: Long?, val skewNs: Long?)

class CameraController(ctx: Context) {
    private val mgr = ctx.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private val thread = HandlerThread("film-cam").apply { start() }
    private val handler = Handler(thread.looper)
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var lens: LensInfo? = null
    private var surface: Surface? = null
    @Volatile var meta = Meta(null, null, null, null, null)

    companion object {
        val FPS_KEYS = listOf("18", "20", "23.976", "24", "25", "30", "48", "50", "60", "24 MECH")
        val WB_NAMES = listOf("AUTO", "DAYLIGHT", "CLOUDY", "TUNGSTEN", "FLUORESCENT")
        val WB_MODES = intArrayOf(
            CameraMetadata.CONTROL_AWB_MODE_AUTO, CameraMetadata.CONTROL_AWB_MODE_DAYLIGHT,
            CameraMetadata.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT, CameraMetadata.CONTROL_AWB_MODE_INCANDESCENT,
            CameraMetadata.CONTROL_AWB_MODE_FLUORESCENT)
    }

    fun enumerate(): List<LensInfo> {
        val out = ArrayList<LensInfo>()
        for (id in mgr.cameraIdList) {
            val ch = mgr.getCameraCharacteristics(id)
            if (ch.get(CameraCharacteristics.LENS_FACING) != CameraCharacteristics.LENS_FACING_BACK) continue
            val caps = ch.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: continue
            if (!caps.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_BACKWARD_COMPATIBLE)) continue
            val fl = ch.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()
            val ps = ch.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
            val label = if (fl != null && ps != null) {
                val eq = fl * 43.27f / Math.hypot(ps.width.toDouble(), ps.height.toDouble()).toFloat()
                "${Math.round(eq)}mm eq (id $id)"
            } else "Camera $id"
            val li = LensInfo(id, ch, label)
            if (li.sizes.isNotEmpty()) out.add(li)
        }
        return out
    }

    /** 4K and 1080p stream sizes the camera AND a hardware encoder both support at >= 24 fps. */
    fun sizeOptions(l: LensInfo): List<Size> {
        val out = ArrayList<Size>()
        for ((w, h) in listOf(3840 to 2160, 1920 to 1080)) {
            if (l.supports(w, h, 24) && Codecs.pick(w, h, 24, true) != null) out.add(Size(w, h))
        }
        return out
    }

    /** Plans how to realise the requested frame rate; null = not reliably possible on this lens/size. */
    fun planFor(l: LensInfo, size: Size, key: String): Plan? {
        val mech = key.endsWith("MECH")
        val target = if (mech) 24f else key.toFloat()
        val fixed = l.fpsRanges.filter { it.lower == it.upper }.sortedBy { it.upper }
        fun ok(r: Range<Int>) = l.supports(size.width, size.height, r.upper)
        if (!mech && target == Math.round(target).toFloat()) {
            fixed.firstOrNull { it.upper == target.toInt() && ok(it) }?.let {
                return Plan(key, target, it, FrameClock.Mode.PASSTHROUGH, true)
            }
        }
        val minSrc = if (mech) 25 else Math.ceil(target.toDouble()).toInt()
        val src = fixed.firstOrNull { it.upper >= minSrc && ok(it) }
            ?: l.fpsRanges.filter { it.upper >= minSrc && ok(it) }.maxByOrNull { it.lower } ?: return null
        val m = if (mech) FrameClock.Mode.VARIABLE else FrameClock.Mode.FIXED
        return Plan(key, target, src, m, false)
    }

    private val captureCb = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(s: CameraCaptureSession, r: CaptureRequest, res: TotalCaptureResult) {
            meta = Meta(
                res.get(CaptureResult.SENSOR_EXPOSURE_TIME), res.get(CaptureResult.SENSOR_SENSITIVITY),
                res.get(CaptureResult.LENS_FOCUS_DISTANCE), res.get(CaptureResult.SENSOR_FRAME_DURATION),
                res.get(CaptureResult.SENSOR_ROLLING_SHUTTER_SKEW))
        }
    }

    @SuppressLint("MissingPermission")
    fun open(l: LensInfo, surf: Surface, s: CamSettings, onReady: () -> Unit, fail: (String) -> Unit) {
        lens = l; surface = surf
        mgr.openCamera(l.id, object : CameraDevice.StateCallback() {
            override fun onOpened(c: CameraDevice) {
                device = c
                try {
                    @Suppress("DEPRECATION")
                    c.createCaptureSession(listOf(surf), object : CameraCaptureSession.StateCallback() {
                        override fun onConfigured(sess: CameraCaptureSession) { session = sess; apply(s); onReady() }
                        override fun onConfigureFailed(sess: CameraCaptureSession) { fail("Capture session failed") }
                    }, handler)
                } catch (e: Exception) { fail(e.message ?: "Session error") }
            }
            override fun onDisconnected(c: CameraDevice) { c.close(); device = null }
            override fun onError(c: CameraDevice, e: Int) { c.close(); device = null; fail("Camera error $e") }
        }, handler)
    }

    @Synchronized
    fun apply(s: CamSettings) {
        val dev = device ?: return; val sess = session ?: return
        val l = lens ?: return; val surf = surface ?: return
        try {
            val b = dev.createCaptureRequest(CameraDevice.TEMPLATE_RECORD)
            b.addTarget(surf)
            b.set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO)
            b.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, s.plan.src)
            b.set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_OFF)
            if (l.ois) b.set(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE, CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON)
            val awb = WB_MODES[s.wb.coerceIn(0, WB_MODES.size - 1)]
            if (l.wbModes.contains(awb)) b.set(CaptureRequest.CONTROL_AWB_MODE, awb)
            if (s.focusManual && l.minFocus > 0f) {
                b.set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_OFF)
                b.set(CaptureRequest.LENS_FOCUS_DISTANCE, s.focus.coerceIn(0f, 1f) * l.minFocus)
            } else b.set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO)

            val srcDur = 1_000_000_000L / s.plan.src.upper
            if (l.manualSensor && (s.shutterAngle > 0f || s.iso > 0)) {
                b.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF)
                val angle = if (s.shutterAngle > 0f) s.shutterAngle else 180f
                var exp = (angle / 360.0 / s.plan.fps * 1e9).toLong()
                exp = minOf(exp, srcDur)  // exposure cannot exceed the source frame duration
                l.expRange?.let { exp = exp.coerceIn(it.lower, it.upper) }
                var iso = if (s.iso > 0) s.iso else 400
                l.isoRange?.let { iso = iso.coerceIn(it.lower, it.upper) }
                b.set(CaptureRequest.SENSOR_EXPOSURE_TIME, exp)
                b.set(CaptureRequest.SENSOR_SENSITIVITY, iso)
                b.set(CaptureRequest.SENSOR_FRAME_DURATION, srcDur)
            } else b.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_ON)
            sess.setRepeatingRequest(b.build(), captureCb, handler)
        } catch (e: Exception) { /* camera closing */ }
    }

    fun close() {
        try { session?.close() } catch (_: Exception) {}
        try { device?.close() } catch (_: Exception) {}
        session = null; device = null
    }
}
