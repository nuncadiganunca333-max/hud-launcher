package jp.hud.launcher

import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract

/**
 * 待ち受けでタスクを完了にしたとき、Googleカレンダーの「HUDタスク」の予定からも消す。
 * 朝のまとめは、カレンダーから消えたタスクを「完了」として扱うので、これで翌朝また出てこなくなる。
 */
object TaskCal {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("hud", Context.MODE_PRIVATE)

    fun canWrite(ctx: Context) =
        ctx.checkSelfPermission(android.Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED &&
            ctx.checkSelfPermission(android.Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    /** 完了にしたタスクの文面を控えておき、書き込めるなら消す */
    fun complete(ctx: Context, text: String) {
        val p = HashSet(prefs(ctx).getStringSet("tasks.calPending", emptySet()) ?: emptySet())
        p += text
        prefs(ctx).edit().putStringSet("tasks.calPending", p).apply()
        flush(ctx)
    }

    /** 完了を取り消したときは、まだ消していなければ控えから外す */
    fun undo(ctx: Context, text: String) {
        val p = HashSet(prefs(ctx).getStringSet("tasks.calPending", emptySet()) ?: emptySet())
        if (p.remove(text)) prefs(ctx).edit().putStringSet("tasks.calPending", p).apply()
    }

    fun hasPending(ctx: Context) = !(prefs(ctx).getStringSet("tasks.calPending", emptySet()) ?: emptySet()).isEmpty()

    fun flush(ctx: Context) {
        if (!canWrite(ctx)) return
        val app = ctx.applicationContext
        Thread {
            val p = HashSet(prefs(app).getStringSet("tasks.calPending", emptySet()) ?: emptySet())
            if (p.isEmpty()) return@Thread
            val left = HashSet<String>()
            for (t in p) if (!removeFromCalendar(app, t)) left += t
            // 見つからなかったもの（同期待ちなど）は次回また試す。古いものから50件を超えた分は捨てる
            prefs(app).edit().putStringSet("tasks.calPending", left.take(50).toSet()).apply()
        }.start()
    }

    private fun clean(title: String) = title.removePrefix("☐ ").removePrefix("〆 ").replace(Regex("（[^）]*まで）$"), "").trim()

    /** 見つかって消した（または書き換えた）ら true */
    private fun removeFromCalendar(ctx: Context, text: String): Boolean {
        val cr = ctx.contentResolver
        val since = System.currentTimeMillis() - 45L * 86400_000L
        var hit = false
        try {
            cr.query(CalendarContract.Events.CONTENT_URI,
                arrayOf(CalendarContract.Events._ID, CalendarContract.Events.TITLE, CalendarContract.Events.DESCRIPTION),
                "${CalendarContract.Events.DESCRIPTION} LIKE ? AND ${CalendarContract.Events.DELETED} = 0 AND ${CalendarContract.Events.DTSTART} >= ?",
                arrayOf("%HUDタスク%", since.toString()), null)?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0); val title = c.getString(1) ?: ""; val desc = c.getString(2) ?: ""
                    val lines = desc.replace("\r", "").split("\n")
                    val items = lines.filter { it.startsWith("・") }.map { it.removePrefix("・").trim() }
                    val uri = android.content.ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, id)
                    if (items.isEmpty()) {
                        if (clean(title) == text) { cr.delete(uri, null, null); hit = true }
                        continue
                    }
                    if (text !in items) continue
                    hit = true
                    val remain = items.filter { it != text }
                    if (remain.isEmpty()) { cr.delete(uri, null, null); continue }
                    // その「・」の行と、続く補足の行（次の「・」まで）を消す
                    val out = ArrayList<String>(); var skip = false
                    for (l in lines) {
                        if (l.startsWith("・")) skip = l.removePrefix("・").trim() == text
                        if (!skip) out += l
                    }
                    val newTitle = if (remain.size == 1) "☐ " + remain[0]
                        else title.replace(Regex("[0-9０-９]+件$"), "${remain.size}件")
                    cr.update(uri, ContentValues().apply {
                        put(CalendarContract.Events.DESCRIPTION, out.joinToString("\n"))
                        put(CalendarContract.Events.TITLE, newTitle)
                    }, null, null)
                }
            }
        } catch (e: Exception) { return false }
        return hit
    }
}
