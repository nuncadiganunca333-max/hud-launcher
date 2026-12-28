package jp.hud.drive

import android.content.pm.ApplicationInfo
import java.text.Normalizer

/** アプリの読みの正規化と種類分け（HUD Launcher の AppSearch.kt と同じ規則） */
object AppText {
    /** 全角/半角・大文字/小文字・カタカナ/ひらがなの違いをなくす */
    fun norm(s: String): String {
        val n = Normalizer.normalize(s, Normalizer.Form.NFKC).lowercase()
        val sb = StringBuilder(n.length)
        for (ch in n) {
            when {
                ch in 'ァ'..'ヶ' -> sb.append((ch.code - 0x60).toChar())
                ch == ' ' || ch == '　' || ch == '・' || ch == '_' -> {}
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    // ---- 種類 ----
    val CATS = listOf("すべて", "仕事", "連絡・SNS", "動画・音楽", "写真", "ゲーム", "地図・移動", "お金・買い物", "その他")
    private val K_WORK = listOf("docs", "sheets", "slides", "slack", "teams", "zoom", "office", "excel", "word", "powerpoint", "outlook", "notion",
        "calendar", "android.gm", "mail", "keep", "notes", "drive", "dropbox", "adobe", "scan", "chatwork", "anthropic", "openai", "github", "meet", "sansan", "eight")
    private val K_SOCIAL = listOf("naver.line", "messag", "dialer", "contacts", "twitter", "instagram", "facebook", "discord", "whatsapp", "telegram", "threads", "linkedin", "tiktok", "musically", "phone")
    private val K_MEDIA = listOf("youtube", "netflix", "spotify", "music", "tver", "abema", "avod", "video", "radiko", "podcast", "audible", "kindle", "dazn", "hulu", "unext", "nhk", "player")
    private val K_PHOTO = listOf("camera", "gallery", "photo", "snapseed", "lightroom", "canva", "editor")
    private val K_MOVE = listOf("maps", "navi", "tesla", "transit", "jorudan", "ekispert", "taxi", "uber", "suica", "norikae", "weather", "tenki", "ana.", "jal.", "smartex", "go.dena", "travel")
    private val K_MONEY = listOf("pay", "bank", "wallet", "amazon", "rakuten", "mercari", "shop", "card", "money", "sbi", "moneyforward", "zaim", "store", "yodobashi", "monotaro", "askul", "vending", "securities")

    /** 0=すべて用の予約。1..8 が CATS の順 */
    fun categoryOf(label: String, pkg: String, sys: Int): Int {
        val s = pkg.lowercase() + " " + label.lowercase()
        fun has(l: List<String>) = l.any { s.contains(it) }
        return when {
            sys == ApplicationInfo.CATEGORY_GAME -> 5
            has(K_WORK) -> 1
            has(K_SOCIAL) -> 2
            has(K_MEDIA) -> 3
            has(K_PHOTO) -> 4
            has(K_MOVE) -> 6
            has(K_MONEY) -> 7
            sys == ApplicationInfo.CATEGORY_PRODUCTIVITY -> 1
            sys == ApplicationInfo.CATEGORY_SOCIAL -> 2
            sys == ApplicationInfo.CATEGORY_AUDIO || sys == ApplicationInfo.CATEGORY_VIDEO -> 3
            sys == ApplicationInfo.CATEGORY_IMAGE -> 4
            sys == ApplicationInfo.CATEGORY_MAPS -> 6
            else -> 8
        }
    }
}
