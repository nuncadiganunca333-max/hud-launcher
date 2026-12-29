package jp.hud.shelf

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.pm.PackageManager
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.BaseAdapter
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors

/** ウィジェットを置く・見た目を決める・種類を直す */
class MainActivity : Activity() {
    private val d by lazy { resources.displayMetrics.density }
    private val worker = Executors.newSingleThreadExecutor()
    private var apps = emptyList<Pair<App, android.graphics.Bitmap>>()
    private lateinit var list: ListView
    private lateinit var head: LinearLayout
    private fun px(v: Int) = (v * d).toInt()

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.setDecorFitsSystemWindows(false)
        head = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(px(24), 0, px(24), px(8)) }
        list = ListView(this).apply {
            divider = null; clipToPadding = false; addHeaderView(head, null, false); adapter = rows
            setOnItemClickListener { _, _, n, _ -> apps.getOrNull(n - 1)?.first?.let(::move) }
            setOnApplyWindowInsetsListener { v, i -> val s = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()); v.setPadding(s.left, s.top + px(12), s.right, s.bottom + px(16)); i }
        }
        setContentView(list)
    }

    override fun onResume() { super.onResume(); head(); load() }
    override fun onDestroy() { worker.shutdown(); super.onDestroy() }

    private fun load() = worker.execute {
        val l = Apps.load(this).map { it to it.icon(px(40)) }
        Look.all(applicationContext)
        runOnUiThread { apps = l; rows.notifyDataSetChanged() }
    }

    private fun head() {
        head.removeAllViews()
        title("ホームに置く")
        for ((n, k) in listOf("月カレンダー" to CalendarWidget::class.java, "日付と時計" to DateWidget::class.java, "アプリ棚" to ShelfWidget::class.java)) button(n) {
            val m = AppWidgetManager.getInstance(this)
            if (!m.requestPinAppWidget(ComponentName(this, k), null, null)) Toast.makeText(this, "ホームを長押しして「ウィジェット」から置いてください", Toast.LENGTH_LONG).show()
        }
        title("見た目")
        val p = Apps.prefs(this)
        val dark = p.getBoolean("dark", false); val panel = p.getBoolean("panel", false)
        button("文字の色", if (dark) "黒" else "白") { p.edit().putBoolean("dark", !dark).apply(); redraw() }
        button("背景", if (panel) "うっすら黒" else "なし") { p.edit().putBoolean("panel", !panel).apply(); redraw() }
        if (checkSelfPermission(Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED)
            button("予定のある日に印を付ける", "許可する") { requestPermissions(arrayOf(Manifest.permission.READ_CALENDAR), 1) }
        title("アプリの種類")
    }

    override fun onRequestPermissionsResult(r: Int, p: Array<out String>, g: IntArray) {
        super.onRequestPermissionsResult(r, p, g)
        if (g.firstOrNull() != PackageManager.PERMISSION_GRANTED && !shouldShowRequestPermissionRationale(Manifest.permission.READ_CALENDAR))
            startActivity(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:$packageName")))
        redraw()
    }

    private fun redraw() { head(); worker.execute { Look.all(applicationContext) } }

    private fun move(a: App) {
        val use = Apps.CATS.indices.filter { Apps.CATS[it].isNotEmpty() }
        AlertDialog.Builder(this).setTitle(a.label).setSingleChoiceItems(use.map { Apps.CATS[it] }.toTypedArray(), use.indexOf(a.cat)) { dlg, i ->
            Apps.prefs(this).edit().putInt("cat:${a.key}", use[i]).apply(); dlg.dismiss(); load()
        }.show()
    }

    private fun title(t: String) = head.addView(TextView(this).apply { text = t; textSize = 13f; setTextColor(0xFF9A9CA2.toInt()); setPadding(px(4), px(22), 0, px(8)) })

    private fun button(name: String, value: String = "", tap: () -> Unit) = head.addView(LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL; setPadding(px(18), 0, px(18), 0)
        background = RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), GradientDrawable().apply { cornerRadius = 16 * d; setColor(0xFF23252A.toInt()) }, null)
        addView(TextView(context).apply { text = name; textSize = 16f; setTextColor(0xFFF0F0F2.toInt()) }, LinearLayout.LayoutParams(0, -2, 1f))
        addView(TextView(context).apply { text = value; textSize = 14f; setTextColor(0xFFB4B6BC.toInt()) })
        setOnClickListener { tap() }
    }, LinearLayout.LayoutParams(-1, px(54)).apply { bottomMargin = px(8) })

    private val rows = object : BaseAdapter() {
        override fun getCount() = apps.size
        override fun getItem(n: Int) = apps[n]
        override fun getItemId(n: Int) = n.toLong()
        override fun getView(n: Int, old: View?, parent: ViewGroup): View {
            val v = old as? LinearLayout ?: LinearLayout(this@MainActivity).apply {
                gravity = Gravity.CENTER_VERTICAL; setPadding(px(28), px(8), px(42), px(8))
                addView(ImageView(context), LinearLayout.LayoutParams(px(40), px(40)))
                addView(TextView(context).apply { textSize = 15f; maxLines = 1; setTextColor(0xFFF0F0F2.toInt()); setPadding(px(16), 0, px(12), 0) }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(TextView(context).apply { textSize = 14f; setTextColor(0xFFB4B6BC.toInt()) })
            }
            val (a, i) = apps[n]
            (v.getChildAt(0) as ImageView).setImageDrawable(BitmapDrawable(resources, i))
            (v.getChildAt(1) as TextView).text = a.label; (v.getChildAt(2) as TextView).text = Apps.CATS[a.cat]
            return v
        }
    }
}
