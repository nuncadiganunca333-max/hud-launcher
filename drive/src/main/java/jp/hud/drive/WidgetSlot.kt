package jp.hud.drive

import android.appwidget.AppWidgetHostView
import android.content.Context
import android.os.Bundle
import android.os.Build
import android.util.SizeF
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView

/** テスラ公式ウィジェットの置き場所。触れた瞬間だけ車の演出に伝え、操作はウィジェットにそのまま渡す */
class WidgetSlot(context: Context) : FrameLayout(context) {
    var onTouched: ((String) -> Unit)? = null
    var onHold: (() -> Unit)? = null
    private var host: AppWidgetHostView? = null
    private var held = false

    private val taps = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onSingleTapUp(e: MotionEvent): Boolean {
            if (host != null) onTouched?.invoke(words(this@WidgetSlot, e.x, e.y))
            return false
        }
        override fun onLongPress(e: MotionEvent) { if (host != null) { held = true; onHold?.invoke() } }
    })

    fun show(v: AppWidgetHostView) {
        removeAllViews(); host = v
        (v.parent as? ViewGroup)?.removeView(v)
        addView(v); if (width > 0) fit()
    }

    fun clear() { host = null; removeAllViews() }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { super.onSizeChanged(w, h, ow, oh); post { fit() } }

    /** 本来の高さで描いてから枠に縮める（文字の重なり防止） */
    private fun fit() {
        val v = host ?: return
        if (width == 0 || height == 0) return
        val d = resources.displayMetrics.density
        val want = maxOf(height.toFloat(), (v.appWidgetInfo?.minHeight ?: 0).toFloat(), 130 * d)
        val s = (height / want).coerceAtMost(1f)
        val w = width / s; val h = height / s
        v.layoutParams = LayoutParams(w.toInt(), h.toInt())
        v.pivotX = 0f; v.pivotY = 0f; v.scaleX = s; v.scaleY = s
        if (Build.VERSION.SDK_INT >= 31) v.updateAppWidgetSize(Bundle(), listOf(SizeF(w / d, h / d)))
        else @Suppress("DEPRECATION") v.updateAppWidgetSize(null, (w / d).toInt(), (h / d).toInt(), (w / d).toInt(), (h / d).toInt())
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) held = false
        taps.onTouchEvent(ev)
        if (held) {
            val stop = MotionEvent.obtain(ev); stop.action = MotionEvent.ACTION_CANCEL
            super.dispatchTouchEvent(stop); stop.recycle()
            return true
        }
        super.dispatchTouchEvent(ev)
        return true
    }

    /** 触れた場所にあるボタンの名前（読めないウィジェットなら空） */
    private fun words(v: View, x: Float, y: Float): String {
        val own = listOfNotNull(v.contentDescription, (v as? TextView)?.text).joinToString(" ")
        if (v !is ViewGroup) return own
        for (i in v.childCount - 1 downTo 0) {
            val c = v.getChildAt(i)
            if (c.visibility != View.VISIBLE) continue
            val cx = (x + v.scrollX - c.x) / c.scaleX; val cy = (y + v.scrollY - c.y) / c.scaleY
            if (cx < 0 || cy < 0 || cx > c.width || cy > c.height) continue
            val hit = words(c, cx, cy)
            if (hit.isNotBlank()) return "$own $hit"
        }
        return own
    }
}
