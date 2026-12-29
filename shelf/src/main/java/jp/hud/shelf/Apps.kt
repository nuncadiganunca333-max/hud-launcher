package jp.hud.shelf

import android.content.ComponentName
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.UserHandle
import android.os.UserManager

class App(val label: String, val comp: ComponentName, val user: UserHandle, val serial: Long, val cat: Int, val info: LauncherActivityInfo) {
    val key get() = "${comp.flattenToShortString()}#$serial"
    fun icon(size: Int): Bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also { b ->
        info.getIcon(0)?.run { setBounds(0, 0, size, size); draw(Canvas(b)) }
    }
}

object Apps {
    const val HIDDEN = 0
    val CATS = listOf("出さない", "仕事", "連絡", "遊び", "お金", "買い物", "移動", "写真", "学び", "", "道具")

    private val RULES = listOf(
        10 to listOf("googlequicksearchbox", "inputmethod", "gboard", "cleanup", "cleaner", "android.chrome", "sbrowser", "softbank", "weather", "tenki", "ウェザー", "天気", "translate", "clockpackage", "deskclock", "com.android.vending", "samsungapps", "com.android.settings"),
        2 to listOf("naver.line.android", "messag", "dialer", "contacts", "telnavi", "電話帳", "twitter", "instagram", "facebook", "discord", "whatsapp", "telegram", "barcelona", "linkedin"),
        8 to listOf("duolingo", "fitcloud", "自主練", "shealth", "study", "learn", "fitness", "health"),
        3 to listOf("youtube", "netflix", "spotify", "music", "tver", "abema", "disney", "primevideo", "amazon.avod", "reelshort", "netshort", "radiko", "podcast", "audible", "kindle", "dazn", "hulu", "unext", "tiktok", "musically", "video"),
        4 to listOf("felica", "おサイフ", "マイナポイント", "bank", "銀行", "トークン", "証券", "securities", "nissay", "生命", "共済", "保険", "insurance", "wallet", "paypay", "card", "moneyforward", "zaim", "マイナ", "mynumber", "suica", "money"),
        5 to listOf("amazon", "aliexpress", "rakuten", "mercari", "yodobashi", "nike", "coke", "benefit", "快活", "kaikatsu", "shop", "monotaro", "askul", "uniqlo", "coupon", "mcdonald"),
        1 to listOf("docs", "sheets", "slides", "slack", "teams", "zoom", "office", "excel", "word", "powerpoint", "outlook", "notion", "notebook", "calendar", "android.gm", "mail", "keep", "app.notes", "dropbox", "adobe.reader", "scan", "print", "プリント", "chatwork", "anthropic", "claude", "openai", "github", "sansan"),
        7 to listOf("camera", "gallery", "photo", "snapseed", "lightroom", "canva", "editor"),
        6 to listOf("apps.maps", "navi", "tesla", "transit", "jorudan", "ekispert", "taxi", "uber", "norikae", "smartex", "travel")
    )

    private fun guess(label: String, pkg: String, sys: Int): Int {
        if (sys == ApplicationInfo.CATEGORY_GAME) return 3
        if (label.equals("note", true)) return 3
        val s = pkg.lowercase() + " " + java.text.Normalizer.normalize(label, java.text.Normalizer.Form.NFKC).lowercase()
        for ((c, words) in RULES) if (words.any { s.contains(it) }) return c
        return when (sys) {
            ApplicationInfo.CATEGORY_PRODUCTIVITY -> 1
            ApplicationInfo.CATEGORY_SOCIAL -> 2
            ApplicationInfo.CATEGORY_AUDIO, ApplicationInfo.CATEGORY_VIDEO, ApplicationInfo.CATEGORY_NEWS -> 3
            ApplicationInfo.CATEGORY_IMAGE -> 7
            ApplicationInfo.CATEGORY_MAPS -> 6
            else -> 10
        }
    }

    fun prefs(c: Context) = c.getSharedPreferences("shelf", Context.MODE_PRIVATE)!!

    fun load(c: Context): List<App> {
        val la = c.getSystemService(LauncherApps::class.java); val um = c.getSystemService(UserManager::class.java)
        val own = prefs(c); val out = ArrayList<App>()
        for (u in la.profiles) for (a in try { la.getActivityList(null, u) } catch (_: Exception) { emptyList() }) {
            if (a.componentName.packageName == c.packageName) continue
            val serial = um.getSerialNumberForUser(u); val label = a.label.toString()
            val app = App(label, a.componentName, u, serial, 0, a)
            out += App(label, a.componentName, u, serial, own.getInt("cat:${app.key}", guess(label, a.componentName.packageName, a.applicationInfo.category)).let { if (it == 9) 3 else it }, a)
        }
        val order = java.text.Collator.getInstance(java.util.Locale.JAPAN)
        return out.sortedWith { x, y -> order.compare(x.label, y.label) }
    }
}
