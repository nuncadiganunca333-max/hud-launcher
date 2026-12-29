package jp.hud.shelf

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import android.os.BatteryManager
import android.os.Bundle
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.util.SizeF
import android.widget.RemoteViews
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.min

/** 3つのウィジェットに共通の見た目 */
object Look {
    fun ink(c: Context) = if (Apps.prefs(c).getBoolean("dark", false)) 0xFF17181A.toInt() else Color.WHITE
    fun shade(c: Context) = if (Apps.prefs(c).getBoolean("dark", false)) 0x55FFFFFF else 0x66000000
    fun panel(c: Context, v: RemoteViews) = v.setInt(R.id.root, "setBackgroundResource", if (Apps.prefs(c).getBoolean("panel", false)) R.drawable.panel else 0)
    fun ids(c: Context, k: Class<*>): IntArray = AppWidgetManager.getInstance(c).getAppWidgetIds(ComponentName(c, k))

    fun all(c: Context) {
        val m = AppWidgetManager.getInstance(c)
        ids(c, CalendarWidget::class.java).forEach { CalendarWidget.draw(c, m, it) }
        ids(c, DateWidget::class.java).forEach { DateWidget.draw(c, m, it) }
        ids(c, ShelfWidget::class.java).forEach { ShelfWidget.draw(c, m, it) }
        midnight(c)
    }

    /** 日付が変わったらカレンダーの丸を進める */
    fun midnight(c: Context) {
        val at = LocalDate.now().plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() + 2000
        val pi = PendingIntent.getBroadcast(c, 9, Intent(c, Refresh::class.java).setAction("midnight"), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        c.getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
    }
}

class Refresh : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val r = goAsync()
        Thread { try { Look.all(c) } finally { r.finish() } }.start()
    }
}

// ---------- 月カレンダー ----------
class CalendarWidget : AppWidgetProvider() {
    override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) { ids.forEach { draw(c, m, it) }; Look.midnight(c) }
    override fun onAppWidgetOptionsChanged(c: Context, m: AppWidgetManager, id: Int, o: Bundle) = draw(c, m, id)

    companion object {
        fun draw(c: Context, m: AppWidgetManager, id: Int) {
            val o = m.getAppWidgetOptions(id)
            @Suppress("DEPRECATION")
            val sizes = o.getParcelableArrayList<SizeF>(AppWidgetManager.OPTION_APPWIDGET_SIZES)?.takeIf { it.isNotEmpty() }?.distinct()?.take(4) ?: listOf(SizeF(280f, 220f))
            val today = LocalDate.now(); val busy = busy(c, today)
            val views = sizes.associateWith { s ->
                RemoteViews(c.packageName, R.layout.w_calendar).apply {
                    Look.panel(c, this)
                    setImageViewBitmap(R.id.month, month(c, s, today, busy))
                    setContentDescription(R.id.month, "${today.monthValue}月のカレンダー。今日は${today.dayOfMonth}日。予定のある日は${busy.size}日")
                    setOnClickPendingIntent(R.id.root, open(c))
                }
            }
            m.updateAppWidget(id, if (views.size == 1) views.values.first() else RemoteViews(views))
        }

        private fun open(c: Context): PendingIntent {
            val g = "com.google.android.calendar"
            val i = Intent(Intent.ACTION_VIEW, Uri.parse("content://com.android.calendar/time/${System.currentTimeMillis()}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try { c.packageManager.getPackageInfo(g, 0); i.setPackage(g) } catch (_: PackageManager.NameNotFoundException) { }
            return PendingIntent.getActivity(c, 1, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }

        /** 今月のうち予定のある日 */
        private fun busy(c: Context, today: LocalDate): Set<Int> {
            if (c.checkSelfPermission(android.Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) return emptySet()
            val a = today.withDayOfMonth(1); val b = a.plusMonths(1).minusDays(1)
            val ja = a.toEpochDay() + 2440588; val jb = b.toEpochDay() + 2440588
            val out = HashSet<Int>()
            try {
                val uri = Uri.withAppendedPath(CalendarContract.Instances.CONTENT_BY_DAY_URI, "$ja/$jb")
                c.contentResolver.query(uri, arrayOf(CalendarContract.Instances.START_DAY, CalendarContract.Instances.END_DAY, CalendarContract.Instances.VISIBLE),
                    "${CalendarContract.Instances.ALL_DAY}=0 AND ${CalendarContract.Instances.SELF_ATTENDEE_STATUS}!=${CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED}", null, null)?.use { q ->
                    while (q.moveToNext()) if (q.getInt(2) == 1) for (d in maxOf(q.getLong(0), ja)..minOf(q.getLong(1), jb)) out += (d - ja + 1).toInt()
                }
            } catch (_: Exception) { }
            return out
        }

        private fun month(c: Context, s: SizeF, today: LocalDate, busy: Set<Int>): Bitmap {
            val d = min(c.resources.displayMetrics.density, 1400f / maxOf(s.width, s.height, 1f))
            val w = (s.width * d).toInt().coerceAtLeast(1); val h = (s.height * d).toInt().coerceAtLeast(1)
            val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); val g = Canvas(b)
            val first = today.withDayOfMonth(1); val lead = first.dayOfWeek.value % 7
            val rows = (lead + today.lengthOfMonth() + 6) / 7
            // 題字・曜日・週の行を等間隔に置き、横に広い枠では中央へ寄せる
            val line = h / (rows + 2.4f); val col = min((w - 16 * d) / 7f, line * 1.55f); val left = (w - col * 7) / 2
            val size = min(line * 0.42f, 17 * d)
            val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
                color = Look.ink(c); textAlign = Paint.Align.CENTER; setShadowLayer(5 * d, 0f, 0f, Look.shade(c))
            }
            fun text(t: String, x: Float, y: Float, k: Float, face: Typeface, a: Int, sp: Float = 0f) {
                p.textSize = size * k; p.typeface = face; p.letterSpacing = sp; p.alpha = a
                g.drawText(t, x, y - (p.ascent() + p.descent()) / 2, p)
            }
            val mid = Typeface.create("sans-serif-medium", Typeface.NORMAL); val reg = Typeface.create("sans-serif", Typeface.NORMAL)
            text(first.format(DateTimeFormatter.ofPattern("MMM yyyy", Locale.ENGLISH)).uppercase(), w / 2f, line * 0.6f, 0.92f, mid, 255, 0.14f)
            "SMTWTFS".forEachIndexed { i, ch -> text(ch.toString(), left + col * (i + 0.5f), line * 1.6f, 0.72f, reg, 190) }
            for (n in 1..today.lengthOfMonth()) {
                val i = lead + n - 1; val x = left + col * (i % 7 + 0.5f); val y = line * (2.6f + i / 7)
                val now = n == today.dayOfMonth
                text(n.toString(), x, y, 1f, if (now) mid else reg, if (n < today.dayOfMonth) 175 else 255)
                if (now) { p.style = Paint.Style.STROKE; p.strokeWidth = 1.2f * d; p.alpha = 255; g.drawCircle(x, y, size * 0.98f, p); p.style = Paint.Style.FILL }
                if (n in busy) { p.alpha = 255; g.drawCircle(x, y + line * 0.46f, size * 0.12f, p) }
            }
            return b
        }
    }
}

// ---------- 日付と時計 ----------
class DateWidget : AppWidgetProvider() {
    override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) { ids.forEach { draw(c, m, it) }; Look.midnight(c) }
    override fun onAppWidgetOptionsChanged(c: Context, m: AppWidgetManager, id: Int, o: Bundle) = draw(c, m, id)

    companion object {
        /** 輪は電池の残り。電池を使わないよう、約30分ごとの更新にとどめる */
        fun draw(c: Context, m: AppWidgetManager, id: Int) {
            val level = c.getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).coerceIn(0, 100)
            val s = (92 * c.resources.displayMetrics.density).toInt(); val b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888); val g = Canvas(b)
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = s * 0.034f; color = Look.ink(c); strokeCap = Paint.Cap.ROUND }
            val e = s * 0.04f
            p.alpha = 70; g.drawArc(e, e, s - e, s - e, 0f, 360f, false, p)
            p.alpha = 255; g.drawArc(e, e, s - e, s - e, -90f, 3.6f * level, false, p)
            val today = LocalDate.now()
            fun view(tall: Boolean) = RemoteViews(c.packageName, if (tall) R.layout.w_date_tall else R.layout.w_date).apply {
                Look.panel(c, this)
                setImageViewBitmap(R.id.ring, b); setContentDescription(R.id.ring, "電池 $level%")
                setTextViewText(R.id.week, today.format(DateTimeFormatter.ofPattern("EEE", Locale.ENGLISH)).uppercase())
                setTextViewText(R.id.month, today.format(DateTimeFormatter.ofPattern("MMM", Locale.ENGLISH)).uppercase() + if (tall) "" else " ·")
                for (t in intArrayOf(R.id.week, R.id.month, R.id.time, R.id.day)) setTextColor(t, Look.ink(c))
                setOnClickPendingIntent(R.id.root, PendingIntent.getActivity(c, 2, Intent(AlarmClock.ACTION_SHOW_ALARMS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE))
            }
            @Suppress("DEPRECATION")
            val sizes = m.getAppWidgetOptions(id).getParcelableArrayList<SizeF>(AppWidgetManager.OPTION_APPWIDGET_SIZES)?.distinct()?.take(6).orEmpty()
            // 縦に余裕のある枠では、輪・曜日・時刻を縦に積む
            m.updateAppWidget(id, if (sizes.isEmpty()) view(true) else RemoteViews(sizes.associateWith { view(it.height > 120 && it.width < it.height * 1.5f) }))
        }
    }
}

// ---------- アプリ棚 ----------
class ShelfWidget : AppWidgetProvider() {
    override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) = ids.forEach { draw(c, m, it) }

    override fun onReceive(c: Context, i: Intent) {
        super.onReceive(c, i)
        if (i.action != TAB) return
        val id = i.getIntExtra("id", -1)
        Apps.prefs(c).edit().putInt("tab:$id", i.getIntExtra("cat", 1)).commit()
        draw(c, AppWidgetManager.getInstance(c), id)
    }

    override fun onDeleted(c: Context, ids: IntArray) { val e = Apps.prefs(c).edit(); ids.forEach { e.remove("tab:$it") }; e.apply() }

    companion object {
        const val TAB = "jp.hud.shelf.TAB"

        fun draw(c: Context, m: AppWidgetManager, id: Int) {
            val cats = Apps.load(c).map { it.cat }.filter { it != Apps.HIDDEN }.distinct().sorted()
            val now = Apps.prefs(c).getInt("tab:$id", 1).let { if (it in cats) it else cats.firstOrNull() ?: 1 }
            val v = RemoteViews(c.packageName, R.layout.w_shelf)
            Look.panel(c, v)
            v.removeAllViews(R.id.tabs)
            for (k in cats) v.addView(R.id.tabs, RemoteViews(c.packageName, R.layout.tab).apply {
                setTextViewText(R.id.name, Apps.CATS[k])
                setTextColor(R.id.name, if (k == now) Look.ink(c) else Look.ink(c) and 0xFFFFFF or (0xB0 shl 24))
                setInt(R.id.line, "setBackgroundColor", if (k == now) Look.ink(c) else 0)
                setContentDescription(R.id.tab, Apps.CATS[k] + if (k == now) "（表示中）" else "")
                setOnClickPendingIntent(R.id.tab, PendingIntent.getBroadcast(c, id * 32 + k,
                    Intent(c, ShelfWidget::class.java).setAction(TAB).putExtra("id", id).putExtra("cat", k), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            })
            // 種類ごとに別の一覧として渡すと、切り替えが確実に反映される
            v.setRemoteAdapter(R.id.grid, Intent(c, ShelfService::class.java).setData(Uri.parse("shelf://$id/$now")))
            v.setPendingIntentTemplate(R.id.grid, PendingIntent.getActivity(c, 3, Intent(c, LaunchActivity::class.java), PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            m.updateAppWidget(id, v)
            m.notifyAppWidgetViewDataChanged(id, R.id.grid)
        }
    }
}
