package jp.hud.drive

import android.content.Context
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.microedition.khronos.egl.EGL10
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.egl.EGLDisplay
import javax.microedition.khronos.opengles.GL10
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** 画面上の車の置き場所（すべてピクセル）。maskX は右側を暗くし始める位置 */
data class ScenePlace(val cx: Float, val cy: Float, val horizon: Float, val focal: Float, val unit: Float, val maskX: Float)

/** 背景と車。形と光の計算はデザインのキャンバスと同じデータを使う */
class SceneView(context: Context) : GLSurfaceView(context) {
    private val scene = Scene(context)
    private val main = Handler(Looper.getMainLooper())
    private val power = context.getSystemService(PowerManager::class.java)
    private val still = Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    private var running = false
    private var lastTouch = SystemClock.uptimeMillis()

    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            requestRender()
            val calm = SystemClock.uptimeMillis() - lastTouch > 20_000 || power.isPowerSaveMode
            main.postDelayed(this, if (calm) 32L else 15L)
        }
    }

    init {
        setEGLContextClientVersion(2)
        setEGLConfigChooser(Chooser())
        preserveEGLContextOnPause = true
        scene.still = still
        setRenderer(scene)
        renderMode = RENDERMODE_WHEN_DIRTY
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun place(p: ScenePlace) { scene.place = p; requestRender() }
    fun wake() { lastTouch = SystemClock.uptimeMillis() }

    fun start() { onResume(); running = true; wake(); main.removeCallbacks(tick); if (still) requestRender() else main.post(tick) }
    fun stop() { running = false; main.removeCallbacks(tick); onPause() }

    fun surge(ms: Long) { wake(); scene.surgeUntil = SystemClock.uptimeMillis() + ms; if (still) requestRender() }
    fun blink() { wake(); scene.blinkAt = SystemClock.uptimeMillis() }
    var trunk: Boolean
        get() = scene.trunk
        set(v) { wake(); scene.trunk = v; requestRender() }
    var drawer: Boolean
        get() = scene.drawer
        set(v) { wake(); scene.drawer = v; requestRender() }

    private class Chooser : EGLConfigChooser {
        override fun chooseConfig(egl: EGL10, display: EGLDisplay): EGLConfig {
            for (samples in intArrayOf(4, 2, 0)) for (depth in intArrayOf(24, 16)) {
                val spec = intArrayOf(EGL10.EGL_RED_SIZE, 8, EGL10.EGL_GREEN_SIZE, 8, EGL10.EGL_BLUE_SIZE, 8,
                    EGL10.EGL_DEPTH_SIZE, depth, EGL10.EGL_RENDERABLE_TYPE, 4,
                    EGL10.EGL_SAMPLE_BUFFERS, if (samples > 0) 1 else 0, EGL10.EGL_SAMPLES, samples, EGL10.EGL_NONE)
                val out = arrayOfNulls<EGLConfig>(1); val n = IntArray(1)
                if (egl.eglChooseConfig(display, spec, out, 1, n) && n[0] > 0) out[0]?.let { return it }
            }
            throw IllegalStateException("no EGL config")
        }
    }
}

private class Scene(private val ctx: Context) : GLSurfaceView.Renderer {
    @Volatile var place: ScenePlace? = null
    @Volatile var surgeUntil = 0L
    @Volatile var blinkAt = 0L
    @Volatile var trunk = false
    @Volatile var drawer = false
    var still = false

    private var w = 1; private var h = 1
    private var last = 0L
    private var t = 0f; private var run = 0f; private var speed = 1f
    private var base = 0.62f; private var amp = 0.26f; private var open = 0f; private var lamp = 1f; private var away = 0f

    private class Prog(val id: Int) {
        private val u = HashMap<String, Int>()
        fun loc(n: String) = u.getOrPut(n) { GLES20.glGetUniformLocation(id, n) }
        fun f(n: String, v: Float) = GLES20.glUniform1f(loc(n), v)
    }

    private lateinit var car: Prog
    private lateinit var lampP: Prog
    private lateinit var back: Prog
    private lateinit var mask: Prog
    private val buf = IntArray(4)
    private var nIndex = 0; private var nCar = 0; private var nPoint = 0; private var nLamp = 0

    private fun asset(n: String) = ctx.assets.open(n).bufferedReader().use { it.readText() }

    private fun prog(vs: String, fs: String, vararg attrs: String): Prog {
        val p = GLES20.glCreateProgram()
        for ((type, src) in listOf(GLES20.GL_VERTEX_SHADER to vs, GLES20.GL_FRAGMENT_SHADER to fs)) {
            val s = GLES20.glCreateShader(type)
            GLES20.glShaderSource(s, src); GLES20.glCompileShader(s)
            val ok = IntArray(1); GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0)
            if (ok[0] == 0) android.util.Log.e("NewHome", GLES20.glGetShaderInfoLog(s))
            GLES20.glAttachShader(p, s)
        }
        attrs.forEachIndexed { i, a -> GLES20.glBindAttribLocation(p, i, a) }
        GLES20.glLinkProgram(p)
        return Prog(p)
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        car = prog(asset("car.vert"), asset("car.frag"), "p", "n", "m")
        lampP = prog(asset("lamp.vert"), asset("lamp.frag"), "p")
        val quad = "attribute vec2 p;void main(){gl_Position=vec4(p,0.,1.);}"
        back = prog(quad, asset("back.frag"), "p")
        mask = prog(quad, asset("mask.frag"), "p")

        val raw = ctx.assets.open("car.bin").use { it.readBytes() }
        val all = ByteBuffer.allocateDirect(raw.size).order(ByteOrder.nativeOrder()).put(raw)
        val head = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
        val nFloat = head.getInt(0); nIndex = head.getInt(4); nCar = head.getInt(8)
        val nPf = head.getInt(12); nLamp = head.getInt(16); nPoint = nPf / 4
        GLES20.glGenBuffers(4, buf, 0)
        fun up(target: Int, id: Int, off: Int, bytes: Int) {
            all.position(off)
            GLES20.glBindBuffer(target, id)
            GLES20.glBufferData(target, bytes, all, GLES20.GL_STATIC_DRAW)
        }
        up(GLES20.GL_ARRAY_BUFFER, buf[0], 20, nFloat * 4)
        up(GLES20.GL_ELEMENT_ARRAY_BUFFER, buf[1], 20 + nFloat * 4, nIndex * 2)
        up(GLES20.GL_ARRAY_BUFFER, buf[2], 20 + nFloat * 4 + nIndex * 2, nPf * 4)
        val q = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder())
        q.asFloatBuffer().put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, buf[3])
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, 32, q, GLES20.GL_STATIC_DRAW)
        last = 0L
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) { w = width; h = height }

    private fun ease(v: Float, goal: Float, k: Float) = v + (goal - v) * min(1f, k)

    private fun step() {
        val now = SystemClock.uptimeMillis()
        val dt = if (last == 0L) 0.016f else min(0.05f, (now - last) / 1000f)
        last = now
        if (still) {
            base = if (trunk) -0.85f else 0.62f; open = if (trunk) 1f else 0f; away = if (drawer) 1f else 0f
            t = 1f; run = 2f; lamp = 1f; return
        }
        t += dt
        speed = ease(speed, if (now < surgeUntil) 8f else 1f, dt * 4)
        run += dt * speed
        if (run > 3000f) run = 0f
        base = ease(base, if (trunk) -0.85f else 0.62f, dt * 3)
        amp = ease(amp, if (trunk) 0.15f else 0.26f, dt * 3)
        open = ease(open, if (trunk) 1f else 0f, dt * 5)
        away = ease(away, if (drawer) 1f else 0f, dt * 6)
        val b = now - blinkAt
        lamp = ease(lamp, if (b in 0..169 || b in 340..509) 0.06f else 1f, dt * 22)
    }

    override fun onDrawFrame(gl: GL10?) {
        step()
        GLES20.glViewport(0, 0, w, h)
        GLES20.glDepthMask(true)
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        val p = place ?: return
        GLES20.glDisable(GLES20.GL_CULL_FACE)
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glDisable(GLES20.GL_BLEND)
        full(back) {
            GLES20.glUniform2f(back.loc("R"), w.toFloat(), h.toFloat())
            GLES20.glUniform3f(back.loc("G"), p.cx, p.horizon, 300f * p.unit)
        }

        // 一覧を開くと車は奥へ走り去る
        val ang = base + amp * sin(t * 0.35f + 0.4f)
        val dist = 8.8f + away * away * 26f
        val ex = -sin(ang) * dist; val ey = -cos(ang) * dist; val ez = 2.5f
        var fx = -ex; var fy = -ey; var fz = 0.72f - ez
        var l = sqrt(fx * fx + fy * fy + fz * fz); fx /= l; fy /= l; fz /= l
        var rx = fy; var ry = -fx; l = sqrt(rx * rx + ry * ry); rx /= l; ry /= l
        val ux = ry * fz; val uy = -rx * fz; val uz = rx * fy - ry * fx
        val basis = floatArrayOf(rx, ux, fx, ry, uy, fy, 0f, uz, fz)
        val k = floatArrayOf(p.cx * 2 / w - 1, 1 - p.cy * 2 / h, 2 * p.focal / w, 2 * p.focal / h)

        fun use(q: Prog, mir: Float) {
            GLES20.glUseProgram(q.id)
            GLES20.glUniformMatrix3fv(q.loc("B"), 1, false, basis, 0)
            GLES20.glUniform3f(q.loc("E"), ex, ey, ez)
            GLES20.glUniform4fv(q.loc("K"), 1, k, 0)
            q.f("mir", mir)
        }
        fun mesh(mir: Float, from: Int, count: Int) {
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, buf[0])
            GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, buf[1])
            use(car, mir)
            GLES20.glEnableVertexAttribArray(0); GLES20.glVertexAttribPointer(0, 3, GLES20.GL_FLOAT, false, 28, 0)
            GLES20.glEnableVertexAttribArray(1); GLES20.glVertexAttribPointer(1, 3, GLES20.GL_FLOAT, false, 28, 12)
            GLES20.glEnableVertexAttribArray(2); GLES20.glVertexAttribPointer(2, 1, GLES20.GL_FLOAT, false, 28, 24)
            car.f("T", t); car.f("S", run); car.f("op", open); car.f("gl0", lamp)
            GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
            GLES20.glDrawElements(GLES20.GL_TRIANGLES, count, GLES20.GL_UNSIGNED_SHORT, from * 2)
        }
        fun lights(mir: Float, a: Float) {
            GLES20.glDisableVertexAttribArray(1); GLES20.glDisableVertexAttribArray(2)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, buf[2])
            use(lampP, mir)
            GLES20.glEnableVertexAttribArray(0); GLES20.glVertexAttribPointer(0, 4, GLES20.GL_FLOAT, false, 16, 0)
            lampP.f("f", p.focal)
            GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE)
            GLES20.glDepthMask(false)
            fun pass(core: Float, big: Float, alpha: Float, from: Int, n: Int) {
                lampP.f("core", core); lampP.f("big", big); lampP.f("a", alpha)
                GLES20.glDrawArrays(GLES20.GL_POINTS, from, n)
            }
            pass(0f, 0.62f, 0.014f * lamp * a, 0, nLamp)
            pass(0f, 0.2f, 0.04f * lamp * a, 0, nLamp)
            pass(1f, 0.036f, 0.8f * lamp * a, 0, nLamp)
            if (open > 0.02f) pass(0f, 0.9f, 0.04f * open * a, nLamp, nPoint - nLamp)
            GLES20.glDepthMask(true)
        }

        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glEnable(GLES20.GL_BLEND)
        mesh(-1f, 0, nCar); lights(-1f, 0.4f)
        GLES20.glClear(GLES20.GL_DEPTH_BUFFER_BIT)
        mesh(1f, nCar, nIndex - nCar); mesh(1f, 0, nCar); lights(1f, 1f)

        // 操作部分の下は背景色へなじませる
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        full(mask) {
            GLES20.glUniform2f(mask.loc("R"), w.toFloat(), h.toFloat())
            GLES20.glUniform4f(mask.loc("Y"), p.cy + 78 * p.unit, p.cy + 138 * p.unit, 0f, 0f)
            mask.f("X", p.maskX); mask.f("A", away)
        }
    }

    private inline fun full(q: Prog, set: () -> Unit) {
        GLES20.glDisableVertexAttribArray(1); GLES20.glDisableVertexAttribArray(2)
        GLES20.glUseProgram(q.id); set()
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, buf[3])
        GLES20.glEnableVertexAttribArray(0)
        GLES20.glVertexAttribPointer(0, 2, GLES20.GL_FLOAT, false, 0, 0)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }
}
