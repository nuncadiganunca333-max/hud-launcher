package jp.hud.drive

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View

/** 選んだ画像を車の場所に出す。端は背景色へなじませる。位置は幅を1とした比で持ち、開閉どちらの画面でも同じに見せる */
@SuppressLint("ViewConstructor")
class PictureView(context: Context, private val pic: Bitmap, place: FloatArray?) : View(context) {
    /** 倍率（1 = 横幅いっぱい）、画像の中で枠の中央に来る点（0..1） */
    val place = place ?: start(pic)
    private val m = Matrix()
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val fades = ArrayList<Paint>()
    private var lx = 0f; private var ly = 0f; private var fingers = 0

    private val pinch = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            this@PictureView.place[0] = (this@PictureView.place[0] * d.scaleFactor).coerceIn(0.5f, 8f); invalidate(); return true
        }
    })

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        fades.clear()
        fun fade(x0: Float, y0: Float, x1: Float, y1: Float) = fades.add(Paint().apply {
            shader = LinearGradient(x0, y0, x1, y1, intArrayOf(BG, BG and 0xFFFFFF or (0xBF shl 24), BG and 0xFFFFFF or (0x40 shl 24), BG and 0xFFFFFF),
                floatArrayOf(0f, 0.45f, 0.8f, 1f), Shader.TileMode.CLAMP)
        })
        fade(0f, 0f, 0f, h * 0.14f); fade(0f, h.toFloat(), 0f, h * 0.76f)
        fade(0f, 0f, w * 0.1f, 0f); fade(w.toFloat(), 0f, w * 0.9f, 0f)
    }

    override fun onDraw(c: Canvas) {
        val s = width / pic.width.toFloat() * place[0]
        m.setScale(s, s)
        m.postTranslate(width / 2f - place[1] * pic.width * s, height / 2f - place[2] * pic.height * s)
        c.save(); c.clipRect(0, 0, width, height)
        c.drawBitmap(pic, m, paint)
        c.restore()
        for (p in fades) c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), p)
    }

    /** 位置合わせ中だけ、画面のどこに触れても動かせる */
    fun move(ev: MotionEvent): Boolean {
        pinch.onTouchEvent(ev)
        var x = 0f; var y = 0f; var n = 0
        for (i in 0 until ev.pointerCount) if (ev.actionMasked != MotionEvent.ACTION_POINTER_UP || i != ev.actionIndex) { x += ev.getX(i); y += ev.getY(i); n++ }
        x /= n.coerceAtLeast(1); y /= n.coerceAtLeast(1)
        if (ev.actionMasked == MotionEvent.ACTION_MOVE && n == fingers) {
            val s = width / pic.width.toFloat() * place[0]
            place[1] = (place[1] - (x - lx) / (pic.width * s)).coerceIn(0f, 1f)
            place[2] = (place[2] - (y - ly) / (pic.height * s)).coerceIn(0f, 1f)
            invalidate()
        }
        lx = x; ly = y; fingers = n
        return true
    }

    companion object {
        const val BG = 0xFF141518.toInt()

        /** 縦長の画面写真は上寄りの絵柄を少し大きく、ふつうの写真は全体を中央に */
        private fun start(b: Bitmap) = if (b.height > b.width * 1.7f) floatArrayOf(1.22f, 0.505f, 0.246f) else floatArrayOf(1f, 0.5f, 0.5f)
    }
}
