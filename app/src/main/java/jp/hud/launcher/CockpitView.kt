package jp.hud.launcher

import android.content.Context
import android.graphics.*
import android.os.SystemClock
import android.text.TextPaint
import android.text.TextUtils
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import java.io.File
import java.util.Calendar
import java.util.Locale
import kotlin.math.*

/** コックピット風のホーム画面。開くと地図＋計器3つ、閉じると時計＋車のウィジェット。 */
class CockpitView(context: Context) : View(context) {

    interface Listener {
        /** talk / settings / apps / map / home / office / homeEdit / officeEdit / event / widget / music / prev / toggle / next */
        fun onCockpit(action: String)
        fun onCockpitWidgetRect(r: RectF)
    }

    class Event(val at: Long, val title: String)

    var listener: Listener? = null
    var stats = Stats()
    var media: MediaInfo? = null
        set(v) { field = v; invalidate() }
    var event: Event? = null
        set(v) { field = v; invalidate() }
    var widgetLinked = false
        set(v) { field = v; invalidate() }
    var lat = 35.02; var lon = 138.48
    var located = false

    private val CYAN = Color.rgb(120, 222, 255)
    private val PALE = Color.rgb(210, 245, 255)
    private val SOFT = Color.rgb(159, 211, 230)
    private val AMBER = Color.rgb(255, 179, 71)
    private val DARK = Color.rgb(1, 10, 20)
    private val PANEL = Color.rgb(4, 23, 38)
    private val KEY = Color.rgb(6, 38, 58)
    private val LINE = Color.rgb(63, 143, 174)

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create("sans-serif", Typeface.BOLD) }
    private val num = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD); textAlign = Paint.Align.CENTER }
    /** 白い地図を、暗い水色の地図に置き換える */
    private val mapPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
        fun row(gain: Float, base: Float) = floatArrayOf(-0.30f * gain, -0.59f * gain, -0.11f * gain, 0f, base + 255f * gain)
        colorFilter = ColorMatrixColorFilter(ColorMatrix(row(0.25f, 4f) + row(0.48f, 23f) + row(0.60f, 38f) + floatArrayOf(0f, 0f, 0f, 1f, 0f)))
    }
    private val tiles = MapTiles(File(context.cacheDir, "tiles")) { postInvalidate() }

    private var insetTop = 0f; private var insetBottom = 0f
    private var wide = true
    private var s = 1f; private var ox = 0f; private var oy = 0f
    private val hits = LinkedHashMap<String, RectF>()
    private val widgetPanel = RectF()
    private val dash = Path()
    private val path = Path()

    init { isHapticFeedbackEnabled = true }

    fun setInsets(top: Int, bottom: Int) { insetTop = top.toFloat(); insetBottom = bottom.toFloat(); if (width > 0) relayout() }
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) = relayout()

    private fun X(v: Float) = ox + v * s
    private fun Y(v: Float) = oy + v * s
    private fun box(l: Float, t: Float, r: Float, b: Float) = RectF(X(l), Y(t), X(r), Y(b))

    /** 設計上の大きさ：開いた画面 880×793、閉じた画面 360×840。下をそろえて、余った高さは上（地図）に回す */
    private fun relayout() {
        val W = width.toFloat(); val H = height.toFloat()
        if (W <= 0 || H <= 0) return
        wide = W / H > 0.75f
        hits.clear(); dash.reset()
        if (wide) {
            s = min(W / 880f, H / 793f); ox = (W - 880f * s) / 2; oy = H - 793f * s
            dash.moveTo(0f, Y(452f)); dash.quadTo(W / 2, Y(340f), W, Y(452f))
            widgetPanel.set(box(26f, 500f, 266f, 734f))
            hits["apps"] = RectF(W - 128 * s, insetTop + 22 * s, W - 24 * s, insetTop + 74 * s)
            hits["home"] = RectF(W - 128 * s, Y(250f), W - 24 * s, Y(302f))
            hits["office"] = RectF(W - 128 * s, Y(312f), W - 24 * s, Y(364f))
            hits["talk"] = box(290f, 428f, 590f, 728f)
            hits["prev"] = box(640f, 618f, 692f, 682f)
            hits["toggle"] = box(694f, 616f, 762f, 684f)
            hits["next"] = box(764f, 618f, 816f, 682f)
            hits["music"] = box(630f, 510f, 826f, 612f)
        } else {
            s = min(W / 360f, H / 840f); ox = (W - 360f * s) / 2; oy = H - 840f * s
            dash.moveTo(0f, Y(490f)); dash.quadTo(W / 2, Y(420f), W, Y(490f))
            widgetPanel.set(box(24f, 508f, 336f, 712f))
            hits["apps"] = box(24f, 726f, 336f, 786f)
            hits["talk"] = box(30f, 90f, 330f, 390f)
        }
        hits["widget"] = widgetPanel
        val m = 8 * s
        listener?.onCockpitWidgetRect(RectF(widgetPanel.left + m, widgetPanel.top + m, widgetPanel.right - m, widgetPanel.bottom - m))
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        val W = width.toFloat(); val H = height.toFloat()
        val now = Calendar.getInstance()
        // 焼き付き防止：計器の絵を、分ごとに数ピクセルだけずらす
        val min = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
        c.drawColor(DARK)
        c.save(); c.translate(sin(min * 0.7f) * 3f, cos(min * 0.45f) * 3f)
        if (wide) drawOpen(c, W, H, now) else drawCover(c, W, H, now)
        c.restore()
    }

    // ---------- 開いた画面 ----------
    private fun drawOpen(c: Canvas, W: Float, H: Float, now: Calendar) {
        drawMap(c, W)
        // 計器盤（地図の下側を覆う）
        path.set(dash); path.lineTo(W, H + 9); path.lineTo(0f, H + 9); path.close()
        fill.color = DARK; c.drawPath(path, fill)
        drawHorizon(c)

        text.textAlign = Paint.Align.RIGHT; text.textSize = 11 * s; text.color = SOFT
        c.drawText("地理院タイルを加工して作成", W - 24 * s, Y(386f), text)

        hits.remove("event")
        event?.let { e ->
            val tm = clock(e.at)
            num.textSize = 30 * s; text.textSize = 17 * s
            val tw = num.measureText(tm)
            val title = TextUtils.ellipsize(e.title, text, 260 * s, TextUtils.TruncateAt.END).toString()
            val r = RectF(24 * s, insetTop + 22 * s, 24 * s + 16 * s + tw + 10 * s + text.measureText(title) + 16 * s, insetTop + 74 * s)
            fill.color = DARK; c.drawRect(r, fill)
            num.textAlign = Paint.Align.LEFT; num.color = AMBER; c.drawText(tm, r.left + 16 * s, r.centerY() + 10.5f * s, num); num.textAlign = Paint.Align.CENTER
            text.textAlign = Paint.Align.LEFT; text.color = PALE; c.drawText(title, r.left + 26 * s + tw, r.centerY() + 8 * s, text)
            hits["event"] = r
        }
        key(c, hits["apps"]!!, "アプリ", 0f); key(c, hits["home"]!!, "自宅へ", 0f); key(c, hits["office"]!!, "会社へ", 0f)

        drawWidgetPanel(c)
        drawClock(c, 440f, 578f, 164f, now, weatherLine(), PALE)
        drawMusic(c)
    }

    private fun weatherLine(): String {
        val t = stats.temp ?: return ""
        return "${stats.weather} ${t.roundToInt()}℃"
    }

    // ---------- 閉じた画面 ----------
    private fun drawCover(c: Canvas, W: Float, H: Float, now: Calendar) {
        path.set(dash); path.lineTo(W, H + 9); path.lineTo(0f, H + 9); path.close()
        fill.color = PANEL; c.drawPath(path, fill)
        drawHorizon(c)
        val e = event
        drawClock(c, 180f, 240f, 160f, now, if (e != null) "${clock(e.at)} ${e.title}" else weatherLine(), if (e != null) AMBER else PALE)
        drawWidgetPanel(c)
        key(c, hits["apps"]!!, "アプリ", 30 * s)
    }

    // ---------- 部品 ----------
    private fun clock(ms: Long): String {
        val k = Calendar.getInstance().apply { timeInMillis = ms }
        return String.format(Locale.US, "%d:%02d", k.get(Calendar.HOUR_OF_DAY), k.get(Calendar.MINUTE))
    }

    private fun drawHorizon(c: Canvas) {
        stroke.strokeCap = Paint.Cap.BUTT; stroke.strokeWidth = 2.5f * s; stroke.color = CYAN; c.drawPath(dash, stroke)
    }

    private fun key(c: Canvas, r: RectF, label: String, radius: Float) {
        fill.color = KEY; c.drawRoundRect(r, radius, radius, fill)
        stroke.strokeWidth = 1.5f * s; stroke.color = LINE; c.drawRoundRect(r, radius, radius, stroke)
        text.textAlign = Paint.Align.CENTER; text.textSize = (if (wide) 15 else 17) * s; text.color = PALE
        c.drawText(label, r.centerX(), r.centerY() + text.textSize * 0.36f, text)
    }

    private fun dial(c: Canvas, x: Float, y: Float, r: Float) {
        fill.color = Color.rgb(2, 13, 24); c.drawCircle(x, y, r, fill)
        stroke.strokeWidth = 2 * s; stroke.color = Color.rgb(29, 74, 96); c.drawCircle(x, y, r, stroke)
        stroke.color = LINE
        for (k in 0 until 60) {
            val a = k * PI.toFloat() / 30; val r1 = r - 7 * s; val r2 = r - (if (k % 5 == 0) 17 else 13) * s
            c.drawLine(x + sin(a) * r1, y - cos(a) * r1, x + sin(a) * r2, y - cos(a) * r2, stroke)
        }
        stroke.strokeWidth = 5 * s; stroke.color = Color.rgb(12, 50, 71); c.drawCircle(x, y, r - 22 * s, stroke)
    }

    private fun arc(c: Canvas, x: Float, y: Float, r: Float, from: Float, sweep: Float, color: Int) {
        stroke.strokeWidth = 5 * s; stroke.color = color
        val q = r - 22 * s; c.drawArc(x - q, y - q, x + q, y + q, from - 90f, sweep, false, stroke)
    }

    /** 中央の時計。オレンジの帯は、12時間の文字盤で「いま」から「次の予定」まで */
    private fun drawClock(c: Canvas, dx: Float, dy: Float, dr: Float, now: Calendar, sub: String, subColor: Int) {
        val x = X(dx); val y = Y(dy); val r = dr * s
        dial(c, x, y, r)
        event?.let { e ->
            val left = (e.at - now.timeInMillis) / 3_600_000f
            if (left > 0f && left < 12f) {
                val h = now.get(Calendar.HOUR) + now.get(Calendar.MINUTE) / 60f
                arc(c, x, y, r, h * 30f, left * 30f, AMBER)
            }
        }
        val wd = "日月火水木金土"[now.get(Calendar.DAY_OF_WEEK) - 1]
        text.textAlign = Paint.Align.CENTER; text.textSize = 16 * s; text.color = SOFT
        c.drawText("${now.get(Calendar.MONTH) + 1}月${now.get(Calendar.DAY_OF_MONTH)}日（$wd）", x, y - 54 * s, text)
        num.textSize = 104 * s; num.color = PALE
        c.drawText(clock(now.timeInMillis), x, y + 34 * s, num)
        if (sub.isNotEmpty()) {
            text.textSize = 16 * s; text.color = subColor
            c.drawText(TextUtils.ellipsize(sub, text, r * 1.3f, TextUtils.TruncateAt.END).toString(), x, y + 72 * s, text)
        }
    }

    private fun drawWidgetPanel(c: Canvas) {
        val rr = 26 * s
        fill.color = Color.rgb(2, 13, 24); c.drawRoundRect(widgetPanel, rr, rr, fill)
        stroke.strokeWidth = 2 * s; stroke.color = LINE; c.drawRoundRect(widgetPanel, rr, rr, stroke)
        if (widgetLinked) return
        text.textAlign = Paint.Align.CENTER; text.textSize = 16 * s; text.color = PALE
        c.drawText("＋ ウィジェット", widgetPanel.centerX(), widgetPanel.centerY() + 6 * s, text)
    }

    private fun drawMusic(c: Canvas) {
        val x = X(728f); val y = Y(614f); val r = 120 * s
        dial(c, x, y, r)
        text.textAlign = Paint.Align.CENTER
        val m = media
        if (m == null) {
            text.textSize = 18 * s; text.color = PALE; c.drawText("音楽", x, y + 6 * s, text); return
        }
        if (m.duration > 0) {
            val pos = m.position + if (m.playing) ((SystemClock.elapsedRealtime() - m.updateTime) * m.speed).toLong() else 0L
            arc(c, x, y, r, 0f, 360f * (pos.toFloat() / m.duration).coerceIn(0f, 1f), CYAN)
        }
        text.textSize = 17 * s; text.color = PALE
        c.drawText(TextUtils.ellipsize(m.title, text, 148 * s, TextUtils.TruncateAt.END).toString(), x, y - 42 * s, text)
        text.textSize = 13 * s; text.color = SOFT
        c.drawText(TextUtils.ellipsize(m.artist, text, 160 * s, TextUtils.TruncateAt.END).toString(), x, y - 20 * s, text)
        val b = hits["toggle"]!!
        fill.color = CYAN; c.drawCircle(b.centerX(), b.centerY(), b.width() / 2, fill)
        fill.color = DARK
        if (m.playing) for (k in listOf(-9f, 3f)) c.drawRect(b.centerX() + k * s, b.centerY() - 11 * s, b.centerX() + (k + 6) * s, b.centerY() + 11 * s, fill)
        else tri(c, b.centerX() + 2 * s, b.centerY(), 12 * s, 1)
        fill.color = PALE
        for ((k, d) in listOf("prev" to -1, "next" to 1)) {
            val q = hits[k]!!
            tri(c, q.centerX(), q.centerY(), 8 * s, d)
            val bx = q.centerX() + d * 10 * s; c.drawRect(bx - 1.2f * s, q.centerY() - 8 * s, bx + 1.2f * s, q.centerY() + 8 * s, fill)
        }
    }

    private fun tri(c: Canvas, x: Float, y: Float, h: Float, dir: Int) {
        path.reset(); path.moveTo(x - dir * h * 0.8f, y - h); path.lineTo(x + dir * h, y); path.lineTo(x - dir * h * 0.8f, y + h); path.close()
        c.drawPath(path, fill)
    }

    // ---------- 地図（現在地が、見えている範囲の真ん中に来る） ----------
    private val Z = 16
    private fun drawMap(c: Canvas, W: Float) {
        val bottom = Y(452f)
        val px = W / 2; val py = (insetTop + Y(396f)) / 2 + 20 * s
        val size = 180 * s
        val n = 1 shl Z
        val tx = (lon + 180) / 360 * n
        val la = Math.toRadians(lat)
        val ty = (1 - ln(tan(la) + 1 / cos(la)) / PI) / 2 * n
        c.save(); c.clipRect(-4f, -4f, W + 4, bottom)
        c.drawColor(PANEL)
        val x0 = floor(tx - px / size - 0.1).toInt(); val x1 = floor(tx + (W - px) / size + 0.1).toInt()
        val y0 = floor(ty - py / size - 0.1).toInt(); val y1 = floor(ty + (bottom - py) / size).toInt()
        val dst = RectF()
        for (j in y0..y1) for (i in x0..x1) {
            val b = tiles.get(Z, i, j) ?: continue
            val l = px + ((i - tx) * size).toFloat(); val t = py + ((j - ty) * size).toFloat()
            dst.set(l, t, l + size + 0.6f, t + size + 0.6f)
            c.drawBitmap(b, null, dst, mapPaint)
        }
        c.restore()
        if (!located) return
        fill.color = Color.argb(60, 255, 179, 71); c.drawCircle(px, py, 24 * s, fill)
        fill.color = DARK; c.drawCircle(px, py, 10 * s, fill)
        fill.color = AMBER; c.drawCircle(px, py, 7.5f * s, fill)
    }

    // ---------- 操作 ----------
    private fun hitAt(x: Float, y: Float): String? {
        hits.entries.firstOrNull { it.value.contains(x, y) && it.key != "talk" }?.let { return it.key }
        hits["talk"]?.let { if (hypot(x - it.centerX(), y - it.centerY()) < it.width() / 2) return "talk" }
        return if (wide && y < Y(400f)) "map" else null
    }

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onSingleTapUp(e: MotionEvent): Boolean {
            var a = hitAt(e.x, e.y) ?: return true
            if (media == null && a in listOf("prev", "toggle", "next")) a = "music"
            performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            listener?.onCockpit(a); return true
        }
        override fun onLongPress(e: MotionEvent) {
            val a = hitAt(e.x, e.y)
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            listener?.onCockpit(when (a) { "home" -> "homeEdit"; "office" -> "officeEdit"; "widget" -> "widget"; else -> "settings" })
        }
        override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
            if (vy < -1000 && abs(vy) > abs(vx) * 1.2f) { listener?.onCockpit("apps"); return true }
            return false
        }
    })

    @Suppress("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent) = gestures.onTouchEvent(e)
}
