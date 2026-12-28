package jp.hud.drive

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import androidx.core.graphics.PathParser

/** アプリのアイコンを「光の線」にそろえる。線画 → 単色アイコン → 元のアイコンを落ち着いた色で、の順に使う */
object Icons {
    private val LINES = mapOf(
        "com.google.android.gm" to "M3 6h18v13H3zM3 7l9 7 9-7",
        "com.google.android.calendar" to "M4 6h16v14H4zM4 10h16M8 3v4M16 3v4",
        "com.samsung.android.calendar" to "M4 6h16v14H4zM4 10h16M8 3v4M16 3v4",
        "com.slack" to "M9 4v16M15 4v16M4 9h16M4 15h16",
        "com.microsoft.teams" to "M9 11a3 3 0 1 0 0-6 3 3 0 0 0 0 6zM3 19c0-4 2-6 6-6s6 2 6 6M16 11a2.500 2.500 0 1 0 0-5M18 19h3c0-3-1-5-4-5.500",
        "com.google.android.apps.docs" to "M12 4v11M8 11l4 4 4-4M4 16v4h16v-4",
        "com.microsoft.office.excel" to "M4 4h16v16H4zM4 9.500h16M4 15h16M10 4v16",
        "com.sec.android.app.myfiles" to "M3 6h7l2 3h9v10H3z",
        "com.google.android.apps.nbu.files" to "M3 6h7l2 3h9v10H3z",
        "com.samsung.android.app.notes" to "M6 3h12v18H6zM9.500 8h5M9.500 12h5M9.500 16h3",
        "com.google.android.keep" to "M6 3h12v18H6zM9.500 8h5M9.500 12h5M9.500 16h3",
        "com.samsung.android.dialer" to "M6 3l3 1 1 5-2 1c1 3 3 5 6 6l1-2 5 1 1 3c-1 3-3 3-5 3C9 20 4 14 3 8c0-3 1-4 3-5z",
        "com.google.android.dialer" to "M6 3l3 1 1 5-2 1c1 3 3 5 6 6l1-2 5 1 1 3c-1 3-3 3-5 3C9 20 4 14 3 8c0-3 1-4 3-5z",
        "jp.naver.line.android" to "M12 4c5 0 9 3 9 7 0 4-4 6-9 10v-3c-5 0-9-3-9-7s4-7 9-7z",
        "com.google.android.apps.messaging" to "M4 5h16v11h-9l-5 4v-4H4zM8 9h8M8 12h5",
        "com.samsung.android.messaging" to "M4 5h16v11h-9l-5 4v-4H4zM8 9h8M8 12h5",
        "com.samsung.android.app.contacts" to "M12 12a4 4 0 1 0 0-8 4 4 0 0 0 0 8zM4 21c0-5 3-7 8-7s8 2 8 7",
        "com.google.android.contacts" to "M12 12a4 4 0 1 0 0-8 4 4 0 0 0 0 8zM4 21c0-5 3-7 8-7s8 2 8 7",
        "com.google.android.apps.maps" to "M12 21c5-6 7-9 7-12a7 7 0 0 0-14 0c0 3 2 6 7 12zM12 11.500a2.500 2.500 0 1 0 0-5 2.500 2.500 0 0 0 0 5z",
        "com.teslamotors.tesla" to "M3 15v-3l3-1 3-4h6l4 4 2 1v3h-2M9 15h6M7 17a2 2 0 1 0 0-4 2 2 0 0 0 0 4zM17 17a2 2 0 1 0 0-4 2 2 0 0 0 0 4z",
        "com.anthropic.claude" to "M4 5h16v11h-9l-5 4v-4H4z",
        "com.sec.android.app.camera" to "M3 8h4l2-3h6l2 3h4v11H3zM12 17a4 4 0 1 0 0-8 4 4 0 0 0 0 8z",
        "com.sec.android.gallery3d" to "M3 5h18v14H3zM3 16l5-5 4 4 3-3 6 5",
        "com.google.android.apps.photos" to "M3 5h18v14H3zM3 16l5-5 4 4 3-3 6 5",
        "com.google.android.youtube" to "M3 6h18v12H3zM10 9l5 3-5 3z",
        "jp.ne.paypay.android.app" to "M8 20V5h5a4 4 0 0 1 0 8H8",
        "com.google.android.apps.walletnfcrel" to "M3 7h18v13H3zM3 7l13-4v4M16 13.500h2",
        "com.sec.android.app.clockpackage" to "M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18zM12 7v5l3 2",
        "com.google.android.deskclock" to "M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18zM12 7v5l3 2",
        "com.android.settings" to "M4 7h9M17 7h3M4 17h3M11 17h9M15 9a2 2 0 1 0 0-4 2 2 0 0 0 0 4zM9 19a2 2 0 1 0 0-4 2 2 0 0 0 0 4z",
        "com.sec.android.daemonapp" to "M12 16a4 4 0 1 0 0-8 4 4 0 0 0 0 8zM12 2v2M12 20v2M2 12h2M20 12h2M5 5l1.500 1.500M17.500 17.500L19 19M19 5l-1.500 1.500M6.500 17.500L5 19",
    )

    private const val INK = 0xFFE4E5E8.toInt()
    private const val GLOW = 0x24FFFFFF.toInt()

    /** size は光のにじみを含む正方形の一辺 */
    fun make(pkg: String, icon: Drawable?, size: Int): Bitmap {
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val art = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val a = Canvas(art)
        val line = LINES[pkg.lowercase()]
        val mono = if (Build.VERSION.SDK_INT >= 33) (icon as? AdaptiveIconDrawable)?.monochrome else null
        when {
            line != null -> {
                val s = size * 0.66f
                val path = PathParser.createPathFromPathData(line)
                a.translate((size - s) / 2, (size - s) / 2); a.scale(s / 24f, s / 24f)
                a.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE; strokeWidth = 1.45f; color = INK
                    strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
                })
            }
            mono != null -> {
                val d = mono.mutate(); d.setTint(INK)
                val over = (size * 0.14f).toInt()
                d.setBounds(-over, -over, size + over, size + over); d.draw(a)
            }
            icon != null -> flat(icon, size, a)
        }
        // 光のにじみ
        val off = IntArray(2)
        val blur = Paint().apply { maskFilter = android.graphics.BlurMaskFilter(size * 0.1f, android.graphics.BlurMaskFilter.Blur.NORMAL) }
        val halo = art.extractAlpha(blur, off)
        c.drawBitmap(halo, off[0].toFloat(), off[1].toFloat(), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = GLOW })
        c.drawBitmap(art, 0f, 0f, null)
        return out
    }

    /** 単色版のないアイコン。背景の箱を外し、絵柄だけを明るさの差で残す */
    private fun flat(icon: Drawable, size: Int, to: Canvas) {
        val raw = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val fore = (icon as? AdaptiveIconDrawable)?.foreground
        if (fore != null) {
            val over = (size * 0.14f).toInt()
            val old = fore.copyBounds()
            fore.setBounds(-over, -over, size + over, size + over); fore.draw(Canvas(raw)); fore.bounds = old
            val px = IntArray(size * size); raw.getPixels(px, 0, size, 0, 0, size, size)
            var solid = 0; var lo = 255; var hi = 0
            for (p in px) if (p ushr 24 > 128) { solid++; val l = lum(p); if (l < lo) lo = l; if (l > hi) hi = l }
            if (solid > px.size * 0.03f && solid < px.size * 0.4f) {
                // いちばん明るい所を白、暗い所は薄くして線の仲間に見せる
                val span = maxOf(hi - lo, 1)
                for (n in px.indices) {
                    val al = px[n] ushr 24
                    val v = (lum(px[n]) - lo).coerceIn(0, span) / span.toFloat()
                    val k = (if (hi - lo < 40) 1f else 0.3f + 0.7f * v) * (al / 255f) * (if (al < 128 && v < 0.3f) 0f else 1f)
                    px[n] = ((al * k).toInt() shl 24) or (INK and 0xFFFFFF)
                }
                raw.setPixels(px, 0, size, 0, 0, size, size)
                to.drawBitmap(raw, 0f, 0f, null)
                return
            }
        }
        raw.eraseColor(0)
        val m = (size * 0.2f).toInt()
        icon.setBounds(m, m, size - m, size - m); icon.draw(Canvas(raw))
        val cool = ColorMatrix().apply { setSaturation(0f) }
        cool.postConcat(ColorMatrix(floatArrayOf(.80f, 0f, 0f, 0f, 0f, 0f, .89f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f)))
        to.drawBitmap(raw, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = ColorMatrixColorFilter(cool) })
    }

    private fun lum(p: Int) = ((p shr 16 and 255) * 54 + (p shr 8 and 255) * 183 + (p and 255) * 19) shr 8
}
