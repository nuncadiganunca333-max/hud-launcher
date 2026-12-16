package jp.hud.launcher

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/** 地理院タイル（淡色地図）を読み込む。メモリと端末内に控えて、同じ場所は読み直さない */
class MapTiles(private val dir: File, private val onReady: () -> Unit) {
    private val mem = LruCache<String, Bitmap>(64)
    private val busy = ConcurrentHashMap<String, Boolean>()
    private val failedAt = ConcurrentHashMap<String, Long>()
    private val pool = Executors.newFixedThreadPool(3)

    /** すぐ返せなければ null。読み込みが終わると onReady が呼ばれる */
    fun get(z: Int, x: Int, y: Int): Bitmap? {
        val k = "$z-$x-$y"
        mem.get(k)?.let { return it }
        failedAt[k]?.let { if (System.currentTimeMillis() - it < 60_000) return null }
        if (busy.putIfAbsent(k, true) == null) pool.execute {
            try {
                val b = load(k, "$z/$x/$y")
                if (b != null) { mem.put(k, b); failedAt.remove(k) } else failedAt[k] = System.currentTimeMillis()
            } catch (e: Exception) { failedAt[k] = System.currentTimeMillis() } finally { busy.remove(k) }
            onReady()
        }
        return null
    }

    private fun load(k: String, path: String): Bitmap? {
        val f = File(dir, "$k.png")
        if (f.exists()) {
            if (System.currentTimeMillis() - f.lastModified() < 60L * 86_400_000) BitmapFactory.decodeFile(f.path)?.let { return it }
            f.delete()
        }
        val con = URL("https://cyberjapandata.gsi.go.jp/xyz/pale/$path.png").openConnection() as HttpURLConnection
        try {
            con.connectTimeout = 8000; con.readTimeout = 8000
            if (con.responseCode != 200) return null
            val data = con.inputStream.use { it.readBytes() }
            val b = BitmapFactory.decodeByteArray(data, 0, data.size) ?: return null
            dir.mkdirs(); f.writeBytes(data); trim()
            return b
        } finally { con.disconnect() }
    }

    private fun trim() {
        val all = dir.listFiles() ?: return
        if (all.size > 600) all.sortedBy { it.lastModified() }.take(200).forEach { it.delete() }
    }
}
