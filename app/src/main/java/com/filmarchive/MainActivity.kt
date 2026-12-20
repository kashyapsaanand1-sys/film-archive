package com.filmarchive

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.os.*
import android.util.Size
import android.view.*
import android.widget.*
import java.util.Locale

class MainActivity : Activity(), SurfaceHolder.Callback {
    private lateinit var cam: CameraController
    private var renderer: GlRenderer? = null
    private lateinit var sv: SurfaceView
    private lateinit var gateOverlay: GateOverlay
    private lateinit var hud: TextView
    private lateinit var recBtn: RecButton
    private lateinit var root: FrameLayout
    private var navigationOverlay: View? = null
    private var onHome = true
    private val chips = LinkedHashMap<String, TextView>()
    private val ui = Handler(Looper.getMainLooper())

    private var lenses: List<LensInfo> = emptyList()
    private var surfaceReady = false
    private var permsOk = false
    private var audioOk = false

    // user state
    private var lensIdx = 0
    private var resKey = 0 // 0 auto, 1 = 4K, 2 = 1080p
    private var fpsKey = "24"
    private var fmtIdx = 11 // Super 35
    private var stockIdx = 3 // Vision3 500T
    private var shutter = 0f // 0 = auto
    private var iso = 0
    private var wb = 0
    private var focusManual = false
    private var focus = 0f
    private var hevc = true
    private val ov = Overrides()

    // runtime
    private var curSize: Size? = null
    private var curPlan: Plan? = null
    private var recorder: Recorder? = null
    private var thermal = 0
    private var lastToast = ""

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        root = FrameLayout(this).apply { setBackgroundColor(Color.rgb(7, 8, 10)) }

        // Preview occupies the canvas; the camera control deck stays above it.
        sv = SurfaceView(this)
        sv.holder.addCallback(this)
        root.addView(sv, FrameLayout.LayoutParams(-1, -1))
        gateOverlay = GateOverlay(this)
        root.addView(gateOverlay, FrameLayout.LayoutParams(-1, -1))

        // Compact live-status header.
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(10))
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.argb(220, 5, 6, 8), Color.argb(0, 5, 6, 8))
            )
        }
        val brand = TextView(this).apply {
            text = "THE FILM ARCHIVE   /   DIGITAL CINEMA"
            setTextColor(Color.rgb(226, 211, 181))
            textSize = 12f
            letterSpacing = 0.14f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        val hint = TextView(this).apply {
            text = "GATE shapes the frame  ·  STOCK shapes the image  ·  LENS selects phone hardware"
            setTextColor(Color.rgb(190, 190, 184))
            textSize = 10f
        }
        header.addView(brand)
        header.addView(hint)
        root.addView(header, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))

        hud = TextView(this).apply {
            setTextColor(Color.rgb(238, 230, 211))
            textSize = 10f
            typeface = Typeface.MONOSPACE
            setShadowLayer(5f, 0f, 1f, Color.BLACK)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = GradientDrawable().apply {
                setColor(Color.argb(150, 8, 9, 11))
                cornerRadius = dp(8).toFloat()
                setStroke(dp(1), Color.argb(70, 220, 210, 190))
            }
        }
        root.addView(hud, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply {
            leftMargin = dp(14)
            topMargin = dp(58)
        })

        // Three labelled control lanes: creative choices first, camera controls second, engineering controls last.
        val deck = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(9), dp(12), dp(10))
            background = GradientDrawable().apply {
                setColor(Color.argb(238, 13, 14, 16))
                cornerRadii = floatArrayOf(dp(14).toFloat(), dp(14).toFloat(), dp(14).toFloat(), dp(14).toFloat(),
                    0f, 0f, 0f, 0f)
                setStroke(dp(1), Color.rgb(54, 52, 46))
            }
        }
        fun lane(label: String): LinearLayout {
            val wrap = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val tag = TextView(this).apply {
                text = label
                setTextColor(Color.rgb(171, 157, 126))
                textSize = 9f
                letterSpacing = 0.12f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 0, dp(10), 0)
                minWidth = dp(76)
            }
            val rail = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val scroll = HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                overScrollMode = View.OVER_SCROLL_NEVER
                addView(rail)
            }
            wrap.addView(tag)
            wrap.addView(scroll, LinearLayout.LayoutParams(0, -2, 1f))
            deck.addView(wrap, LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = dp(3)
                bottomMargin = dp(3)
            })
            return rail
        }
        val creativeRail = lane("LOOK")
        val captureRail = lane("CAPTURE")
        val manualRail = lane("MANUAL")

        fun chip(key: String, rail: LinearLayout, act: () -> Unit) {
            val t = TextView(this).apply {
                setTextColor(Color.rgb(239, 233, 218))
                textSize = 10f
                gravity = Gravity.CENTER
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setPadding(dp(13), dp(8), dp(13), dp(8))
                minWidth = dp(78)
                minHeight = dp(48)
                background = GradientDrawable().apply {
                    setColor(Color.rgb(28, 29, 31))
                    setStroke(dp(1), Color.rgb(76, 72, 62))
                    cornerRadius = dp(7).toFloat()
                }
                isFocusable = true
                isClickable = true
                setOnClickListener {
                    if (recorder == null || key in LIVE_OK) act()
                    else toast("Stop recording before changing this setting")
                }
            }
            chips[key] = t
            rail.addView(t, LinearLayout.LayoutParams(-2, -2).apply {
                setMargins(0, 0, dp(6), 0)
            })
        }

        chip("CAMERA", creativeRail) {
            pick("Film gate / frame format", Formats.all.map {
                "${it.name}  ·  ${it.aspect}:1\n${it.gauge}\n${it.blurb}"
            }, fmtIdx) { fmtIdx = it; applyLook() }
        }
        chip("FILM", creativeRail) {
            pick("Film stock emulation", Stocks.all.map { "${it.name}\n${it.blurb}" }, stockIdx) {
                stockIdx = it; applyLook()
            }
        }
        chip("FX", creativeRail) { fxDialog() }

        chip("LENS", captureRail) {
            pick("Phone camera lens", lenses.map { it.label }, lensIdx) {
                lensIdx = it
                startPipeline()
            }
        }
        chip("RES", captureRail) { pickRes() }
        chip("FPS", captureRail) { pickFps() }
        chip("CODEC", captureRail) { hevc = !hevc; refreshChips() }
        chip("INFO", captureRail) { cameraInfoDialog() }
        chip("ORIENT", captureRail) { toggleCaptureOrientation() }

        chip("SHUTTER", manualRail) { pickShutter() }
        chip("ISO", manualRail) { pickIso() }
        chip("WB", manualRail) {
            pick("White balance", CameraController.WB_NAMES, wb) { wb = it; pushCam(); refreshChips() }
        }
        chip("FOCUS", manualRail) { pickFocus() }
        chip("AUTO", manualRail) {
            shutter = 0f; iso = 0; wb = 0; focusManual = false
            pushCam(); refreshChips()
        }

        root.addView(deck, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply {
            leftMargin = dp(8); rightMargin = dp(104); bottomMargin = dp(8)
        })

        recBtn = RecButton(this).apply {
            contentDescription = "Start or stop recording"
            setOnClickListener { toggleRecord() }
        }
        root.addView(recBtn, FrameLayout.LayoutParams(dp(82), dp(82), Gravity.BOTTOM or Gravity.END).apply {
            rightMargin = dp(13)
            bottomMargin = dp(34)
        })

        setContentView(root)

        cam = CameraController(this)
        lenses = try { cam.enumerate() } catch (e: Exception) { emptyList() }
        if (lenses.isEmpty()) toast("No usable back camera found")
        // default to the main (first) back lens
        refreshChips()
        val need = arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
            .filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (need.isEmpty()) { permsOk = true; audioOk = true } else requestPermissions(need.toTypedArray(), 1)

        val pm = getSystemService(PowerManager::class.java)
        pm.addThermalStatusListener(mainExecutor) { s ->
            thermal = s
            if (s >= PowerManager.THERMAL_STATUS_CRITICAL && recorder != null) { toast("Device overheating – recording stopped"); stopRecording() }
        }
        tick()
        showBootSequence()
    }


    // Branded navigation layer. The camera surface and capture pipeline remain alive beneath it.
    private fun brandText(value: String, size: Float, color: Int = Color.rgb(235, 228, 210)): TextView =
        TextView(this).apply {
            text = value; textSize = size; setTextColor(color)
            letterSpacing = if (size <= 12f) 0.12f else 0.02f
            typeface = Typeface.create("sans-serif", if (size >= 25f) Typeface.BOLD else Typeface.NORMAL)
        }

    private fun showBootSequence() {
        val splash = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            setPadding(dp(28), dp(28), dp(28), dp(28)); setBackgroundColor(Color.rgb(8, 9, 10))
        }
        splash.addView(brandText("THE", 14f, Color.rgb(177, 158, 121)))
        splash.addView(brandText("FILM ARCHIVE", 30f))
        splash.addView(View(this).apply { setBackgroundColor(Color.rgb(153, 128, 83)) },
            LinearLayout.LayoutParams(dp(74), dp(1)).apply { topMargin = dp(22); bottomMargin = dp(18) })
        splash.addView(brandText("SAANAND KASHYAP EDITION", 10f, Color.rgb(177, 158, 121)))
        splash.addView(brandText("Created by Saanand Kashyap", 12f, Color.LTGRAY).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(9), 0, 0)
        })
        root.addView(splash, FrameLayout.LayoutParams(-1, -1)); navigationOverlay = splash
        ui.postDelayed({
            if (navigationOverlay === splash) {
                root.removeView(splash); navigationOverlay = null; showHome()
            }
        }, 1450)
    }

    private fun navButton(label: String, detail: String, action: () -> Unit): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(16), dp(18), dp(16))
            background = GradientDrawable().apply {
                setColor(Color.rgb(20, 21, 22)); cornerRadius = dp(12).toFloat()
                setStroke(dp(1), Color.rgb(69, 63, 51))
            }
            isClickable = true; isFocusable = true; setOnClickListener { action() }
        }
        card.addView(brandText(label, 17f))
        card.addView(brandText(detail, 11f, Color.rgb(165, 160, 148)).apply { setPadding(0, dp(5), 0, 0) })
        return card
    }

    private fun showHome() {
        onHome = true
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(22), dp(28), dp(22), dp(22))
            setBackgroundColor(Color.rgb(9, 10, 11))
        }
        page.addView(brandText("THE FILM ARCHIVE", 25f))
        page.addView(brandText("SAANAND KASHYAP EDITION  /  DIGITAL MOTION PICTURE CAMERA", 9f, Color.rgb(174, 151, 111)).apply {
            setPadding(0, dp(7), 0, dp(22))
        })
        val scroller = ScrollView(this)
        val items = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        items.addView(navButton("01  CAMERA", "Live view · film gate · manual exposure") { hideNavigation(); onHome = false })
        items.addView(navButton("02  FILM LIBRARY", "VistaVision · IMAX 65mm · Super 35 · 16mm") { showFilmLibrary() },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        items.addView(navButton("03  FILM LAB", "Film stocks · grain · colour · crop gate") { showFilmLab() },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        items.addView(navButton("04  CAMERA DIAGNOSTICS", "Sensor · optics · frame rates · manual controls") { cameraInfoDialog() },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        items.addView(navButton("05  SETTINGS", "Orientation · codec · capture preferences") { showSettings() },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        scroller.addView(items); page.addView(scroller, LinearLayout.LayoutParams(-1, 0, 1f))
        page.addView(brandText("A CAMERA IS A TOOL. THE FRAME IS A CHOICE.", 9f, Color.rgb(133, 126, 111)).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(16), 0, 0)
        })
        installNavigation(page)
    }

    private fun installNavigation(view: View) {
        hideNavigation(); navigationOverlay = view
        root.addView(view, FrameLayout.LayoutParams(-1, -1))
    }

    private fun hideNavigation() {
        navigationOverlay?.let { root.removeView(it) }; navigationOverlay = null
    }

    private fun showSection(title: String, subtitle: String, content: View) {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(22), dp(26), dp(22), dp(22))
            setBackgroundColor(Color.rgb(9, 10, 11))
        }
        page.addView(brandText("THE FILM ARCHIVE", 10f, Color.rgb(177, 158, 121)))
        page.addView(brandText(title, 26f).apply { setPadding(0, dp(8), 0, dp(5)) })
        page.addView(brandText(subtitle, 11f, Color.LTGRAY).apply { setPadding(0, 0, 0, dp(18)) })
        page.addView(content, LinearLayout.LayoutParams(-1, 0, 1f))
        page.addView(TextView(this).apply {
            text = "‹   BACK TO HOME"; textSize = 12f; setTextColor(Color.rgb(211, 190, 151))
            setPadding(0, dp(18), 0, dp(8)); setOnClickListener { showHome() }
        })
        installNavigation(page)
    }

    private fun showFilmLibrary() {
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        Formats.all.forEachIndexed { index, format ->
            list.addView(navButton(format.name.uppercase(Locale.US), "${format.aspect}:1  ·  ${format.gauge}\n${format.blurb}") {
                fmtIdx = index; applyLook(); hideNavigation(); onHome = false
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }
        val scroll = ScrollView(this); scroll.addView(list)
        showSection("FILM LIBRARY", "Choose a capture gate; the physical sensor is unchanged.", scroll)
    }

    private fun showFilmLab() {
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(navButton("FILM STOCK", "Select colour science and emulsion character") {
            pick("Film stock", Stocks.all.map { "${it.name}\n${it.blurb}" }, stockIdx) { stockIdx = it; applyLook() }
        })
        content.addView(navButton("FILM EFFECTS", "Grain · halation · flicker · weave · vignette · dust") { fxDialog() },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        content.addView(navButton("FRAME / CROP GATE", "Select aspect ratio without geometric stretching") {
            pick("Film gate", Formats.all.map { "${it.name} · ${it.aspect}:1\n${it.gauge}" }, fmtIdx) { fmtIdx = it; applyLook() }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        content.addView(brandText("Current capture renders the selected gate into the recorded frame. Separate original-sensor masters and non-destructive post-capture crop exports are not yet implemented.", 11f, Color.LTGRAY).apply {
            setPadding(0, dp(18), 0, 0)
        })
        showSection("FILM LAB", "Shape the look without changing the sensor.", content)
    }

    private fun showSettings() {
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(navButton("TOGGLE ORIENTATION", "Switch portrait / landscape") { toggleCaptureOrientation() })
        content.addView(navButton("VIDEO CODEC", "Current: ${if (hevc) "HEVC" else "AVC"} · tap to switch") {
            hevc = !hevc; showSettings()
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        content.addView(navButton("CAMERA DETAILS", "View available hardware and sensor metadata") { cameraInfoDialog() },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        showSection("SETTINGS", "Capture preferences", content)
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (navigationOverlay != null) {
            if (onHome) super.onBackPressed() else showHome()
        } else showHome()
    }

    override fun onRequestPermissionsResult(rc: Int, p: Array<out String>, r: IntArray) {
        permsOk = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        audioOk = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (!permsOk) toast("Camera permission is required")
        startPipeline()
    }

    // ---- surface / lifecycle
    override fun surfaceCreated(h: SurfaceHolder) { surfaceReady = true }
    override fun surfaceChanged(h: SurfaceHolder, f: Int, w: Int, hh: Int) {
        if (renderer == null) renderer = try { GlRenderer() } catch (e: Exception) { toast("GL init failed: ${e.message}"); null }
        renderer?.setPreviewSurface(h.surface, w, hh)
        if (curPlan == null) startPipeline() else applyLook()
    }
    override fun surfaceDestroyed(h: SurfaceHolder) { surfaceReady = false; renderer?.setPreviewSurface(null, 0, 0) }

    override fun onResume() { super.onResume(); if (surfaceReady && renderer != null && curPlan == null) startPipeline() }
    override fun onPause() {
        super.onPause()
        if (recorder != null) stopRecordingBlocking()
        cam.close(); curPlan = null
    }
    override fun onDestroy() { super.onDestroy(); ui.removeCallbacksAndMessages(null); renderer?.release(); renderer = null }
    override fun onConfigurationChanged(c: Configuration) { super.onConfigurationChanged(c); applyLook() }

    // ---- pipeline
    private fun pickSize(l: LensInfo): Size? {
        val s = cam.sizeOptions(l)
        return when (resKey) {
            1 -> s.firstOrNull { it.height == 2160 } ?: s.firstOrNull()
            2 -> s.firstOrNull { it.height == 1080 } ?: s.firstOrNull()
            else -> s.firstOrNull()
        }
    }

    private fun startPipeline() {
        val r = renderer ?: return
        if (!permsOk || !surfaceReady || lenses.isEmpty() || recorder != null) return
        cam.close()
        val lens = lenses[lensIdx.coerceIn(0, lenses.size - 1)]
        val size = pickSize(lens) ?: run { toast("No 4K/1080p stream with encoder support"); return }
        val plan = cam.planFor(lens, size, fpsKey) ?: cam.planFor(lens, size, "24").also { if (fpsKey != "24") { fpsKey = "24"; toast("Frame rate unavailable, using 24") } }
            ?: cam.planFor(lens, size, "30") ?: run { toast("No usable frame rate"); return }
        curSize = size; curPlan = plan
        r.realtimeSource = lens.realtimeTimestamps
        applyLook()
        val surf = r.createCameraSurface(size.width, size.height)
        cam.open(lens, surf, settings(), { ui.post { refreshChips() } }, { m -> ui.post { toast(m) } })
        refreshChips()
    }

    private fun settings() = CamSettings(curPlan!!, shutter, iso, wb, focusManual, focus)
    private fun pushCam() { if (curPlan != null) cam.apply(settings()) }

    @Suppress("DEPRECATION")
    private fun applyLook() {
        val r = renderer ?: return
        r.look = Look.of(Formats.all[fmtIdx], Stocks.all[stockIdx], ov)
        val lens = lenses.getOrNull(lensIdx)
        val deg = when (windowManager.defaultDisplay.rotation) { Surface.ROTATION_90 -> 90; Surface.ROTATION_180 -> 180; Surface.ROTATION_270 -> 270; else -> 0 }
        val rotation = if (lens != null) (lens.orientation - deg + 360) % 360 else 0
        r.rotationDegrees = rotation
        r.flip = false
        val portraitFrame = rotation == 90 || rotation == 270
        gateOverlay.aspect = if (portraitFrame) 1f / Formats.all[fmtIdx].aspect else Formats.all[fmtIdx].aspect
        gateOverlay.invalidate()
        refreshChips()
    }

    // ---- recording
    private fun toggleRecord() { if (recorder == null) startRecording() else stopRecording() }

    private fun startRecording() {
        val r = renderer ?: return; val size = curSize ?: return; val plan = curPlan ?: return
        val fps = Math.round(plan.fps)
        val rotation = renderer?.rotationDegrees ?: 0
        val outW = if (rotation == 90 || rotation == 270) size.height else size.width
        val outH = if (rotation == 90 || rotation == 270) size.width else size.height
        val mime = Codecs.pick(outW, outH, fps, hevc) ?: run { toast("No encoder for this mode"); return }
        val big = maxOf(outW, outH) >= 2160
        val br = if (mime == Codecs.HEVC) (if (big) 60_000_000 else 24_000_000) else (if (big) 80_000_000 else 32_000_000)
        try {
            val rec = Recorder(this, outW, outH, fps, mime, br, audioOk)
            val clock = FrameClock(plan.mode, plan.fps, plan.src.upper.toFloat(), System.nanoTime())
            rec.start()
            r.startRecording(rec, clock, outW, outH)
            recorder = rec
            recBtn.recording = true; recBtn.invalidate()
            if (!rec.hasAudio) toast("Recording without audio")
        } catch (e: Exception) { toast("Cannot start recording: ${e.message}") }
    }

    private fun stopRecording() {
        val rec = recorder ?: return
        recorder = null; recBtn.recording = false; recBtn.invalidate()
        Thread {
            try { renderer?.stopRecording() } catch (e: Exception) { ui.post { toast("Finish error: ${e.message}") } }
            ui.post { toast("Saved to Movies/FilmArchive (${rec.videoFrames} frames)") }
        }.start()
    }

    private fun stopRecordingBlocking() {
        recorder = null
        try { renderer?.stopRecording() } catch (_: Exception) {}
        recBtn.recording = false
    }

    // ---- HUD
    private fun tick() {
        val f = Formats.all[fmtIdx]; val st = Stocks.all[stockIdx]
        val m = cam.meta; val p = curPlan; val sz = curSize
        val sb = StringBuilder()
        sb.append("${f.name.uppercase()}  ·  ${f.aspect}:1  ·  ${st.name.uppercase()}\n")
        if (p != null && sz != null) {
            val ang = if (m.exposureNs != null && p.fps > 0) m.exposureNs * 360.0 * p.fps / 1e9 else null
            sb.append("${if (sz.height == 2160) "4K" else "1080p"}  ${p.key} FPS${if (p.native) "" else " (from ${p.src.upper})"}  ")
            sb.append(if (ang != null) String.format(Locale.US, "%.0f° ", ang) else "-- ")
            sb.append("ISO ${m.iso ?: "--"}  ")
            sb.append(m.focusDiopters?.let { if (it <= 0.01f) "FOCUS ∞" else String.format(Locale.US, "FOCUS %.2fm", 1f / it) } ?: "FOCUS --")
            sb.append("\n")
        }
        val free = try { StatFs(Environment.getExternalStorageDirectory().path).availableBytes } catch (e: Exception) { -1L }
        val rec = recorder
        if (rec != null) {
            val s = (SystemClock.elapsedRealtime() - rec.startedAtMs) / 1000
            sb.append(String.format(Locale.US, "● REC %02d:%02d:%02d  ", s / 3600, s / 60 % 60, s % 60))
            if (free in 0..300_000_000L) { toast("Storage almost full – stopping"); stopRecording() }
        }
        if (free >= 0) sb.append(String.format(Locale.US, "FREE %.1f GB  ", free / 1e9))
        if (thermal >= PowerManager.THERMAL_STATUS_MODERATE) sb.append("THERMAL ${thermal}")
        hud.text = sb.toString()
        ui.postDelayed({ tick() }, 300)
    }

    private fun refreshChips() {
        fun set(k: String, v: String) { chips[k]?.text = "$k\n$v" }
        val l = lenses.getOrNull(lensIdx)
        set("CAMERA", Formats.all[fmtIdx].name.take(14)); set("FILM", Stocks.all[stockIdx].name.replace("Kodak ", "").take(14))
        set("LENS", l?.label?.substringBefore(" (") ?: "--")
        set("RES", curSize?.let { if (it.height == 2160) "4K" else "1080p" } ?: "--")
        set("FPS", fpsKey)
        set("SHUTTER", if (shutter > 0f) "${shutter}°" else "AUTO")
        set("ISO", if (iso > 0) "$iso" else "AUTO"); set("WB", CameraController.WB_NAMES[wb])
        set("FOCUS", if (focusManual) "MANUAL" else "AUTO"); set("FX", "ADJUST")
        set("CODEC", if (hevc) "HEVC" else "AVC"); set("AUTO", "RESET"); set("ORIENT", if (requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_PORTRAIT) "PORTRAIT" else "AUTO")
    }

    // ---- dialogs
    private fun toast(m: String) { if (m != lastToast || true) { lastToast = m; Toast.makeText(this, m, Toast.LENGTH_SHORT).show() } }

    private fun pick(title: String, items: List<String>, cur: Int, sel: (Int) -> Unit) {
        if (items.isEmpty()) return
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle(title)
            .setSingleChoiceItems(items.toTypedArray(), cur) { d, i -> d.dismiss(); sel(i) }.show()
    }

    private fun pickRes() {
        val l = lenses.getOrNull(lensIdx) ?: return
        val s = cam.sizeOptions(l)
        val names = listOf("Auto (best supported)") + s.map { if (it.height == 2160) "4K 3840×2160 (native stream)" else "1080p 1920×1080 (native stream)" }
        pick("Resolution", names, 0) { i -> resKey = if (i == 0) 0 else if (s[i - 1].height == 2160) 1 else 2; startPipeline() }
    }

    private fun pickFps() {
        val l = lenses.getOrNull(lensIdx) ?: return; val sz = curSize ?: return
        val avail = CameraController.FPS_KEYS.filter { cam.planFor(l, sz, it) != null }
        val names = avail.map { k -> val p = cam.planFor(l, sz, k)!!
            when { k.endsWith("MECH") -> "24 · mechanical cadence variation (experimental, from ${p.src.upper} fps)"
                p.native -> "$k fps (native sensor rate)" else -> "$k fps (timestamp-resampled from ${p.src.upper})" } }
        pick("Frame rate", names, avail.indexOf(fpsKey)) { fpsKey = avail[it]; startPipeline() }
    }

    private fun pickShutter() {
        val vals = listOf(0f, 45f, 90f, 144f, 172.8f, 180f, 270f, 358f)
        pick("Shutter angle (manual exposure)", vals.map { if (it == 0f) "AUTO" else "$it°" }, vals.indexOf(shutter).coerceAtLeast(0)) { shutter = vals[it]; pushCam(); refreshChips() }
    }

    private fun pickIso() {
        val r = lenses.getOrNull(lensIdx)?.isoRange
        val vals = listOf(0, 50, 100, 200, 400, 800, 1600, 3200).filter { it == 0 || r == null || (it >= r.lower && it <= r.upper) }
        pick("ISO", vals.map { if (it == 0) "AUTO" else "$it" }, vals.indexOf(iso).coerceAtLeast(0)) { iso = vals[it]; pushCam(); refreshChips() }
    }

    private fun pickFocus() {
        val l = lenses.getOrNull(lensIdx) ?: return
        if (l.minFocus <= 0f) { toast("This lens has no manual focus"); return }
        pick("Focus", listOf("AUTO (continuous)", "MANUAL"), if (focusManual) 1 else 0) { i ->
            focusManual = i == 1; pushCam(); refreshChips()
            if (focusManual) slider("Focus  (∞ ← → macro)", (focus * 100).toInt(), 100) { focus = it / 100f; pushCam() }
        }
    }

    private fun slider(title: String, cur: Int, max: Int, on: (Int) -> Unit) {
        val sb = SeekBar(this).apply { this.max = max; progress = cur; setPadding(dp(24), dp(20), dp(24), dp(20)) }
        sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, p: Int, u: Boolean) { on(p) }
            override fun onStartTrackingTouch(s: SeekBar) {}
            override fun onStopTrackingTouch(s: SeekBar) {}
        })
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle(title).setView(sb).setPositiveButton("OK", null).show()
    }


    private fun toggleCaptureOrientation() {
        if (recorder != null) { toast("Stop recording before changing orientation"); return }
        requestedOrientation = if (requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_PORTRAIT)
            ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        ui.postDelayed({ applyLook(); refreshChips() }, 250)
    }

    private fun cameraInfoDialog() {
        val l = lenses.getOrNull(lensIdx) ?: run { toast("No camera capability data"); return }
        val sizeText = cam.sizeOptions(l).joinToString("\\n") { "${it.width} × ${it.height}" }.ifBlank { "No supported 4K/1080p encoder stream found" }
        val fpsText = cam.sizeOptions(l).flatMap { size ->
            CameraController.FPS_KEYS.mapNotNull { key ->
                cam.planFor(l, size, key)?.let { "${size.width}×${size.height}: $key fps (${if (it.native) "native sensor cadence" else "resampled from ${it.src.upper} fps"})" }
            }
        }.distinct().joinToString("\\n").ifBlank { "No tested frame-rate plan" }
        val exposure = l.expRange?.let { "${it.lower / 1_000_000.0}–${it.upper / 1_000_000.0} ms" } ?: "Unavailable"
        val isoText = l.isoRange?.let { "${it.lower}–${it.upper}" } ?: "Unavailable"
        val focusText = if (l.minFocus > 0f) "Manual focus supported (minimum focus distance ${String.format(Locale.US, "%.2f", l.minFocus)} diopters)" else "Manual focus unavailable"
        val c = l.chars
        val sensorSize = c.get(android.hardware.camera2.CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)?.let { "${it.width} × ${it.height} pixels" } ?: "Unavailable"
        val activeArray = c.get(android.hardware.camera2.CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)?.let { "${it.width()} × ${it.height()} pixels" } ?: "Unavailable"
        val physical = c.get(android.hardware.camera2.CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)?.let { "${it.width} × ${it.height} mm" } ?: "Unavailable"
        val focal = c.get(android.hardware.camera2.CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.joinToString(", ") { "${it} mm" } ?: "Unavailable"
        val apertures = c.get(android.hardware.camera2.CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES)?.joinToString(", ") ?: "Unavailable"
        val rolling = "Not exposed as a static camera characteristic; requires per-frame CaptureResult metadata"
        val hardware = c.get(android.hardware.camera2.CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)?.let { when(it) {
            android.hardware.camera2.CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> "LEGACY"
            android.hardware.camera2.CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "LIMITED"
            android.hardware.camera2.CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "FULL"
            android.hardware.camera2.CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "LEVEL_3"
            else -> "EXTERNAL"
        } } ?: "Unavailable"
        val info = """
            PHONE CAMERA
            ${l.label}  ·  Camera ID ${l.id}

            AVAILABLE RECORDING SIZES
            $sizeText

            FRAME-RATE REALITY
            $fpsText

            SENSOR & OPTICS
            Pixel array: $sensorSize
            Active array: $activeArray
            Physical sensor size: $physical
            Focal length(s): $focal
            Aperture(s): $apertures
            Rolling shutter skew: $rolling
            Camera2 hardware level: $hardware

            MANUAL CONTROLS
            Manual sensor: ${if (l.manualSensor) "Yes" else "No"}
            ISO range: $isoText
            Exposure range: $exposure
            $focusText
            White-balance modes: ${l.wbModes.size}
            Optical stabilisation: ${if (l.ois) "Available" else "Not reported"}
            Sensor timestamps: ${if (l.realtimeTimestamps) "Realtime" else "Not realtime"}

            IMPORTANT
            Film gate changes framing only; it does not turn the phone sensor into a real 35mm/65mm film camera. Film stocks and optical defects are GPU simulations. Physical phone lenses are selected only when Android exposes them as separate camera IDs.
        """.trimIndent()
        val view = TextView(this).apply {
            text = info
            setTextColor(Color.rgb(230, 226, 214))
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setPadding(dp(18), dp(14), dp(18), dp(14))
        }
        val scroll = ScrollView(this).apply { addView(view) }
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Camera diagnostics")
            .setView(scroll)
            .setPositiveButton("Done", null)
            .show()
    }

    private fun fxDialog() {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), dp(8)) }
        fun row(name: String, get: () -> Float, set: (Float) -> Unit) {
            col.addView(TextView(this).apply { text = name; setTextColor(Color.LTGRAY); textSize = 12f })
            col.addView(SeekBar(this).apply {
                max = 200; progress = (get() * 100).toInt()
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: SeekBar, p: Int, u: Boolean) { set(p / 100f); applyLook() }
                    override fun onStartTrackingTouch(s: SeekBar) {}
                    override fun onStopTrackingTouch(s: SeekBar) {}
                })
            })
        }
        row("Grain", { ov.grain }) { ov.grain = it }
        row("Halation / bloom", { ov.halation }) { ov.halation = it }
        row("Flicker", { ov.flicker }) { ov.flicker = it }
        row("Gate weave", { ov.weave }) { ov.weave = it }
        row("Vignette", { ov.vignette }) { ov.vignette = it }
        row("Lens character (softness, CA, flare, distortion)", { ov.lens }) { ov.lens = it }
        row("Dust & scratches", { ov.dust }) { ov.dust = it }
        val sv2 = ScrollView(this); sv2.addView(col)
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle("Film effects (100% = profile default)").setView(sv2).setPositiveButton("OK", null).show()
    }

    companion object { val LIVE_OK = setOf("CAMERA", "FILM", "FX", "SHUTTER", "ISO", "WB", "FOCUS", "AUTO") }
}

class RecButton(c: android.content.Context) : View(c) {
    var recording = false
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(cv: Canvas) {
        val cx = width / 2f; val cy = height / 2f; val r = minOf(cx, cy) - 4f
        p.style = Paint.Style.STROKE; p.strokeWidth = 5f; p.color = Color.rgb(235, 225, 205)
        cv.drawCircle(cx, cy, r, p)
        p.style = Paint.Style.FILL; p.color = Color.rgb(200, 30, 25)
        if (recording) cv.drawRoundRect(cx - r * .42f, cy - r * .42f, cx + r * .42f, cy + r * .42f, 8f, 8f, p)
        else cv.drawCircle(cx, cy, r * .72f, p)
    }
}

class GateOverlay(c: android.content.Context) : View(c) {
    var aspect: Float = 2.39f
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.25f * resources.displayMetrics.density
        color = Color.argb(220, 235, 220, 184)
    }
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f || aspect <= 0f) return
        val screenAspect = w / h
        val rw: Float
        val rh: Float
        if (screenAspect > aspect) { rh = h; rw = rh * aspect }
        else { rw = w; rh = rw / aspect }
        val left = (w - rw) / 2f
        val top = (h - rh) / 2f
        canvas.drawRect(left, top, left + rw, top + rh, p)
    }
}
