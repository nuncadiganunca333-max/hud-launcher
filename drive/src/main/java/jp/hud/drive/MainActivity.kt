package jp.hud.drive

import android.app.Activity
import android.app.ActivityOptions
import android.app.AlertDialog
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.os.Build
import android.os.Bundle
import android.os.UserHandle
import android.provider.Settings
import android.util.TypedValue
import android.view.GestureDetector
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextClock
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.min

class App(val label: String, val comp: ComponentName, val user: UserHandle, val cat: Int, val icon: Bitmap) {
    val key get() = comp.packageName + "/" + comp.className
}

class MainActivity : Activity() {
    private val prefs by lazy { getSharedPreferences("home", MODE_PRIVATE) }
    private val launcher by lazy { getSystemService(LauncherApps::class.java) }
    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var root: Root
    private lateinit var scene: SceneView
    private lateinit var ui: FrameLayout
    private lateinit var slot: WidgetSlot
    private lateinit var host: AppWidgetHost
    private var apps: List<App> = emptyList()
    private var pendingId = -1

    private var car: Bitmap? = null
    private var picture: PictureView? = null
    private var editor: View? = null
    private val carFile get() = java.io.File(filesDir, "car.webp")

    private var home: View? = null
    private var drawer: View? = null
    private var chevron: View? = null
    private var list: ScrollView? = null
    private val heads = HashMap<Int, View>()
    private var opened = false
    private var resumed = false
    private var wide = false
    private var u = 1f
    private var top = 0
    private var bottom = 0

    private val thin by lazy { Typeface.createFromAsset(assets, "clock200.ttf") }
    private val plain by lazy { Typeface.createFromAsset(assets, "clock400.ttf") }

    private val changes = object : LauncherApps.Callback() {
        override fun onPackageRemoved(p: String, u: UserHandle) = load()
        override fun onPackageAdded(p: String, u: UserHandle) = load()
        override fun onPackageChanged(p: String, u: UserHandle) = load()
        override fun onPackagesAvailable(p: Array<out String>, u: UserHandle, r: Boolean) = load()
        override fun onPackagesUnavailable(p: Array<out String>, u: UserHandle, r: Boolean) = load()
    }

    /** 何もない所の操作（上へなぞる・車に触れる・長押し）をまとめて受ける */
    private inner class Root : FrameLayout(this@MainActivity) {
        private var x0 = 0f; private var y0 = 0f; private var swiped = false; private var fromTop = true
        private val g = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onSingleTapUp(e: MotionEvent): Boolean {
                if (car == null && onCar(e)) { scene.trunk = !scene.trunk; tick(this@Root) }
                return true
            }
            override fun onLongPress(e: MotionEvent) {
                if (swiped) return
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                if (onCar(e)) carMenu() else start(Intent(Settings.ACTION_HOME_SETTINGS))
            }
            private fun onCar(e: MotionEvent): Boolean {
                val p = scenePlace()
                val near = 24 * resources.displayMetrics.density
                return !opened && !swiped && abs(e.x - x0) < near && abs(e.y - y0) < near && abs(e.x - p.cx) < 190 * u && abs(e.y - p.cy) < 120 * u
            }
        })

        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
            super.onSizeChanged(w, h, ow, oh)
            if (w != ow || h != oh) post { build() }
        }

        override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
            scene.wake()
            return super.dispatchTouchEvent(ev)
        }

        // 一覧が先に指を取っても、いちばん上から下へなぞれば閉じられるようにする
        override fun requestDisallowInterceptTouchEvent(no: Boolean) = Unit

        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
            if (editor != null) return false
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> { x0 = ev.x; y0 = ev.y; swiped = false; fromTop = list?.canScrollVertically(-1) != true }
                MotionEvent.ACTION_MOVE -> if (!wide && !swiped) {
                    val dy = ev.y - y0; val far = 36 * resources.displayMetrics.density
                    if (abs(dy) > far && abs(dy) > abs(ev.x - x0) * 1.5f) {
                        if (!opened && dy < 0) { swiped = true; toggle(true); return true }
                        if (opened && dy > 0 && fromTop) { swiped = true; toggle(false); return true }
                    }
                }
            }
            return false
        }

        override fun onTouchEvent(ev: MotionEvent): Boolean {
            g.onTouchEvent(ev)
            if (ev.actionMasked == MotionEvent.ACTION_MOVE) onInterceptTouchEvent(ev)
            return true
        }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.setDecorFitsSystemWindows(false)
        window.isNavigationBarContrastEnforced = false
        window.isStatusBarContrastEnforced = false
        host = AppWidgetHost(this, 5120)
        if (carFile.exists()) car = android.graphics.BitmapFactory.decodeFile(carFile.path)
        scene = SceneView(this)
        root = Root().apply { setBackgroundColor(PictureView.BG) }
        ui = FrameLayout(this)
        root.addView(scene, FrameLayout.LayoutParams(-1, -1))
        root.addView(ui, FrameLayout.LayoutParams(-1, -1))
        slot = WidgetSlot(this).apply {
            onHold = { performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); widgetMenu() }
            onTouched = { w ->
                val s = w.lowercase()
                if (s.contains("トランク") || s.contains("trunk")) scene.trunk = !scene.trunk else scene.blink()
            }
        }
        setContentView(root)
        root.setOnApplyWindowInsetsListener { _, ins ->
            val b = ins.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            if (b.top != top || b.bottom != bottom) { top = b.top; bottom = b.bottom; root.post { build() } }
            ins
        }
        launcher.registerCallback(changes)
        load()
    }

    override fun onStart() { super.onStart(); try { host.startListening() } catch (_: Exception) { } }
    override fun onStop() { super.onStop(); try { host.stopListening() } catch (_: Exception) { } }
    override fun onResume() { super.onResume(); resumed = true; if (car == null) scene.start() }
    override fun onPause() { super.onPause(); resumed = false; scene.stop() }
    override fun onDestroy() { launcher.unregisterCallback(changes); worker.shutdown(); super.onDestroy() }
    override fun onNewIntent(intent: Intent?) { super.onNewIntent(intent); endEdit(); toggle(false); scene.trunk = false; list?.scrollTo(0, 0) }
    override fun onConfigurationChanged(c: Configuration) { super.onConfigurationChanged(c); root.post { build() } }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { if (editor != null) endEdit() else if (opened) toggle(false) }

    // ---------- アプリ ----------
    private fun load() {
        if (worker.isShutdown) return
        val px = (62 * resources.displayMetrics.density).toInt()
        worker.execute {
            val out = ArrayList<App>()
            for (user in launcher.profiles) for (a in try { launcher.getActivityList(null, user) } catch (_: Exception) { emptyList() }) {
                if (a.componentName.packageName == packageName) continue
                val label = a.label.toString()
                val icon = try { Icons.make(a.componentName.packageName, a.getIcon(0), px) } catch (_: Exception) { Icons.make(a.componentName.packageName, null, px) }
                out += App(label, a.componentName, user, AppText.categoryOf(label, a.componentName.packageName, a.applicationInfo.category), icon)
            }
            out.sortBy { AppText.norm(it.label) }
            runOnUiThread { if (!isDestroyed) { apps = out; build() } }
        }
    }

    private fun favorites(): List<App> {
        val saved = prefs.getString("fav", null)?.split("|")
        if (saved != null) return saved.mapNotNull { k -> apps.firstOrNull { it.key == k } }
        val want = listOf(listOf("com.google.android.gm"), listOf("com.google.android.calendar", "com.samsung.android.calendar"),
            listOf("com.Slack"), listOf("com.anthropic.claude"), listOf("com.google.android.apps.maps"),
            listOf("com.samsung.android.dialer", "com.google.android.dialer"), listOf("jp.naver.line.android"), listOf("com.sec.android.app.camera"),
            listOf("com.sec.android.gallery3d", "com.google.android.apps.photos"), listOf("com.android.chrome", "com.sec.android.app.sbrowser"),
            listOf("jp.ne.paypay.android.app"), listOf("com.android.settings"))
        val hit = want.mapNotNull { l -> l.firstNotNullOfOrNull { p -> apps.firstOrNull { it.comp.packageName == p } } }
        return (hit + apps.filter { it !in hit }).take(8)
    }

    private fun swap(index: Int) {
        AlertDialog.Builder(this).setItems(apps.map { it.label }.toTypedArray()) { _, i ->
            val f = favorites().toMutableList()
            if (index in f.indices) f[index] = apps[i]
            prefs.edit().putString("fav", f.joinToString("|") { it.key }).apply()
            build()
        }.show()
    }

    private fun launch(a: App, from: View) {
        tick(from); scene.surge(420)
        try {
            launcher.startMainActivity(a.comp, a.user, null, ActivityOptions.makeScaleUpAnimation(from, 0, 0, from.width, from.height).toBundle())
        } catch (_: Exception) { Toast.makeText(this, "${a.label}を開けませんでした", Toast.LENGTH_SHORT).show() }
    }

    private fun info(a: App) {
        try { launcher.startAppDetailsActivity(a.comp, a.user, null, null) } catch (_: Exception) { }
    }

    private fun start(i: Intent) { try { startActivity(i) } catch (_: Exception) { } }
    private fun tick(v: View) { v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP) }

    // ---------- 画面 ----------
    private fun px(v: Float) = (v * u).toInt()
    private fun box(x: Float, y: Float, w: Float, h: Float) = FrameLayout.LayoutParams(px(w), px(h)).apply { leftMargin = px(x); topMargin = px(y) }

    /** 縦の余りは時計と車のまわりに振り分ける。戻り値はデザイン上の単位 */
    private fun hu() = root.height / u
    private fun botU() = maxOf(hu() - bottom / u - 10f, 0f)
    private fun slotY() = if (wide) hu() / 2 + 212f else botU() - 412f
    private fun carY() = if (wide) hu() / 2 + 61f else slotY() - 144f

    private fun scenePlace(): ScenePlace {
        val cx = if (wide) 220f else root.width / u / 2
        return ScenePlace(cx * u, carY() * u, (carY() - 10f) * u, (if (wide) 690f else 610f) * u, u,
            if (wide) 440f * u else root.width * 100f)
    }

    private fun build() {
        val w = root.width; val h = root.height
        if (w == 0 || h == 0) return
        val was = wide
        wide = w / resources.displayMetrics.density >= 600 && w > h * 0.8f
        u = if (wide) min(w / 832f, h / 750f) else min(w / 400f, h / 860f)
        if (wide != was) { opened = false; scene.drawer = false }
        val adjusting = editor != null
        endEdit()
        scene.visibility = if (car == null) View.VISIBLE else View.GONE
        scene.place(scenePlace())
        val keep = list?.scrollY ?: 0
        (slot.parent as? android.view.ViewGroup)?.removeView(slot)
        ui.removeAllViews(); heads.clear(); home = null; drawer = null; chevron = null; list = null; picture = null
        car?.let { b ->
            val fw = if (wide) 440f else w / u; val fh = fw * 0.7f
            val saved = prefs.getString("car", null)?.split(",")?.mapNotNull { it.toFloatOrNull() }?.takeIf { it.size == 3 }?.toFloatArray()
            picture = PictureView(this, b, saved).also { ui.addView(it, box(0f, carY() - fh / 2, fw, fh)) }
        }
        clock()
        val sw = if (wide) 336f else 344f
        val left = if (wide) 220f - sw / 2 else (w / u - sw) / 2
        ui.addView(slot, box(left, slotY(), sw, 130f))
        restoreWidget()
        slot.animate().cancel(); slot.alpha = 1f; slot.visibility = View.VISIBLE
        if (wide) {
            val x = 440f
            drawer = apps(368f + (w / u - 832f).coerceAtLeast(0f), hu() - top / u - bottom / u - 24f).also {
                ui.addView(it, (it.layoutParams as FrameLayout.LayoutParams).apply { leftMargin = px(x); topMargin = top + px(12f) })
            }
        } else {
            home = favGrid(w / u - 28f).also { ui.addView(it, box(14f, botU() - 268f, w / u - 28f, 200f)) }
            val dy = top / u + 140f
            drawer = apps(w / u - 28f, botU() - 56f - dy).also {
                ui.addView(it, (it.layoutParams as FrameLayout.LayoutParams).apply { leftMargin = px(14f); topMargin = px(dy) })
                it.pivotX = px(w / u / 2 - 14f).toFloat(); it.pivotY = (carY() - dy) * u
            }
            chevron = Chevron().also { c ->
                c.setOnClickListener { tick(c); toggle(!opened) }
                ui.addView(c, box(w / u / 2 - 60f, botU() - 52f, 120f, 48f))
            }
            settle(false)
        }
        if (keep > 0) list?.post { list?.scrollTo(0, keep) }
        if (adjusting) edit()
    }

    private fun clock() {
        val y = if (wide) maxOf(top / u + 12f, hu() / 2 - 315f) else maxOf(top / u + 14f, 52f)
        fun text(f: String, face: Typeface, size: Float, color: Int) = TextClock(this).apply {
            format12Hour = f; format24Hour = f; typeface = face; gravity = Gravity.CENTER; includeFontPadding = false
            setTextSize(TypedValue.COMPLEX_UNIT_PX, size * u); setTextColor(color)
        }
        val full = if (wide) 440f else root.width / u
        val s = if (wide) 88f else 76f
        ui.addView(text("H:mm", thin, s, Color.WHITE).apply {
            letterSpacing = -0.03f; setOnClickListener { start(Intent(android.provider.AlarmClock.ACTION_SHOW_ALARMS)) }
        }, box(full / 2 - 130f, y - s * 0.2f, 260f, s * 1.5f))
        ui.addView(text("M月d日 EEEE", plain, if (wide) 16f else 15f, 0xFFA6A8AD.toInt()), box(full / 2 - 130f, y + s * 1.06f + 4f, 260f, 26f))
    }

    private fun cell(a: App, size: Float, h: Float, hold: () -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
        background = RippleDrawable(ColorStateList.valueOf(0x2EFFFFFF), null, null)
        contentDescription = a.label
        addView(ImageView(context).apply { setImageDrawable(BitmapDrawable(resources, a.icon)) }, LinearLayout.LayoutParams(px(size), px(size)))
        addView(TextView(context).apply {
            text = a.label; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 12f * u); setTextColor(0xFFE4E5E8.toInt()); includeFontPadding = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(-1, px(18f)))
        minimumHeight = px(h)
        setOnClickListener { launch(a, it) }
        setOnLongClickListener { hold(); true }
    }

    private fun rows(into: LinearLayout, cells: List<View>, h: Float) {
        cells.chunked(4).forEach { r ->
            val row = LinearLayout(this)
            r.forEach { row.addView(it, LinearLayout.LayoutParams(0, -1, 1f)) }
            repeat(4 - r.size) { row.addView(View(this), LinearLayout.LayoutParams(0, -1, 1f)) }
            into.addView(row, LinearLayout.LayoutParams(-1, px(h)))
        }
    }

    private fun favGrid(@Suppress("UNUSED_PARAMETER") w: Float) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        rows(this, favorites().mapIndexed { i, a -> cell(a, 62f, 96f) { swap(i) } }, 98f)
    }

    private val short = listOf("", "仕事", "連絡", "動画", "写真", "ゲーム", "移動", "買い物", "その他")
    private val order = listOf(1, 2, 6, 7, 4, 3, 5, 8)

    /** 種類ごとに並べた全アプリと、その種類へ飛ぶ見出し */
    private fun apps(w: Float, h: Float): View {
        val groups = order.mapNotNull { c -> apps.filter { it.cat == c }.takeIf { it.isNotEmpty() }?.let { c to it } }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        groups.forEach { (c, l) ->
            val t = TextView(this).apply {
                text = short[c]; setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * u); setTextColor(0xFF9A9CA2.toInt())
                gravity = Gravity.CENTER_VERTICAL; setPadding(px(14f), 0, 0, 0)
            }
            heads[c] = t
            col.addView(t, LinearLayout.LayoutParams(-1, px(30f)))
            rows(col, l.map { a -> cell(a, 56f, 84f) { info(a) } }, 86f)
        }
        val sv = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false; isVerticalFadingEdgeEnabled = true; setFadingEdgeLength(px(26f)); clipToPadding = false
            setPadding(0, 0, 0, px(24f)); addView(col)
        }
        list = sv
        val bar = LinearLayout(this)
        groups.forEach { (c, _) ->
            bar.addView(TextView(this).apply {
                text = short[c]; gravity = Gravity.CENTER; maxLines = 1
                setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f * u); setTextColor(0xFFC9CACE.toInt())
                background = RippleDrawable(ColorStateList.valueOf(0x2EFFFFFF), null, null)
                setOnClickListener { tick(it); heads[c]?.let { v -> sv.smoothScrollTo(0, v.top) } }
            }, LinearLayout.LayoutParams(0, -1, 1f))
        }
        return FrameLayout(this).apply {
            addView(sv, FrameLayout.LayoutParams(-1, px(h - 50f)))
            addView(bar, FrameLayout.LayoutParams(-1, px(46f), Gravity.BOTTOM))
            layoutParams = FrameLayout.LayoutParams(px(w), px(h))
        }
    }

    private inner class Chevron : View(this@MainActivity) {
        private val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.STROKE; color = Color.WHITE
            strokeCap = android.graphics.Paint.Cap.ROUND; strokeJoin = android.graphics.Paint.Join.ROUND
        }
        override fun onDraw(c: android.graphics.Canvas) {
            p.strokeWidth = 2.1f * u
            val x = width / 2f; val y = height / 2f; val a = 10f * u; val b = 4.4f * u
            c.drawLines(floatArrayOf(x - a, y + b, x, y - b, x, y - b, x + a, y + b), p)
        }
    }

    private fun toggle(open: Boolean) {
        if (wide || opened == open || editor != null) return
        opened = open
        scene.trunk = false; scene.surge(520); scene.drawer = open
        settle(true)
    }

    private fun settle(anim: Boolean) {
        val d = drawer ?: return
        val hide = listOfNotNull(home, slot, picture)
        chevron?.contentDescription = if (opened) "戻る" else "すべてのアプリ"
        if (!anim) {
            (hide + d).forEach { it.animate().cancel() }
            d.alpha = if (opened) 1f else 0f; d.scaleX = if (opened) 1f else 0.5f; d.scaleY = d.scaleX
            d.visibility = if (opened) View.VISIBLE else View.INVISIBLE
            hide.forEach { it.alpha = if (opened) 0f else 1f; it.visibility = if (opened) View.INVISIBLE else View.VISIBLE }
            chevron?.rotation = if (opened) 180f else 0f
            return
        }
        val ms = 380L
        d.visibility = View.VISIBLE; hide.forEach { it.visibility = View.VISIBLE }
        if (opened) { d.scaleX = 0.35f; d.scaleY = 0.35f; d.alpha = 0f }
        d.animate().alpha(if (opened) 1f else 0f).scaleX(if (opened) 1f else 0.5f).scaleY(if (opened) 1f else 0.5f)
            .setDuration(ms).setInterpolator(DecelerateInterpolator(2f)).withEndAction { if (!opened) d.visibility = View.INVISIBLE }.start()
        hide.forEach { v -> v.animate().alpha(if (opened) 0f else 1f).setDuration(ms / 2).withEndAction { if (opened) v.visibility = View.INVISIBLE }.start() }
        chevron?.animate()?.rotation(if (opened) 180f else 0f)?.setDuration(ms)?.start()
    }

    // ---------- 車の画像 ----------
    private fun carMenu() {
        val names = if (car == null) arrayOf("画像を選ぶ") else arrayOf("位置を合わせる", "画像を選ぶ", "立体の車に戻す")
        AlertDialog.Builder(this).setItems(names) { _, i ->
            when (names[i]) {
                "位置を合わせる" -> edit()
                "画像を選ぶ" -> pickCar()
                else -> { carFile.delete(); prefs.edit().remove("car").apply(); car = null; build(); if (resumed) scene.start() }
            }
        }.show()
    }

    @Suppress("DEPRECATION")
    private fun pickCar() {
        val i = if (Build.VERSION.SDK_INT >= 33) Intent(android.provider.MediaStore.ACTION_PICK_IMAGES).setType("image/*")
        else Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE)
        try { startActivityForResult(i, PICTURE) } catch (_: Exception) { Toast.makeText(this, "画像を選ぶ画面を開けませんでした", Toast.LENGTH_SHORT).show() }
    }

    /** 選んだ画像はアプリの中に写しを取り、外へは出さない */
    private fun saveCar(uri: android.net.Uri) = worker.execute {
        val b = try {
            android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(contentResolver, uri)) { d, info, _ ->
                d.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
                val k = maxOf(info.size.width, info.size.height) / 2800f
                if (k > 1) d.setTargetSize((info.size.width / k).toInt(), (info.size.height / k).toInt())
            }.also { b -> carFile.outputStream().use { b.compress(Bitmap.CompressFormat.WEBP_LOSSLESS, 60, it) } }
        } catch (_: Exception) { null }
        runOnUiThread {
            if (isDestroyed) return@runOnUiThread
            if (b == null) { Toast.makeText(this, "この画像は読み込めませんでした", Toast.LENGTH_SHORT).show(); return@runOnUiThread }
            prefs.edit().remove("car").apply()
            scene.stop(); car = b; build(); edit()
        }
    }

    /** なぞって動かし、つまんで大きさを変える */
    private fun edit() {
        val p = picture ?: return
        endEdit()
        listOfNotNull(home, slot, chevron, drawer.takeIf { wide }).forEach { it.alpha = 0.12f }
        editor = FrameLayout(this).apply {
            setOnTouchListener { v, ev -> if (ev.actionMasked == MotionEvent.ACTION_UP) v.performClick(); p.move(ev) }
            addView(TextView(context).apply {
                text = "決定"; gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_PX, 16f * u); setTextColor(0xFF141518.toInt())
                background = GradientDrawable().apply { cornerRadius = 28f * u; setColor(0xFFE4E5E8.toInt()) }
                setOnClickListener { tick(it); endEdit() }
            }, box((if (wide) 220f else root.width / u / 2) - 80f, slotY() + 37f, 160f, 56f))
        }.also { ui.addView(it, FrameLayout.LayoutParams(-1, -1)) }
    }

    private fun endEdit() {
        val e = editor ?: return
        editor = null; ui.removeView(e)
        picture?.let { prefs.edit().putString("car", it.place.joinToString(",")).apply() }
        listOfNotNull(home, slot, chevron, drawer.takeIf { wide }).forEach { it.alpha = 1f }
    }

    // ---------- テスラ公式ウィジェット ----------
    private fun restoreWidget() {
        val awm = AppWidgetManager.getInstance(this)
        val id = prefs.getInt("widget", -1)
        val info = if (id == -1) null else awm.getAppWidgetInfo(id)
        if (info != null) {
            if (slot.childCount == 0 || slot.tag != id) {
                val v = host.createView(applicationContext, id, info); v.setAppWidget(id, info)
                slot.background = null; slot.show(v); slot.tag = id
            }
            return
        }
        slot.clear(); slot.tag = null
        slot.addView(TextView(this).apply {
            text = "テスラのウィジェットを置く"; gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 15f * u); setTextColor(Color.WHITE)
            background = RippleDrawable(ColorStateList.valueOf(0x38FFFFFF), GradientDrawable().apply {
                cornerRadius = 30f * u; setColor(0xFF222326.toInt())
            }, null)
            setOnClickListener { tick(it); pickWidget() }
        }, FrameLayout.LayoutParams(-1, px(60f), Gravity.CENTER))
    }

    private fun widgetMenu() {
        AlertDialog.Builder(this).setItems(arrayOf("ウィジェットを選び直す", "ウィジェットを外す")) { _, i ->
            if (i == 0) pickWidget() else { dropWidget(); restoreWidget() }
        }.show()
    }

    private fun dropWidget() {
        val old = prefs.getInt("widget", -1)
        if (old != -1) host.deleteAppWidgetId(old)
        prefs.edit().remove("widget").apply()
    }

    private fun pickWidget() {
        val list = AppWidgetManager.getInstance(this).installedProviders.filter {
            it.provider.packageName.contains("tesla", true) &&
                (it.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_HIDE_FROM_PICKER) == 0
        }
        when (list.size) {
            0 -> Toast.makeText(this, "テスラアプリのウィジェットが見つかりません", Toast.LENGTH_LONG).show()
            1 -> bind(list[0])
            else -> AlertDialog.Builder(this).setItems(list.map { it.loadLabel(packageManager) }.toTypedArray()) { _, i -> bind(list[i]) }.show()
        }
    }

    @Suppress("DEPRECATION")
    private fun bind(info: AppWidgetProviderInfo) {
        val id = host.allocateAppWidgetId(); pendingId = id
        if (AppWidgetManager.getInstance(this).bindAppWidgetIdIfAllowed(id, info.profile, info.provider, null)) configure(id)
        else startActivityForResult(Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE, info.profile), BIND)
    }

    private fun configure(id: Int) {
        val info = AppWidgetManager.getInstance(this).getAppWidgetInfo(id) ?: return
        val optional = Build.VERSION.SDK_INT >= 31 &&
            (info.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_CONFIGURATION_OPTIONAL) != 0
        if (info.configure != null && !optional) try {
            host.startAppWidgetConfigureActivityForResult(this, id, 0, CONFIG, null); return
        } catch (_: Exception) { }
        finishWidget(id)
    }

    private fun finishWidget(id: Int) {
        val old = prefs.getInt("widget", -1)
        if (old != -1 && old != id) host.deleteAppWidgetId(old)
        prefs.edit().putInt("widget", id).apply()
        pendingId = -1
        restoreWidget()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == PICTURE) { data?.data?.takeIf { resultCode == RESULT_OK }?.let { saveCar(it) }; return }
        val id = pendingId
        if (id == -1) return
        if (resultCode != RESULT_OK) { host.deleteAppWidgetId(id); pendingId = -1; return }
        when (requestCode) { BIND -> configure(id); CONFIG -> finishWidget(id) }
    }

    private companion object { const val BIND = 1; const val CONFIG = 2; const val PICTURE = 3 }
}
