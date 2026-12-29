package jp.hud.shelf

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.os.Bundle
import android.os.UserManager
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import android.widget.Toast

class ShelfService : RemoteViewsService() {
    override fun onGetViewFactory(i: Intent): RemoteViewsFactory = Shelf(applicationContext, i.data?.lastPathSegment?.toIntOrNull() ?: 1)

    private class Shelf(val c: Context, val cat: Int) : RemoteViewsFactory {
        private var list = emptyList<App>()
        override fun onCreate() = Unit
        override fun onDataSetChanged() { list = Apps.load(c).filter { it.cat == cat } }
        override fun onDestroy() = Unit
        override fun getCount() = list.size
        override fun getViewAt(n: Int): RemoteViews {
            val v = RemoteViews(c.packageName, R.layout.cell)
            val a = list.getOrNull(n) ?: return v
            v.setImageViewBitmap(R.id.icon, a.icon((46 * c.resources.displayMetrics.density).toInt()))
            v.setTextViewText(R.id.label, a.label); v.setTextColor(R.id.label, Look.ink(c))
            v.setOnClickFillInIntent(R.id.cell, Intent().putExtra("comp", a.comp.flattenToString()).putExtra("user", a.serial))
            return v
        }
        override fun getLoadingView(): RemoteViews? = RemoteViews(c.packageName, R.layout.cell)
        override fun getViewTypeCount() = 1
        override fun getItemId(n: Int) = list.getOrNull(n)?.key?.hashCode()?.toLong() ?: n.toLong()
        override fun hasStableIds() = true
    }
}

/** ウィジェットからは直接アプリを開けないため、見えない画面を一瞬はさむ */
class LaunchActivity : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val comp = intent.getStringExtra("comp")?.let(ComponentName::unflattenFromString)
        val user = getSystemService(UserManager::class.java).getUserForSerialNumber(intent.getLongExtra("user", 0))
        try { getSystemService(LauncherApps::class.java).startMainActivity(comp!!, user!!, null, null) }
        catch (_: Exception) { Toast.makeText(this, "アプリを開けませんでした", Toast.LENGTH_SHORT).show(); Look.all(this) }
        finish()
    }
}
