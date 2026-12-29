package jp.hud.stone

import android.app.WallpaperColors
import android.content.Context
import android.content.SharedPreferences
import android.graphics.BitmapFactory
import android.graphics.Color
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.opengl.GLUtils
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.os.SystemClock
import android.service.wallpaper.WallpaperService
import android.util.Log
import android.view.SurfaceHolder
import java.nio.ByteBuffer
import java.nio.ByteOrder

fun stonePrefs(c: Context): SharedPreferences = c.getSharedPreferences("stone", Context.MODE_PRIVATE)

/** 彫刻の写真に光・奥行き・ゆらぎをつける壁紙。見えている間だけ、毎秒30コマで描く */
class StoneWallpaper : WallpaperService() {
    override fun onCreateEngine(): Engine = Stone()

    private inner class Stone : Engine(), SensorEventListener, SharedPreferences.OnSharedPreferenceChangeListener {
        private val thread = HandlerThread("stone").apply { start() }
        private val gl = Handler(thread.looper)
        private val sensors = getSystemService(SensorManager::class.java)
        private val power = getSystemService(PowerManager::class.java)
        private val scene = Scene(this@StoneWallpaper)
        @Volatile private var shown = false
        @Volatile private var gx = 0f
        @Volatile private var gy = 0f
        @Volatile private var page = 0f
        @Volatile private var white = false
        private var bx = Float.NaN; private var by = 0f; private var vx = 0f; private var vy = 0f
        private var time = 6f; private var last = 0L

        private val frame = object : Runnable {
            override fun run() {
                if (!shown) return
                val now = SystemClock.uptimeMillis()
                val dt = if (last == 0L) 0f else ((now - last) / 1000f).coerceAtMost(0.1f)
                last = now; time += dt
                // 持ち方の傾きを基準にし、そこからの動きだけを使う
                if (bx.isNaN()) { bx = gx; by = gy }
                bx += (gx - bx) * minOf(1f, dt * 0.35f); by += (gy - by) * minOf(1f, dt * 0.35f)
                val k = minOf(1f, dt * 5f)
                vx += (((gx - bx) * 0.5f + page).coerceIn(-1.3f, 1.3f) - vx) * k
                vy += ((-(gy - by) * 0.5f).coerceIn(-1.3f, 1.3f) - vy) * k
                // 手を触れなくても、視点がゆっくり左右に漂う
                val sx = vx + 0.55f * kotlin.math.sin(time * 0.5f); val sy = vy + 0.3f * kotlin.math.sin(time * 0.37f)
                if (!scene.draw(time, sx, sy, white)) scene.attach(surfaceHolder.surface)
                val step = if (power.isPowerSaveMode) 66L else 33L
                gl.postDelayed(this, maxOf(1L, step - (SystemClock.uptimeMillis() - now)))
            }
        }

        override fun onCreate(holder: SurfaceHolder) {
            super.onCreate(holder)
            setOffsetNotificationsEnabled(true)
            stonePrefs(this@StoneWallpaper).run { white = getBoolean("white", false); registerOnSharedPreferenceChangeListener(this@Stone) }
        }
        override fun onSurfaceCreated(h: SurfaceHolder) { super.onSurfaceCreated(h); gl.post { scene.attach(h.surface) } }
        override fun onSurfaceChanged(h: SurfaceHolder, f: Int, w: Int, hh: Int) { super.onSurfaceChanged(h, f, w, hh); gl.post { scene.size(w, hh) }; go() }
        override fun onSurfaceRedrawNeeded(h: SurfaceHolder) { super.onSurfaceRedrawNeeded(h); go() }

        /** 見えているなら必ず動かす。開閉で画面が作り直されたときも、ここから再開する */
        private fun go() {
            shown = isVisible
            if (shown) gl.post { if (time > 1800f) time = 6f }   // 長く使っても計算の細かさを保つ
            gl.removeCallbacks(frame)
            if (shown) gl.post { last = 0L; gl.removeCallbacks(frame); frame.run() } else gl.post { scene.draw(time, vx, vy, white) }
        }
        override fun onSurfaceDestroyed(h: SurfaceHolder) {
            shown = false; gl.removeCallbacks(frame)
            // 画面が消える前に、描画側が手を離すのを待つ
            val done = java.util.concurrent.CountDownLatch(1); gl.post { scene.detach(); done.countDown() }
            done.await(1, java.util.concurrent.TimeUnit.SECONDS)
            super.onSurfaceDestroyed(h)
        }
        override fun onVisibilityChanged(v: Boolean) {
            sensors.unregisterListener(this)
            if (v) {
                sensors.getDefaultSensor(Sensor.TYPE_GRAVITY)?.let { sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
                gl.post { bx = Float.NaN }
            }
            go()
        }
        override fun onOffsetsChanged(x: Float, y: Float, sx: Float, sy: Float, px: Int, py: Int) { page = if (sx > 0f && sx < 1f) (x - 0.5f) * 0.9f else 0f }
        override fun onSensorChanged(e: SensorEvent) { gx = e.values[0]; gy = e.values[1] }
        override fun onAccuracyChanged(s: Sensor?, a: Int) = Unit
        override fun onSharedPreferenceChanged(p: SharedPreferences, k: String?) { white = p.getBoolean("white", false); notifyColorsChanged(); gl.post { scene.draw(time, vx, vy, white) } }
        override fun onComputeColors(): WallpaperColors {
            val c = Color.valueOf(if (white) 0xFFE8E8E8.toInt() else 0xFF1A2230.toInt())
            return WallpaperColors(c, Color.valueOf(0xFF8E9096.toInt()), null, if (white) WallpaperColors.HINT_SUPPORTS_DARK_TEXT else WallpaperColors.HINT_SUPPORTS_DARK_THEME)
        }
        override fun onDestroy() {
            shown = false; sensors.unregisterListener(this); stonePrefs(this@StoneWallpaper).unregisterOnSharedPreferenceChangeListener(this)
            gl.removeCallbacksAndMessages(null); gl.post { scene.release(); thread.quitSafely() }
            super.onDestroy()
        }
    }
}

private class Scene(private val c: Context) {
    private var dpy: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var ctx: EGLContext = EGL14.EGL_NO_CONTEXT
    private var win: EGLSurface = EGL14.EGL_NO_SURFACE
    private var cfg: EGLConfig? = null
    private var prog = 0; private var dark = 0; private var light = 0; private var copy = 0; private var w = 0; private var h = 0
    private val loc = HashMap<String, Int>()
    // 小さめに描いてから広げる。間に合わなければ、さらに小さくする
    private var fbo = 0; private var tex = 0; private var photo = 0; private var fw = 0; private var fh = 0
    private var scale = 0.85f; private var slow = 0f; private var count = 0

    fun attach(s: android.view.Surface) {
        if (!s.isValid) return
        try {
            if (dpy == EGL14.EGL_NO_DISPLAY) {
                dpy = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY); val v = IntArray(2); EGL14.eglInitialize(dpy, v, 0, v, 1)
                val out = arrayOfNulls<EGLConfig>(1); val n = IntArray(1)
                EGL14.eglChooseConfig(dpy, intArrayOf(EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_NONE), 0, out, 0, 1, n, 0)
                cfg = out[0]
                ctx = EGL14.eglCreateContext(dpy, cfg, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
            }
            detach()
            win = EGL14.eglCreateWindowSurface(dpy, cfg, s, intArrayOf(EGL14.EGL_NONE), 0)
            EGL14.eglMakeCurrent(dpy, win, win, ctx)
            if (prog == 0) load()
        } catch (e: Exception) { Log.e("Stone", "attach", e) }
    }

    private fun program(fs: String): Int {
        val p = GLES20.glCreateProgram()
        for ((t, src) in listOf(GLES20.GL_VERTEX_SHADER to "attribute vec2 p;void main(){gl_Position=vec4(p,0.,1.);}", GLES20.GL_FRAGMENT_SHADER to fs)) {
            val s = GLES20.glCreateShader(t); GLES20.glShaderSource(s, src); GLES20.glCompileShader(s)
            val ok = IntArray(1); GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0); if (ok[0] == 0) Log.e("Stone", GLES20.glGetShaderInfoLog(s))
            GLES20.glAttachShader(p, s)
        }
        GLES20.glBindAttribLocation(p, 0, "p"); GLES20.glLinkProgram(p); return p
    }

    /** 描く先を今の大きさに合わせる */
    private fun target() {
        val a = (w * scale).toInt(); val b = (h * scale).toInt()
        if (fbo != 0 && a == fw && b == fh) return
        fw = a; fh = b; val id = IntArray(1)
        if (fbo == 0) { GLES20.glGenFramebuffers(1, id, 0); fbo = id[0]; GLES20.glGenTextures(1, id, 0); tex = id[0] }
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex)
        for (k in intArrayOf(GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_TEXTURE_WRAP_T)) GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, k, GLES20.GL_CLAMP_TO_EDGE)
        for (k in intArrayOf(GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_TEXTURE_MAG_FILTER)) GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, k, GLES20.GL_LINEAR)
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, fw, fh, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo)
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, tex, 0)
    }

    private fun load() {
        fun asset(n: String) = c.assets.open(n).bufferedReader().use { it.readText() }
        dark = program(asset("dream.frag")); light = program(asset("stone.frag"))
        copy = program("precision highp float;uniform sampler2D X;uniform vec2 R;void main(){gl_FragColor=vec4(texture2D(X,gl_FragCoord.xy/R).rgb,1.);}")
        prog = dark
        val q = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer().put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)); q.position(0)
        GLES20.glEnableVertexAttribArray(0); GLES20.glVertexAttribPointer(0, 2, GLES20.GL_FLOAT, false, 0, q); quad = q
        val b = c.assets.open("victory.png").use { BitmapFactory.decodeStream(it) }
        val id = IntArray(1); GLES20.glGenTextures(1, id, 0); photo = id[0]; GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, photo)
        for (k in intArrayOf(GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_TEXTURE_WRAP_T)) GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, k, GLES20.GL_CLAMP_TO_EDGE)
        for (k in intArrayOf(GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_TEXTURE_MAG_FILTER)) GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, k, GLES20.GL_LINEAR)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, b, 0); b.recycle()
    }
    private var quad: java.nio.FloatBuffer? = null

    fun size(ww: Int, hh: Int) { w = ww; h = hh }

    /** 画面を失っていたら false */
    fun draw(t: Float, vx: Float, vy: Float, white: Boolean): Boolean {
        if (win == EGL14.EGL_NO_SURFACE || prog == 0) return false
        if (w == 0) return true
        val began = SystemClock.elapsedRealtimeNanos()
        target()
        prog = if (white) light else dark
        fun u(n: String) = loc.getOrPut("$prog$n") { GLES20.glGetUniformLocation(prog, n) }
        // 閉じた画面は像の上半身を、開いた画面は翼まで。どちらも下端は画面の外まで届かせる
        val tall = fh > fw * 1.5f; val a = fw.toFloat(); val b = fh.toFloat()
        val s = if (tall) 1.55f * a / 1080f else 1.80f * a / 1968f
        val x = if (tall) -60f * s else a - 965f * s
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo); GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, photo)
        GLES20.glUseProgram(prog); GLES20.glViewport(0, 0, fw, fh)
        GLES20.glUniform2f(u("R"), a, b)
        GLES20.glUniform3f(u("F"), s, x, maxOf(b - 1272f * s, -40f * s))
        GLES20.glUniform2f(u("V"), vx, vy); GLES20.glUniform1f(u("T"), t); GLES20.glUniform1f(u("W"), if (white) 1f else 0f)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0); GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex)
        prog = copy; GLES20.glUseProgram(copy); GLES20.glViewport(0, 0, w, h)
        GLES20.glUniform2f(u("R"), w.toFloat(), h.toFloat())
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        val ok = EGL14.eglSwapBuffers(dpy, win); GLES20.glFinish()
        // 20コマの平均が1コマの持ち時間に迫ったら、描く大きさを下げる
        slow += (SystemClock.elapsedRealtimeNanos() - began) / 1e6f
        if (++count == 20) {
            if (slow / 20 > 26f && scale > 0.46f) { scale = maxOf(0.45f, scale - 0.13f); Log.i("Stone", "scale $scale, ${slow / 20} ms") }
            slow = 0f; count = 0
        }
        return ok
    }

    fun detach() {
        if (win == EGL14.EGL_NO_SURFACE) return
        EGL14.eglMakeCurrent(dpy, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        EGL14.eglDestroySurface(dpy, win); win = EGL14.EGL_NO_SURFACE
    }

    fun release() {
        detach()
        if (ctx != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(dpy, ctx)
        ctx = EGL14.EGL_NO_CONTEXT; prog = 0; fbo = 0; loc.clear()
    }
}
