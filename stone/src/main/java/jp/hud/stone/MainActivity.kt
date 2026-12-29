package jp.hud.stone

import android.app.Activity
import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    private lateinit var box: LinearLayout
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; val p = (24 * resources.displayMetrics.density).toInt(); setPadding(p, p, p, p) }
        setContentView(box); show()
    }

    private fun show() {
        box.removeAllViews()
        val p = stonePrefs(this); val white = p.getBoolean("white", false)
        row("背景", if (white) "白" else "黒") { p.edit().putBoolean("white", !white).apply(); show() }
        row("壁紙に設定", "") {
            val me = ComponentName(this, StoneWallpaper::class.java)
            try { startActivity(Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT, me)) }
            catch (_: Exception) {
                try { startActivity(Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER)) }
                catch (_: Exception) { Toast.makeText(this, "壁紙の設定画面を開けませんでした", Toast.LENGTH_LONG).show() }
            }
        }
    }

    private fun row(name: String, value: String, tap: () -> Unit) {
        val d = resources.displayMetrics.density
        box.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding((20 * d).toInt(), 0, (20 * d).toInt(), 0)
            background = RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), GradientDrawable().apply { cornerRadius = 18 * d; setColor(0xFF23252A.toInt()) }, null)
            addView(TextView(context).apply { text = name; textSize = 17f; setTextColor(0xFFF0F0F2.toInt()) }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(TextView(context).apply { text = value; textSize = 15f; setTextColor(0xFFB4B6BC.toInt()) })
            setOnClickListener { tap() }
        }, LinearLayout.LayoutParams(-1, (60 * d).toInt()).apply { bottomMargin = (10 * d).toInt() })
    }
}
