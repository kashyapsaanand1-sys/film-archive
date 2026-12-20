package com.filmarchive

import android.graphics.SurfaceTexture
import android.opengl.*
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Random
import java.util.concurrent.CountDownLatch

/** Owns the EGL context. Camera frames -> external OES texture -> film shader -> preview surface and (optionally) encoder surface. */
class GlRenderer {
    private val thread = HandlerThread("film-gl").apply { start() }
    private val handler = Handler(thread.looper)

    private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var ctx: EGLContext = EGL14.EGL_NO_CONTEXT
    private var cfg: EGLConfig? = null
    private var pbuf: EGLSurface = EGL14.EGL_NO_SURFACE
    private var previewEgl: EGLSurface = EGL14.EGL_NO_SURFACE
    private var encEgl: EGLSurface = EGL14.EGL_NO_SURFACE
    private var pw = 0; private var ph = 0
    private var program = 0; private var oesTex = 0
    private var camTex: SurfaceTexture? = null
    private var camSurface: Surface? = null
    private var srcW = 1920; private var srcH = 1080
    private var rec: Recorder? = null
    private var clock: FrameClock? = null
    private var outW = 0; private var outH = 0
    private val texMat = FloatArray(16)
    private val loc = HashMap<String, Int>()
    private val quad = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
        put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)); position(0)
    }
    private val rnd = Random(20240607)
    private var wx = 0f; private var wy = 0f; private var fl = 0f
    private var frame = 0L

    @Volatile var look: Look = Look.of(Formats.all[0], Stocks.all[0], Overrides())
    @Volatile var flip = false
    @Volatile var rotationDegrees = 0
    @Volatile var realtimeSource = true

    init { runSync { initEgl(); initGl() } }

    private fun <T> runSync(b: () -> T): T {
        val latch = CountDownLatch(1)
        var res: Result<T>? = null
        handler.post { res = runCatching(b); latch.countDown() }
        latch.await()
        return res!!.getOrThrow()
    }

    private fun initEgl() {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val v = IntArray(2); EGL14.eglInitialize(display, v, 0, v, 1)
        val attrs = intArrayOf(
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGLExt.EGL_RECORDABLE_ANDROID, 1, EGL14.EGL_NONE)
        val cfgs = arrayOfNulls<EGLConfig>(1); val n = IntArray(1)
        EGL14.eglChooseConfig(display, attrs, 0, cfgs, 0, 1, n, 0)
        cfg = cfgs[0] ?: throw IllegalStateException("No EGL config")
        ctx = EGL14.eglCreateContext(display, cfg, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
        pbuf = EGL14.eglCreatePbufferSurface(display, cfg, intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
        EGL14.eglMakeCurrent(display, pbuf, pbuf, ctx)
    }

    private fun compile(type: Int, src: String): Int {
        val s = GLES20.glCreateShader(type)
        GLES20.glShaderSource(s, src); GLES20.glCompileShader(s)
        val ok = IntArray(1); GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0)
        if (ok[0] == 0) throw IllegalStateException("Shader error: " + GLES20.glGetShaderInfoLog(s))
        return s
    }

    private fun initGl() {
        program = GLES20.glCreateProgram()
        GLES20.glAttachShader(program, compile(GLES20.GL_VERTEX_SHADER, Shaders.VERT))
        GLES20.glAttachShader(program, compile(GLES20.GL_FRAGMENT_SHADER, Shaders.FRAG))
        GLES20.glLinkProgram(program)
        val ok = IntArray(1); GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, ok, 0)
        if (ok[0] == 0) throw IllegalStateException("Link error: " + GLES20.glGetProgramInfoLog(program))
        val t = IntArray(1); GLES20.glGenTextures(1, t, 0); oesTex = t[0]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTex)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
    }

    fun createCameraSurface(w: Int, h: Int): Surface = runSync {
        camTex?.release(); camSurface?.release()
        srcW = w; srcH = h
        val st = SurfaceTexture(oesTex)
        st.setDefaultBufferSize(w, h)
        st.setOnFrameAvailableListener({ onFrame() }, handler)
        camTex = st
        Surface(st).also { camSurface = it }
    }

    fun setPreviewSurface(surface: Surface?, w: Int, h: Int) {
        handler.post {
            if (previewEgl != EGL14.EGL_NO_SURFACE) {
                EGL14.eglMakeCurrent(display, pbuf, pbuf, ctx)
                EGL14.eglDestroySurface(display, previewEgl); previewEgl = EGL14.EGL_NO_SURFACE
            }
            if (surface != null) {
                previewEgl = EGL14.eglCreateWindowSurface(display, cfg, surface, intArrayOf(EGL14.EGL_NONE), 0)
                pw = w; ph = h
            }
        }
    }

    fun startRecording(r: Recorder, c: FrameClock, w: Int, h: Int) = runSync {
        outW = w; outH = h
        encEgl = EGL14.eglCreateWindowSurface(display, cfg, r.inputSurface, intArrayOf(EGL14.EGL_NONE), 0)
        rec = r; clock = c
    }

    /** Blocking: finishes the encoder. Call from a background thread. */
    fun stopRecording() = runSync {
        val r = rec; rec = null; clock = null
        r?.finish()
        EGL14.eglMakeCurrent(display, pbuf, pbuf, ctx)
        if (encEgl != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, encEgl)
        encEgl = EGL14.EGL_NO_SURFACE
    }

    fun release() {
        runCatching { runSync {
            camTex?.release(); camSurface?.release(); camTex = null
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            if (previewEgl != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, previewEgl)
            EGL14.eglDestroySurface(display, pbuf); EGL14.eglDestroyContext(display, ctx); EGL14.eglTerminate(display)
        } }
        thread.quitSafely()
    }

    private fun onFrame() {
        val st = camTex ?: return
        EGL14.eglMakeCurrent(display, pbuf, pbuf, ctx)
        try { st.updateTexImage() } catch (e: Exception) { return }
        st.getTransformMatrix(texMat)
        val ts = if (realtimeSource) st.timestamp else SystemClock.elapsedRealtimeNanos()
        frame++
        wx = wx * 0.85f + rnd.nextGaussian().toFloat() * 0.15f
        wy = wy * 0.85f + rnd.nextGaussian().toFloat() * 0.15f
        fl = fl * 0.6f + (rnd.nextFloat() - 0.5f) * 0.4f

        if (previewEgl != EGL14.EGL_NO_SURFACE && pw > 0) {
            EGL14.eglMakeCurrent(display, previewEgl, previewEgl, ctx)
            EGL14.eglSwapInterval(display, 0)
            GLES20.glViewport(0, 0, pw, ph)
            draw(pw, ph, ts)
            EGL14.eglSwapBuffers(display, previewEgl)
        }
        val r = rec; val c = clock
        if (r != null && c != null && encEgl != EGL14.EGL_NO_SURFACE) {
            val pts = c.accept(ts)
            if (pts >= 0) {
                if (r.baseNs < 0) r.baseNs = ts
                EGL14.eglMakeCurrent(display, encEgl, encEgl, ctx)
                GLES20.glViewport(0, 0, outW, outH)
                draw(outW, outH, ts)
                EGLExt.eglPresentationTimeANDROID(display, encEgl, pts)
                EGL14.eglSwapBuffers(display, encEgl)
                r.drainVideo(false)
            }
        }
    }

    private fun u(n: String) = loc.getOrPut(n) { GLES20.glGetUniformLocation(program, n) }
    private fun f1(n: String, v: Float) = GLES20.glUniform1f(u(n), v)
    private fun f3(n: String, a: FloatArray) = GLES20.glUniform3f(u(n), a[0], a[1], a[2])

    private fun draw(w: Int, h: Int, ts: Long) {
        val l = look; val s = l.stock
        GLES20.glUseProgram(program)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTex)
        GLES20.glUniform1i(u("uTex"), 0)
        GLES20.glUniformMatrix4fv(u("uTexMat"), 1, false, texMat, 0)
        GLES20.glUniform2f(u("uTexel"), 1f / srcW, 1f / srcH)
        GLES20.glUniform2f(u("uRes"), w.toFloat(), h.toFloat())
        f1("uOutAspect", w.toFloat() / h)
        f1("uAspect", if (rotationDegrees == 90 || rotationDegrees == 270) 1f / l.aspect else l.aspect)
        val sourceAspect = if (rotationDegrees == 90 || rotationDegrees == 270) srcH.toFloat() / srcW else srcW.toFloat() / srcH
        f1("uSourceAspect", sourceAspect)
        f1("uFlip", if (flip) 1f else 0f); f1("uRotation", rotationDegrees.toFloat())
        f1("uSeed", (frame % 997).toFloat()); f1("uTime", ((ts / 1_000_000L) % 1_000_000L) / 1000f)
        GLES20.glUniform2f(u("uWeave"), wx * l.weave * 0.0015f, wy * l.weave * 0.0015f)
        f1("uFlick", 1f + fl * l.flicker * 0.5f)
        f1("uGrain", l.grain); f1("uGrainSize", l.grainSize * (h / 1080f).coerceAtLeast(1f)); f1("uGrainChroma", l.grainChroma)
        f1("uHal", l.halation); f1("uVig", l.vignette); f1("uSoft", l.soft); f1("uChroma", l.chroma)
        f1("uFlare", l.flare); f1("uDust", l.dust); f1("uScratch", l.scratch); f1("uLeak", l.leak); f1("uDist", l.dist)
        f3("uLift", s.lift); f3("uGain", s.gain); f3("uHalTint", s.halTint)
        f1("uGamma", 1f / s.gamma); f1("uSat", s.sat); f1("uContrast", s.contrast); f1("uShoulder", s.shoulder)
        val a = GLES20.glGetAttribLocation(program, "aPos")
        GLES20.glEnableVertexAttribArray(a)
        GLES20.glVertexAttribPointer(a, 2, GLES20.GL_FLOAT, false, 0, quad)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(a)
    }
}
