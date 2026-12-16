package jp.hud.launcher

import android.app.Activity
import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.BatteryManager
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.StatFs
import android.os.Build
import android.app.ActivityOptions
import android.app.AlertDialog
import android.media.AudioManager
import android.speech.tts.TextToSpeech
import java.util.Locale
import android.os.SystemClock
import android.net.TrafficStats
import android.provider.AlarmClock
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.inputmethod.InputMethodManager
import android.widget.*
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Calendar
import kotlin.concurrent.thread

data class AppEntry(val label: String, val pkg: String, val cls: String) {
    val key get() = "$pkg/$cls"
}

class MainActivity : Activity(), HudView.Listener, AlertOverlay.Listener, AssistantOverlay.Listener, DriveView.Listener, ScanOverlay.Listener, PayOverlay.Listener, CockpitView.Listener {

    private val CYAN = Color.rgb(0, 229, 255)
    private lateinit var hud: HudView
    private lateinit var drawer: LinearLayout
    private lateinit var grid: GridView
    private lateinit var search: EditText
    private lateinit var freqBox: LinearLayout
    private lateinit var freqRow: LinearLayout
    private var apps: List<AppEntry> = emptyList()
    private var filtered: List<AppEntry> = emptyList()
    private var appCat: Map<String, Int> = emptyMap()
    private var appText: Map<String, String> = emptyMap()
    private var appGroup: Map<String, String> = emptyMap()
    private var catSel = 0
    private lateinit var chipRow: LinearLayout
    private lateinit var indexBar: IndexBar
    private lateinit var freqTitle: TextView
    private val handler = Handler(Looper.getMainLooper())
    private var lastWeather = 0L
    private lateinit var alert: AlertOverlay
    private lateinit var assistant: AssistantOverlay
    private lateinit var drive: DriveView
    private lateinit var glBg: GLBackground
    private lateinit var rootView: FrameLayout
    private var glPausedAt = 0L
    private lateinit var scan: ScanOverlay
    private lateinit var pay: PayOverlay
    private val camOwner = CamOwner()
    private var face: FaceWatcher? = null
    private var faceGoneAt = 0L
    private var faceSeenAt = 0L
    private var recognizer: android.speech.SpeechRecognizer? = null
    private val agent = ClaudeAgent("")
    private val recentNotifs = ArrayDeque<NotifItem>()
    private val REQ_MIC = 51
    private lateinit var moduleFrame: FrameLayout
    private lateinit var cockpit: CockpitView
    private lateinit var widgetHost: android.appwidget.AppWidgetHost
    private var widgetView: android.appwidget.AppWidgetHostView? = null
    private var moduleRect = android.graphics.RectF()
    private var pendingWidgetId = -1
    private val REQ_BIND = 41
    private val REQ_CONFIG = 42
    private val alertQueue = ArrayDeque<NotifItem>()
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private val prefs by lazy { getSharedPreferences("hud", Context.MODE_PRIVATE) }

    // 天気の地点（現在地が取れないときは静岡市清水区付近）
    private var lat = 35.02
    private var lon = 138.48
    private var placeName = "SHIMIZU / SHIZUOKA"
    private val REQ_LOC = 52
    private val REQ_CALW = 71

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setDecorFitsSystemWindows(false)

        val root = FrameLayout(this)
        rootView = root
        glBg = GLBackground(this)
        root.addView(glBg, FrameLayout.LayoutParams(-1, -1))
        hud = HudView(this).also { it.listener = this; it.gl = glBg; it.iconOf = { a -> iconOf(a) } }
        root.addView(hud, FrameLayout.LayoutParams(-1, -1))
        cockpit = CockpitView(this).also { it.listener = this }
        root.addView(cockpit, FrameLayout.LayoutParams(-1, -1))
        moduleFrame = SwipeFrame(this)
        root.addView(moduleFrame, FrameLayout.LayoutParams(-1, -1))
        widgetHost = android.appwidget.AppWidgetHost(this, 4711)
        restoreWidget()
        hud.visibility = if (cockpitOn()) View.GONE else View.VISIBLE
        cockpit.visibility = if (cockpitOn()) View.VISIBLE else View.GONE
        alert = AlertOverlay(this).also { it.listener = this }
        assistant = AssistantOverlay(this).also { it.listener = this; it.onState = { st -> if (::hud.isInitialized) hud.listening = st == AssistantOverlay.State.LISTENING } }
        drive = DriveView(this).also { it.listener = this }
        root.addView(drive, FrameLayout.LayoutParams(-1, -1))
        scan = ScanOverlay(this, camOwner).also { it.listener = this }
        root.addView(scan, FrameLayout.LayoutParams(-1, -1))
        pay = PayOverlay(this).also { it.listener = this }
        root.addView(pay, FrameLayout.LayoutParams(-1, -1))
        root.addView(alert, FrameLayout.LayoutParams(-1, -1))
        root.addView(assistant, FrameLayout.LayoutParams(-1, -1))
        drawer = buildDrawer()
        root.addView(drawer, FrameLayout.LayoutParams(-1, -1))
        SoundFx.init(this)
        initTts()
        // 前回ミュートしたまま終了していたら元に戻す
        prefs.getString("mutedStreams", null)?.split(",")?.mapNotNull { it.toIntOrNull() }?.let { list ->
            val am = getSystemService(AUDIO_SERVICE) as AudioManager
            list.forEach { st -> try { am.adjustStreamVolume(st, AudioManager.ADJUST_UNMUTE, 0) } catch (e: Exception) { } }
            prefs.edit().remove("mutedStreams").apply()
        }
        val bf = IntentFilter().apply {
            addAction(android.bluetooth.BluetoothDevice.ACTION_ACL_CONNECTED); addAction(android.bluetooth.BluetoothDevice.ACTION_ACL_DISCONNECTED)
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(btReceiver, bf, RECEIVER_EXPORTED) else registerReceiver(btReceiver, bf)
        setContentView(root)

        root.setOnApplyWindowInsetsListener { v, ins ->
            val bars = ins.getInsets(WindowInsets.Type.systemBars())
            hud.setInsets(bars.top, bars.bottom); cockpit.setInsets(bars.top, bars.bottom)
            drawer.setPadding(dp(16), bars.top + dp(12), dp(16), bars.bottom + dp(12))
            ins
        }
    }

    override fun onResume() {
        super.onResume()
        loadApps()
        refreshPay()
        if (!cockpitOn()) hud.start()
        handler.post(statsLoop)
        hud.wake()
        if (cockpitOn()) resumeCockpit()
        // 他のアプリから戻ったときは、3D描画のレイヤーを毎回作り直す（描画先が失われていても確実に復帰させる）
        if (pipSafe() || cockpitOn()) { glBg.visibility = View.GONE; hud.gl = null }
        else {
            glBg.visibility = View.VISIBLE; hud.gl = glBg
            // 3D描画の作り直しは、PiPへの切り替えが終わってから
            if (glPausedAt != 0L) handler.postDelayed({ if (resumed) rebuildGl() }, 900) else glBg.paused = false
        }
        camOwner.resume()
        // 動画アプリがPiPに切り替わるのを邪魔しないよう、カメラの起動は少し待つ
        handler.postDelayed({ if (resumed) startFace() }, 2500)
        applyKeepScreen()
        startVisualizer()
        val enabled = notifAccessEnabled()
        hud.notifLink = enabled
        // アプリを更新すると通知の受け取りが切れたままになることがあるので、つなぎ直す
        if (enabled && NotifService.instance == null) {
            try { android.service.notification.NotificationListenerService.requestRebind(ComponentName(this, NotifService::class.java)) } catch (e: Exception) { }
        }
        hud.voiceOn = prefs.getBoolean("voice", true)
        if (!enabled && !prefs.getBoolean("askedNotif", false)) {
            prefs.edit().putBoolean("askedNotif", true).apply()
            askNotifAccess()
        }
        resumed = true
        resumedAt = System.currentTimeMillis()
        if (notifAccessEnabled()) {
            // まだ聞いていない許可をまとめて1回だけ確認（位置・マイク・Bluetooth）
            val need = ArrayList<String>()
            fun ask(perm: String, flag: String) {
                if (checkSelfPermission(perm) != android.content.pm.PackageManager.PERMISSION_GRANTED && !prefs.getBoolean(flag, false)) {
                    need += perm; prefs.edit().putBoolean(flag, true).apply()
                }
            }
            ask(android.Manifest.permission.ACCESS_COARSE_LOCATION, "askedLoc")
            ask(android.Manifest.permission.RECORD_AUDIO, "askedMic")
            ask(android.Manifest.permission.READ_CALENDAR, "askedCal")
            ask(android.Manifest.permission.READ_CONTACTS, "askedContacts")
            ask(android.Manifest.permission.CALL_PHONE, "askedCall")
            ask(android.Manifest.permission.CAMERA, "askedCam")
            if (Build.VERSION.SDK_INT >= 31) ask(android.Manifest.permission.BLUETOOTH_CONNECT, "askedBt")
            if (need.isNotEmpty()) requestPermissions(need.toTypedArray(), REQ_LOC)
        }
        updateTalkHint()
        hud.userTag = callName().removeSuffix("さん").removeSuffix("様").let { n -> if (n == "Yudai" || n.all { it.code < 128 }) n.uppercase() else n }
        checkCarConnected()
        checkTalkIntent(intent)
        if (talkRequested) { talkRequested = false; intent = Intent(this, MainActivity::class.java); handler.postDelayed({ startAssistant() }, 250) }
        else { wakeDeadline = System.currentTimeMillis() + WAKE_WINDOW_MS + 1500; startWake(1500) }
        handler.postDelayed({ maybeMorningBriefing() }, 3200)
        // 新しく入れた・消したアプリやショートカットを反映するため、ホームに戻るたびにアプリ一覧を読み直す
        loadApps()
        refreshTasks()
        if (TaskCal.hasPending(this)) TaskCal.flush(this)
        if (TaskStore.key(this).isNotEmpty() && System.currentTimeMillis() - lastTaskSyncTry > 10 * 60 * 1000) syncTasks(manual = false)
        NotifService.sink = { onNotif(it, live = true) }
        startMedia()
        // ホーム以外にいた間に届いた通知（10分以内）
        val now = System.currentTimeMillis()
        NotifService.pending.filter { now - it.time < 10 * 60 * 1000 }.forEach { onNotif(it, live = false) }
        NotifService.pending.clear()
    }

    override fun onDestroy() {
        handler.removeCallbacks(unmuteRunner); muteBeeps(false)
        try { unregisterReceiver(btReceiver) } catch (e: Exception) { }
        wakeRec?.destroy()
        stopSpeech(); reverb?.release()
        tts?.shutdown()
        super.onDestroy()
    }

    override fun onPause() {
        super.onPause()
        glPausedAt = System.currentTimeMillis()
        // 聞き取りを止めると終了音が鳴るので、ミュートしたまま止めてから少し後に戻す
        val wasListening = beepMuted || wakeActive || sessionActive || alert.listening
        if (wasListening) muteBeeps(true)
        glBg.paused = true
        face?.stop()
        if (scan.isShowing) scan.close()
        camOwner.pause()
        resumed = false
        stopWake()
        stopVisualizer()
        window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        stopMedia()
        hud.stop()
        handler.removeCallbacks(statsLoop)
        NotifService.sink = null
        stopSpeech()
        try { wakeRec?.cancel() } catch (e: Exception) { }
        recognizer?.destroy(); recognizer = null
        sessionActive = false
        assistant.close()
        if (wasListening) unmuteLater(2500)
    }

    private var talkRequested = false
    private fun checkTalkIntent(i: Intent?) {
        if (i?.component?.className?.endsWith("TalkAlias") == true) talkRequested = true
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        checkTalkIntent(intent)
        closeDrawer()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (hud.closeLauncherIfOpen()) return
        if (assistant.isShowing) { onAssistantClose(); return }
        if (scan.isShowing) { onScanClose(); return }
        if (pay.isShowing) { pay.close(); return }
        if (alert.isShowing) alert.listener?.let { onAlertDismiss(alertQueue.firstOrNull() ?: return) }
        else if (drawer.visibility == View.VISIBLE) closeDrawer()
    }

    // ---------- notifications (JARVIS-style) ----------
    private fun notifAccessEnabled() =
        Settings.Secure.getString(contentResolver, "enabled_notification_listeners")?.contains(packageName) == true

    private fun askNotifAccess() {
        AlertDialog.Builder(this)
            .setTitle("通知アラートを有効にしますか？")
            .setMessage("通知が届いたときにHUDで知らせて、アプリを開くか確認するには「通知へのアクセス」の許可が必要です。\n\n次の画面で「HUD Launcher」をオンにしてください。")
            .setPositiveButton("設定を開く") { _, _ -> safeStart(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
            .setNegativeButton("あとで", null)
            .show()
    }

    private fun onNotif(n: NotifItem, live: Boolean) {
        recentNotifs.removeAll { it.key == n.key }; recentNotifs.addFirst(n)
        while (recentNotifs.size > 6) recentNotifs.removeLast()
        if (assistant.isShowing) return
        if (drive.isShowing) {
            drive.lastNotice = "${n.appLabel}：${n.title}"
            if (live) { SoundFx.play(SoundFx.Fx.ALERT); handler.postDelayed({ speakOut("${n.appLabel}、${n.title}。${n.text.take(60)}", "drive") }, 500) }
            return
        }
        alertQueue.removeAll { it.key == n.key }
        alertQueue.addLast(n)
        while (alertQueue.size > 6) alertQueue.removeFirst()
        if (!alert.isShowing) showNext(speak = live)
        else alert.show(alertQueue.first(), alertQueue.size - 1)
    }

    private fun showNext(speak: Boolean) {
        val n = alertQueue.firstOrNull() ?: run { alert.hide(); return }
        closeDrawer()
        if (speak) {
            // 光の線がコアに飛び込んでから警告パネルを開く
            val kind = NotifKind.of(n)
            hud.incoming(kind.color)
            SoundFx.play(when (kind) {
                NotifKind.MAIL -> SoundFx.Fx.ALERT_MAIL; NotifKind.CALL -> SoundFx.Fx.ALERT_URGENT
                NotifKind.SCHEDULE, NotifKind.SYSTEM -> SoundFx.Fx.ALERT_SOFT; else -> SoundFx.Fx.ALERT
            })
            handler.postDelayed({
                if (alertQueue.firstOrNull()?.key != n.key) return@postDelayed
                alert.show(n, alertQueue.size - 1)
                handler.postDelayed({ if (alert.isShowing && alertQueue.firstOrNull()?.key == n.key) say(n) }, 700)
            }, 650)
        } else alert.show(n, alertQueue.size - 1)
    }

    private fun say(n: NotifItem) {
        if (!ttsReady || !prefs.getBoolean("voice", true)) return
        if (mediaPlaying()) return   // 動画・音楽の再生中は読み上げない（画面の演出だけ）
        val am = getSystemService(AUDIO_SERVICE) as AudioManager
        if (am.ringerMode != AudioManager.RINGER_MODE_NORMAL) return
        val who = if (n.title.isNotEmpty() && n.title.length <= 20) "、${n.title}さんから" else ""
        speakOut("${n.appLabel}${who}の通知です。開きますか？", "alert:" + n.key)
    }

    private fun onSpoken(id: String) {
        hud.speaking = false
        if (!assistant.isShowing && !id.startsWith("alert:")) startWake(500)
        if (id.startsWith("alert:")) {
            val key = id.removePrefix("alert:")
            val n = alertQueue.firstOrNull()
            if (alert.isShowing && n != null && n.key == key) alertListen(n)
        } else if (id == "assistant") {
            // 続けて会話：返事が終わったら自動でマイクを開く
            if (assistant.isShowing && sessionActive) listen(auto = true)
        } else if (id == "announce") {
            handler.postDelayed({ if (assistant.isShowing && assistant.state != AssistantOverlay.State.LISTENING && !sessionActive) { assistant.close(); startWake(500) } }, 1500)
        } else if (id == "bye") {
            assistant.close(); startWake(800)
        }
    }

    private val YES = listOf("はい", "うん", "開いて", "ひらいて", "開け", "オープン", "お願い", "おねがい", "見せて", "いいよ", "ok", "オッケー", "見る")
    private val NO = listOf("いいえ", "いや", "いらない", "閉じて", "とじて", "あとで", "後で", "結構", "けっこう", "大丈夫", "やめ", "キャンセル", "no", "ノー")

    private fun alertListen(n: NotifItem) {
        stopWake()
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) return
        if (!android.speech.SpeechRecognizer.isRecognitionAvailable(this)) return
        recognizer?.destroy()
        val r = makeRecognizer(); recognizer = r
        alert.listening = true
        r.setRecognitionListener(object : android.speech.RecognitionListener {
            override fun onReadyForSpeech(p: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rms: Float) { alert.micLevel = ((rms + 2f) / 12f).coerceIn(0f, 1f); hud.voiceLevel = alert.micLevel * 0.6f }
            override fun onBufferReceived(b: ByteArray?) {}
            override fun onEndOfSpeech() { alert.micLevel = 0f }
            override fun onError(error: Int) { alert.listening = false; unmuteLater(); startWake(600) }
            override fun onPartialResults(b: Bundle?) {}
            override fun onEvent(t: Int, b: Bundle?) {}
            override fun onResults(b: Bundle?) {
                alert.listening = false
                unmuteLater()
                startWake(800)
                val all = b?.getStringArrayList(android.speech.SpeechRecognizer.RESULTS_RECOGNITION)?.joinToString(" ")?.lowercase().orEmpty()
                if (!alert.isShowing || alertQueue.firstOrNull()?.key != n.key) return
                when {
                    NO.any { all.contains(it) } -> { SoundFx.play(SoundFx.Fx.BACK); onAlertDismiss(n) }
                    YES.any { all.contains(it) } -> { SoundFx.play(SoundFx.Fx.OPEN); onAlertOpen(n, alert.iconSrc()) }
                }
            }
        })
        muteBeeps(true)
        r.startListening(Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, "ja-JP")
            .putExtra(android.speech.RecognizerIntent.EXTRA_MAX_RESULTS, 3))
    }

    override fun onAlertOpen(item: NotifItem, src: android.graphics.Rect?) {
        stopSpeech(); if (alert.listening) { recognizer?.cancel(); alert.listening = false }
        alertQueue.removeAll { it.key == item.key }
        alert.hide(opened = true)
        var ok = false
        item.intent?.let {
            try {
                val ao = if (src != null) ActivityOptions.makeClipRevealAnimation(hud, src.left, src.top, src.width(), src.height()) else ActivityOptions.makeBasic()
                if (Build.VERSION.SDK_INT >= 34) ao.setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                val opts = ao.toBundle()
                it.send(this, 0, null, null, null, null, opts); ok = true
            } catch (e: Exception) { }
        }
        if (!ok) packageManager.getLaunchIntentForPackage(item.pkg)?.let { safeStart(it); ok = true }
        if (!ok) toast("開けませんでした")
        if (item.autoCancel) try { NotifService.instance?.cancelNotification(item.key) } catch (e: Exception) { }
        alertQueue.clear()
    }

    override fun onAlertDismiss(item: NotifItem) {
        stopSpeech(); if (alert.listening) { recognizer?.cancel(); alert.listening = false }
        alertQueue.removeAll { it.key == item.key }
        showNext(speak = false)
    }

    override fun onTopStripTap() {
        if (!notifAccessEnabled()) askNotifAccess()
        else if (NotifService.instance == null) {
            try { android.service.notification.NotificationListenerService.requestRebind(ComponentName(this, NotifService::class.java)) } catch (e: Exception) { }
            toast("通知の受け取りをつなぎ直しています。ONLINEにならない場合は、通知へのアクセスを一度OFF→ONにしてください")
        } else {
            val v = !prefs.getBoolean("voice", true)
            prefs.edit().putBoolean("voice", v).apply()
            hud.voiceOn = v
            toast(if (v) "音声読み上げ：ON" else "音声読み上げ：OFF")
        }
    }

    // ---------- apps ----------
    private var pinsLoaded: String? = null
    private fun loadApps() {
        pinsLoaded = prefs.getString("pins", "[]")
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val cats = HashMap<String, Int>(); val texts = HashMap<String, String>(); val groups = HashMap<String, String>()
        apps = packageManager.queryIntentActivities(i, 0)
            .filter { it.activityInfo.packageName != packageName }
            .map { ri -> AppEntry(ri.loadLabel(packageManager).toString(), ri.activityInfo.packageName, ri.activityInfo.name) to (ri.activityInfo.applicationInfo?.category ?: -1) }
            .plus(Shortcuts.entries(this).map { it to -1 })   // ホーム画面に追加されたショートカット（Chromeの「ホーム画面に追加」など）
            .map { (a, sys) ->
                a.also {
                    cats[a.key] = AppText.categoryOf(a.label, a.pkg, sys)
                    texts[a.key] = AppText.searchText(a.label, a.pkg)
                    groups[a.key] = AppText.groupOf(a.label)
                }
            }
            // 索引の順（記号 → ABC → あかさたな → 漢字）に並べる
            .sortedWith(compareBy({ AppText.GROUPS.indexOf(groups[it.key] ?: "#") }, { AppText.norm(it.label) }))
        appCat = cats; appText = texts; appGroup = groups
        applyFilter()
        refreshDock()
    }

    private fun refreshDock() {
        val keys = prefs.getString("dock", "")!!.split("|").filter { it.isNotEmpty() }
        val byKey = apps.associateBy { it.key }
        hud.dock = keys.mapNotNull { byKey[it] }
    }

    private fun saveDock(keys: List<String>) = prefs.edit().putString("dock", keys.joinToString("|")).apply()

    /** アプリ一覧の長押しメニュー（リング登録・アンインストール） */
    private fun showAppMenu(app: AppEntry, after: () -> Unit) {
        val docked = hud.dock.any { it.key == app.key }
        val removable = try {
            val f = packageManager.getApplicationInfo(app.pkg, 0).flags
            f and android.content.pm.ApplicationInfo.FLAG_SYSTEM == 0 || f and android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP != 0
        } catch (e: Exception) { false }
        val items = mutableListOf(if (docked) "リングから外す" else "リングに登録")
        if (removable) items += "アンインストール"
        AlertDialog.Builder(this).setTitle(app.label)
            .setItems(items.toTypedArray()) { _, w ->
                if (w == 0) { toggleDock(app); after() }
                else safeStart(Intent(Intent.ACTION_DELETE, android.net.Uri.parse("package:${app.pkg}")))
            }.show()
    }

    private fun toggleDock(app: AppEntry) {
        val keys = prefs.getString("dock", "")!!.split("|").filter { it.isNotEmpty() }.toMutableList()
        if (keys.remove(app.key)) {
            toast("リングから外しました：${app.label}")
        } else {
            if (keys.size >= 10) { toast("リングに登録できるのは10個までです"); return }
            keys += app.key; toast("リングに登録：${app.label}")
        }
        saveDock(keys); refreshDock()
    }

    private fun launch(app: AppEntry, src: android.graphics.Rect? = null, delayMs: Long = 0) {
        prefs.edit().putInt("cnt:" + app.key, countOf(app) + 1).putLong("last:" + app.key, System.currentTimeMillis()).apply()
        val go = Runnable {
            try {
                val opts = src?.let {
                    android.app.ActivityOptions.makeClipRevealAnimation(hud, it.left, it.top, it.width(), it.height()).toBundle()
                }
                if (Shortcuts.isShortcut(app)) {
                    if (!Shortcuts.launch(this, app, src, opts)) toast("開けませんでした（HUD Launcherをホームアプリにしてください）")
                    return@Runnable
                }
                startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                    .setComponent(ComponentName(app.pkg, app.cls))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED), opts)
            } catch (e: Exception) { toast("起動できませんでした") }
        }
        if (delayMs > 0) handler.postDelayed(go, delayMs) else go.run()
    }

    // ---------- module (hosted app widget, e.g. Tesla) ----------
    override fun onStart() {
        super.onStart(); try { widgetHost.startListening() } catch (e: Exception) { }
        try {
            windowTracker = androidx.window.java.layout.WindowInfoTrackerCallbackAdapter(androidx.window.layout.WindowInfoTracker.getOrCreate(this))
            windowTracker?.addWindowLayoutInfoListener(this, mainExecutor, layoutConsumer)
        } catch (e: Throwable) { }
        (getSystemService(DISPLAY_SERVICE) as android.hardware.display.DisplayManager).registerDisplayListener(displayListener, handler)
        updateExternal()
    }
    override fun onStop() {
        super.onStop(); try { widgetHost.stopListening() } catch (e: Exception) { }
        try { windowTracker?.removeWindowLayoutInfoListener(layoutConsumer) } catch (e: Throwable) { }
        (getSystemService(DISPLAY_SERVICE) as android.hardware.display.DisplayManager).unregisterDisplayListener(displayListener)
    }

    // ウィジェットの置き場所：MODULE（テスラなど）と CALENDAR（TimeTreeなど）
    private val slotViews = HashMap<String, android.appwidget.AppWidgetHostView>()
    private val slotRects = HashMap<String, android.graphics.RectF>()
    private var pendingSlot = "module"
    private fun slotKey(slot: String) = if (slot == "cal") "calWidgetId" else "widgetId"
    private fun setLinked(slot: String, v: Boolean) { if (slot == "cal") hud.calendarLinked = v else hud.moduleLinked = v }

    override fun onModuleRect(r: android.graphics.RectF) { if (cockpitOn()) return; slotRects["module"] = android.graphics.RectF(r); placeWidget("module") }
    override fun onCalendarRect(r: android.graphics.RectF?) {
        if (r == null || cockpitOn()) slotRects.remove("cal") else slotRects["cal"] = android.graphics.RectF(r)
        placeWidget("cal")
    }

    private fun placeWidget(slot: String) {
        if (slot == "module") { placeModule(); return }
        val v = slotViews[slot] ?: return
        val rect = slotRects[slot]
        if (rect == null || rect.isEmpty) { v.visibility = View.GONE; return }
        v.visibility = View.VISIBLE
        layoutWidget(v, rect)
    }

    private fun layoutWidget(v: android.appwidget.AppWidgetHostView, rect: android.graphics.RectF) {
        val d = resources.displayMetrics.density
        val info = v.appWidgetInfo
        // ウィジェット本来の高さで描画してから、枠に収まるよう縮小する（詰め込みによる文字の重なり防止）
        val wantH = maxOf(rect.height(), (info?.minHeight ?: 0).toFloat(), 130 * d)
        // 計器の枠は幅が狭いので、横長のウィジェットは幅にも合わせて縮める
        val wantW = if (cockpitOn()) maxOf(rect.width(), (info?.minWidth ?: 0).toFloat()) else rect.width()
        val scale = minOf(rect.height() / wantH, rect.width() / wantW).coerceAtMost(1f)
        val natW = rect.width() / scale
        val natH = rect.height() / scale
        val lp = FrameLayout.LayoutParams(natW.toInt(), natH.toInt())
        lp.leftMargin = rect.left.toInt(); lp.topMargin = rect.top.toInt()
        v.layoutParams = lp
        v.pivotX = 0f; v.pivotY = 0f
        v.scaleX = scale; v.scaleY = scale
        val wdp = (natW / d).toInt(); val hdp = (natH / d).toInt()
        if (Build.VERSION.SDK_INT >= 31) {
            v.updateAppWidgetSize(Bundle(), listOf(android.util.SizeF(wdp.toFloat(), hdp.toFloat())))
        } else {
            @Suppress("DEPRECATION")
            v.updateAppWidgetSize(null, wdp, hdp, wdp, hdp)
        }
    }

    private fun restoreWidget() { restoreModule(); restoreSlot("cal") }

    // ---------- MODULE：複数のウィジェットを横スワイプで切り替え ----------
    private val modViews = ArrayList<android.appwidget.AppWidgetHostView>()
    private var modIndex = 0
    private var pendingModReplace = -1   // -1 = 追加、0以上 = その番号を差し替え

    private fun modIds(): MutableList<Int> {
        prefs.getString("widgetIds", null)?.let { return it.split(",").mapNotNull { x -> x.toIntOrNull() }.toMutableList() }
        val one = prefs.getInt("widgetId", -1)          // 以前の1枚だけの保存から引き継ぐ
        return if (one == -1) mutableListOf() else mutableListOf(one)
    }
    private fun saveModIds(l: List<Int>) = prefs.edit().putString("widgetIds", l.joinToString(",")).putInt("widgetIdx", modIndex).apply()

    private fun restoreModule() {
        modViews.forEach { moduleFrame.removeView(it) }; modViews.clear()
        val awm = android.appwidget.AppWidgetManager.getInstance(this)
        val ids = modIds().filter { awm.getAppWidgetInfo(it) != null }
        for (id in ids) {
            val info = awm.getAppWidgetInfo(id) ?: continue
            val v = widgetHost.createView(applicationContext, id, info); v.setAppWidget(id, info)
            moduleFrame.addView(v); modViews += v
        }
        modIndex = prefs.getInt("widgetIdx", 0).coerceIn(0, (modViews.size - 1).coerceAtLeast(0))
        saveModIds(ids)
        afterModuleChange()
    }

    /** ページ数：ウィジェット＋（外画面なら）再生コントロール */
    private fun modPageCount() = modViews.size + if (::hud.isInitialized && !cockpitOn() && hud.mediaInModule) 1 else 0

    override fun onModuleSwipe(dir: Int) = switchModule(dir)

    private fun afterModuleChange() {
        if (modIndex >= modPageCount()) modIndex = 0
        widgetView = modViews.getOrNull(modIndex)
        widgetView?.let { slotViews["module"] = it } ?: slotViews.remove("module")
        hud.moduleLinked = modViews.isNotEmpty(); cockpit.widgetLinked = modViews.isNotEmpty()
        hud.modulePages = modPageCount(); hud.modulePage = modIndex
        hud.moduleMediaPage = modIndex >= modViews.size && hud.mediaInModule
        placeModule()
    }

    private fun placeModule() {
        // 内画面⇔外画面の切り替えでページ数が変わったら合わせる
        if (::hud.isInitialized) {
            if (modIndex >= modPageCount()) modIndex = 0
            hud.modulePages = modPageCount(); hud.modulePage = modIndex
            hud.moduleMediaPage = modIndex >= modViews.size && hud.mediaInModule
        }
        val rect = slotRects["module"]
        modViews.forEachIndexed { i, v ->
            if (rect == null || rect.isEmpty) { v.visibility = View.GONE; return@forEachIndexed }
            layoutWidget(v, rect)
            v.translationX = 0f
            v.visibility = if (i == modIndex) View.VISIBLE else View.GONE
        }
    }

    /** dir = +1 で次、-1 で前へ。横にすべって入れ替わる */
    private fun switchModule(dir: Int) {
        val n = modPageCount()
        if (n < 2) return
        val oldV = modViews.getOrNull(modIndex)
        modIndex = (modIndex + dir + n) % n
        val nv = modViews.getOrNull(modIndex)
        val w = (slotRects["module"]?.width() ?: 600f)
        nv?.let { it.visibility = View.VISIBLE; it.translationX = dir * w; it.alpha = 0f; it.animate().translationX(0f).alpha(1f).setDuration(260).start() }
        oldV?.animate()?.translationX(-dir * w)?.alpha(0f)?.setDuration(260)?.withEndAction {
            oldV.visibility = View.GONE; oldV.translationX = 0f; oldV.alpha = 1f
        }?.start()
        SoundFx.play(SoundFx.Fx.TAP)
        widgetView = nv; nv?.let { slotViews["module"] = it }
        hud.modulePage = modIndex
        hud.moduleMediaPage = nv == null
        prefs.edit().putInt("widgetIdx", modIndex).apply()
    }

    /** ウィジェットの上での横スワイプだけを横取りして、ページ切り替えに使う（タップはウィジェットへそのまま渡す） */
    private inner class SwipeFrame(ctx: android.content.Context) : FrameLayout(ctx) {
        private var downX = 0f; private var downY = 0f; private var tracking = false
        private val slop = android.view.ViewConfiguration.get(ctx).scaledTouchSlop * 2
        override fun onInterceptTouchEvent(e: android.view.MotionEvent): Boolean {
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    downX = e.x; downY = e.y
                    tracking = modPageCount() > 1 && modIndex < modViews.size && slotRects["module"]?.contains(e.x, e.y) == true
                }
                android.view.MotionEvent.ACTION_MOVE -> if (tracking) {
                    val dx = e.x - downX; val dy = e.y - downY
                    if (kotlin.math.abs(dx) > slop && kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.5f) return true
                }
            }
            return false
        }
        override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
            if (!tracking || e.actionMasked == android.view.MotionEvent.ACTION_DOWN) return false
            if (e.actionMasked == android.view.MotionEvent.ACTION_UP) {
                val dx = e.x - downX
                if (kotlin.math.abs(dx) > slop) switchModule(if (dx < 0) 1 else -1)
                tracking = false
            }
            return true
        }
    }


    private fun restoreSlot(slot: String) {
        val id = prefs.getInt(slotKey(slot), -1)
        if (id == -1) { setLinked(slot, false); return }
        val info = android.appwidget.AppWidgetManager.getInstance(this).getAppWidgetInfo(id)
        if (info == null) { prefs.edit().remove(slotKey(slot)).apply(); setLinked(slot, false); return }
        showWidget(slot, id, info)
    }

    private fun showWidget(slot: String, id: Int, info: android.appwidget.AppWidgetProviderInfo) {
        slotViews.remove(slot)?.let { moduleFrame.removeView(it) }
        val v = widgetHost.createView(applicationContext, id, info)
        v.setAppWidget(id, info)
        moduleFrame.addView(v)
        slotViews[slot] = v
        if (slot == "module") widgetView = v
        prefs.edit().putInt(slotKey(slot), id).apply()
        setLinked(slot, true)
        placeWidget(slot)
    }

    private fun removeWidget(slot: String) {
        if (slot == "module") {
            val ids = modIds()
            if (modIndex in ids.indices) { widgetHost.deleteAppWidgetId(ids[modIndex]); ids.removeAt(modIndex) }
            modViews.getOrNull(modIndex)?.let { moduleFrame.removeView(it); modViews.removeAt(modIndex) }
            modIndex = modIndex.coerceAtMost((modViews.size - 1).coerceAtLeast(0))
            saveModIds(ids); afterModuleChange(); return
        }
        val id = prefs.getInt(slotKey(slot), -1)
        if (id != -1) widgetHost.deleteAppWidgetId(id)
        prefs.edit().remove(slotKey(slot)).apply()
        slotViews.remove(slot)?.let { moduleFrame.removeView(it) }
        if (slot == "module") widgetView = null
        setLinked(slot, false)
    }

    override fun onModuleEdit() = editSlot("module", "MODULE")
    override fun onCalendarEdit() = editSlot("cal", "CALENDAR")

    private fun editSlot(slot: String, title: String) {
        if (slot == "module") {
            if (modViews.isEmpty()) { pendingModReplace = -1; pickWidget(slot); return }
            AlertDialog.Builder(this).setTitle(title)
                .setItems(arrayOf("ウィジェットを追加", "ウィジェットを変更", "ウィジェットを外す")) { _, w ->
                    if (modIndex >= modViews.size) modIndex = 0
                    when (w) {
                        0 -> { pendingModReplace = -1; pickWidget(slot) }
                        1 -> { pendingModReplace = modIndex; pickWidget(slot) }
                        else -> removeWidget(slot)
                    }
                }.show()
            return
        }
        if (prefs.getInt(slotKey(slot), -1) != -1) {
            AlertDialog.Builder(this).setTitle(title)
                .setItems(arrayOf("ウィジェットを変更", if (slot == "cal") "ウィジェットを外す（標準のカレンダー表示に戻す）" else "ウィジェットを外す")) { _, w -> if (w == 0) pickWidget(slot) else removeWidget(slot) }
                .show()
        } else pickWidget(slot)
    }

    private fun pickWidget(slot: String) {
        val awm = android.appwidget.AppWidgetManager.getInstance(this)
        val prefer = if (slot == "cal") listOf("timetree", "calendar") else listOf("tesla", "timetree")
        // 古い版など、アプリ側が「一覧に出さない」としているウィジェットは除く
        val visible = awm.installedProviders.filter {
            android.os.Build.VERSION.SDK_INT < 28 ||
                (it.widgetFeatures and android.appwidget.AppWidgetProviderInfo.WIDGET_FEATURE_HIDE_FROM_PICKER) == 0
        }
        val providers = visible.sortedWith(compareBy(
            { p -> prefer.indexOfFirst { p.provider.packageName.contains(it, true) }.let { if (it < 0) 99 else it } },
            { it.loadLabel(packageManager).lowercase() }))
        if (providers.isEmpty()) { toast("追加できるウィジェットがありません"); return }
        val names = providers.map {
            val app = try { packageManager.getApplicationLabel(packageManager.getApplicationInfo(it.provider.packageName, 0)).toString() } catch (e: Exception) { "" }
            "$app ／ ${it.loadLabel(packageManager)}"
        }.toTypedArray()
        AlertDialog.Builder(this).setTitle(if (slot == "cal") "CALENDARに入れるウィジェット" else "MODULEに入れるウィジェット")
            .setItems(names) { _, i -> bindWidget(slot, providers[i]) }
            .setNegativeButton("キャンセル", null).show()
    }

    private fun bindWidget(slot: String, info: android.appwidget.AppWidgetProviderInfo) {
        val id = widgetHost.allocateAppWidgetId()
        pendingWidgetId = id; pendingSlot = slot
        val awm = android.appwidget.AppWidgetManager.getInstance(this)
        if (awm.bindAppWidgetIdIfAllowed(id, info.profile, info.provider, null)) configureWidget(id)
        else {
            @Suppress("DEPRECATION")
            startActivityForResult(Intent(android.appwidget.AppWidgetManager.ACTION_APPWIDGET_BIND)
                .putExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                .putExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider)
                .putExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE, info.profile), REQ_BIND)
        }
    }

    private fun configureWidget(id: Int) {
        val info = android.appwidget.AppWidgetManager.getInstance(this).getAppWidgetInfo(id) ?: return
        if (info.configure != null) {
            try { widgetHost.startAppWidgetConfigureActivityForResult(this, id, 0, REQ_CONFIG, null); return }
            catch (e: Exception) { }
        }
        finishWidget(id)
    }

    private fun finishWidget(id: Int) {
        val slot = pendingSlot
        if (slot == "module") {
            val ids = modIds()
            if (pendingModReplace in ids.indices) {
                if (ids[pendingModReplace] != id) widgetHost.deleteAppWidgetId(ids[pendingModReplace])
                ids[pendingModReplace] = id; modIndex = pendingModReplace
            } else { ids += id; modIndex = ids.size - 1 }
            pendingModReplace = -1
            saveModIds(ids); restoreModule(); return
        }
        val old = prefs.getInt(slotKey(slot), -1)
        if (old != -1 && old != id) widgetHost.deleteAppWidgetId(old)
        val info = android.appwidget.AppWidgetManager.getInstance(this).getAppWidgetInfo(id) ?: return
        showWidget(slot, id, info)
    }

    /** CALENDARにウィジェットを入れているときは、タップでそのアプリ（TimeTreeなど）を開く */
    private fun openCalendarApp() {
        val pkg = slotViews["cal"]?.appWidgetInfo?.provider?.packageName
        val i = pkg?.let { packageManager.getLaunchIntentForPackage(it) }
            ?: Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALENDAR)
        safeStart(i)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val id = pendingWidgetId
        if (id == -1) return
        if (resultCode != RESULT_OK) { widgetHost.deleteAppWidgetId(id); pendingWidgetId = -1; return }
        when (requestCode) {
            REQ_BIND -> configureWidget(id)
            REQ_CONFIG -> { finishWidget(id); pendingWidgetId = -1 }
        }
    }

    private fun rebuildGl() {
        if (cockpitOn()) return
        val old = glBg
        val idx = rootView.indexOfChild(old).coerceAtLeast(0)
        val fresh = GLBackground(this)
        rootView.addView(fresh, idx, FrameLayout.LayoutParams(-1, -1))
        rootView.removeView(old)
        glBg = fresh
        hud.gl = fresh
        fresh.paused = false
    }

    // ---------- コックピット風のホーム ----------
    private fun cockpitOn() = prefs.getBoolean("cockpit", true)
    private var cockpitLocatedAt = 0L
    private var cockpitTick = 0
    private var cockpitDim = false

    private fun setCockpit(on: Boolean) {
        if (on == cockpitOn()) return
        prefs.edit().putBoolean("cockpit", on).commit()
        SoundFx.play(SoundFx.Fx.OPEN)
        recreate()
    }

    private fun resumeCockpit() {
        cockpitTick = 0; dimCockpit(false)
        val fine = android.Manifest.permission.ACCESS_FINE_LOCATION; val coarse = android.Manifest.permission.ACCESS_COARSE_LOCATION
        val ok = android.content.pm.PackageManager.PERMISSION_GRANTED
        // 地図の現在地を正確にするため、詳しい位置の許可を1回だけ聞く
        if (checkSelfPermission(coarse) == ok && checkSelfPermission(fine) != ok && !prefs.getBoolean("askedFineMap", false)) {
            prefs.edit().putBoolean("askedFineMap", true).apply()
            requestPermissions(arrayOf(fine, coarse), REQ_LOC)
        }
        if (System.currentTimeMillis() - cockpitLocatedAt > 60_000) { cockpitLocatedAt = System.currentTimeMillis(); locate { } }
    }

    /** 1秒ごと：時計・曲の進み具合・次の予定（1分ごと）・暗くする待機 */
    private fun tickCockpit(s: Stats) {
        cockpit.stats = s
        if (cockpitTick++ % 60 == 0) thread {
            val now = System.currentTimeMillis()
            val e = events(0, 2).firstOrNull { !it.third && it.first > now && it.first - now < 24 * 3_600_000L }
            runOnUiThread { cockpit.event = e?.let { CockpitView.Event(it.first, it.second) } }
        }
        cockpit.invalidate()
        dimCockpit(System.currentTimeMillis() - hud.lastTouchAt > hud.idleTimeoutMs && drawer.visibility != View.VISIBLE)
    }

    private fun dimCockpit(dim: Boolean) {
        if (dim == cockpitDim) return
        cockpitDim = dim
        val a = if (dim) 0.4f else 1f
        cockpit.animate().alpha(a).setDuration(if (dim) 1500 else 150).start()
        moduleFrame.animate().alpha(a).setDuration(if (dim) 1500 else 150).start()
    }

    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        if (ev.actionMasked == android.view.MotionEvent.ACTION_DOWN && cockpitOn()) { hud.wake(); applyKeepScreen(); dimCockpit(false) }
        return super.dispatchTouchEvent(ev)
    }

    override fun onCockpitWidgetRect(r: android.graphics.RectF) {
        if (!cockpitOn()) return
        slotRects["module"] = android.graphics.RectF(r); placeWidget("module")
    }

    override fun onCockpit(action: String) {
        when (action) {
            "talk" -> { SoundFx.play(SoundFx.Fx.LISTEN); startAssistant() }
            "settings" -> onCoreLongPress()
            "apps" -> { SoundFx.play(SoundFx.Fx.OPEN); openDrawer() }
            "map" -> onDriveAction("nav")
            "event" -> safeStart(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("content://com.android.calendar/time/${System.currentTimeMillis()}")))
            "widget" -> onModuleEdit()
            "music" -> onDriveAction("music")
            "prev", "toggle", "next" -> onMediaAction(action)
            "home", "office" -> goTo(action)
            "homeEdit" -> askPlace("home", go = false)
            "officeEdit" -> askPlace("office", go = false)
        }
    }

    /** 行き先の住所は端末の中にだけ保存する */
    private fun goTo(key: String) {
        val addr = prefs.getString("place:$key", "") ?: ""
        if (addr.isEmpty()) { askPlace(key, go = true); return }
        val nav = Intent(Intent.ACTION_VIEW, android.net.Uri.parse("google.navigation:q=" + android.net.Uri.encode(addr))).setPackage("com.google.android.apps.maps")
        try { startActivity(nav) } catch (e: Exception) { safeStart(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("geo:0,0?q=" + android.net.Uri.encode(addr)))) }
    }

    private fun askPlace(key: String, go: Boolean) {
        val et = EditText(this).apply { setText(prefs.getString("place:$key", "")); setSingleLine() }
        AlertDialog.Builder(this).setTitle(if (key == "home") "自宅の住所" else "会社の住所").setView(et)
            .setPositiveButton("保存") { _, _ ->
                val v = et.text.toString().trim()
                prefs.edit().putString("place:$key", v).apply()
                if (go && v.isNotEmpty()) goTo(key)
            }
            .setNegativeButton("キャンセル", null).show()
    }

    // ---------- screen / effects ----------
    override fun onPanelsAlpha(a: Float) {
        if (cockpitOn()) return
        moduleFrame.alpha = a
        moduleFrame.visibility = if (a < 0.05f) View.INVISIBLE else View.VISIBLE
    }

    override fun onUserActivity() { applyKeepScreen() }

    private fun applyKeepScreen() {
        val mode = prefs.getInt("screenOn", 0)
        val on = when (mode) { 0 -> true; 1 -> hud.stats.charging; else -> false }
        if (on) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private var visualizer: android.media.audiofx.Visualizer? = null

    /** PiP互換モード：カメラ・マイク・実音の音楽解析・3D描画を止めて、他アプリの動作を邪魔しない */
    private fun pipSafe() = prefs.getBoolean("pipSafe", false)

    private fun startVisualizer() {
        // 出力音声の解析（Visualizer）は動画アプリの再生やPiPに影響することがあるので、明示的にONにしたときだけ使う
        if (!prefs.getBoolean("realSpectrum", false) || pipSafe()) return
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) return
        try {
            val v = android.media.audiofx.Visualizer(0)
            v.captureSize = android.media.audiofx.Visualizer.getCaptureSizeRange()[0].coerceAtLeast(128)
            val bands = FloatArray(32)
            v.setDataCaptureListener(object : android.media.audiofx.Visualizer.OnDataCaptureListener {
                override fun onWaveFormDataCapture(vz: android.media.audiofx.Visualizer?, w: ByteArray?, rate: Int) {}
                override fun onFftDataCapture(vz: android.media.audiofx.Visualizer?, fft: ByteArray?, rate: Int) {
                    fft ?: return
                    val n = fft.size / 2
                    var any = 0f
                    for (b in 0 until 32) {
                        // log-spaced bins
                        val lo = (Math.pow(n.toDouble(), b / 32.0)).toInt().coerceIn(1, n - 1)
                        val hi = (Math.pow(n.toDouble(), (b + 1) / 32.0)).toInt().coerceIn(lo + 1, n)
                        var mx = 0f
                        for (k in lo until hi) {
                            val re = fft[2 * k].toFloat(); val im = fft[2 * k + 1].toFloat()
                            mx = maxOf(mx, kotlin.math.sqrt(re * re + im * im))
                        }
                        val v2 = (kotlin.math.ln(1f + mx) / 4.5f).coerceIn(0f, 1f)
                        bands[b] = bands[b] * 0.5f + v2 * 0.5f
                        any += v2
                    }
                    hud.spectrum = if (any > 0.05f) bands.copyOf() else null
                }
            }, android.media.audiofx.Visualizer.getMaxCaptureRate() / 2, false, true)
            v.enabled = true
            visualizer = v
        } catch (e: Exception) { visualizer = null; hud.spectrum = null }
    }

    private fun stopVisualizer() {
        try { visualizer?.enabled = false; visualizer?.release() } catch (e: Exception) { }
        visualizer = null
    }

    // ---------- voice (TTS) ----------
    private var fxPlayer: android.media.MediaPlayer? = null
    private var reverb: android.media.audiofx.PresetReverb? = null

    private fun initTts() {
        ttsReady = false
        val engine = prefs.getString("ttsEngine", null)
        val listener = TextToSpeech.OnInitListener { st ->
            if (st != TextToSpeech.SUCCESS) return@OnInitListener
            val t = tts ?: return@OnInitListener
            t.language = Locale.JAPAN
            prefs.getString("ttsVoice", null)?.let { name -> t.voices?.firstOrNull { it.name == name }?.let { t.voice = it } }
            t.setPitch(prefs.getFloat("ttsPitch2", 0.8f))
            t.setSpeechRate(prefs.getFloat("ttsRate", 0.98f))
            t.setOnUtteranceProgressListener(object : android.speech.tts.UtteranceProgressListener() {
                override fun onStart(id: String?) {}
                override fun onDone(id: String?) { runOnUiThread { utteranceDone(id ?: "") } }
                @Deprecated("Deprecated in Java") override fun onError(id: String?) {}
            })
            ttsReady = true
        }
        tts?.shutdown()
        tts = if (engine != null) TextToSpeech(this, listener, engine) else TextToSpeech(this, listener)
    }

    private fun voiceStyle() = prefs.getInt("voiceStyle", 1)

    private fun sample() = "お呼びでしょうか、${callName()}。本日もすべてのシステムは正常です。"

    /** 読み上げ。エフェクトONなら一度ファイルに合成して残響をかけて再生 */
    private var speakSeq = 0

    // 音声認識の開始・終了の「ピコッ」というシステム音を消す（聞き取り中だけ通知音などをミュート）
    private var beepMuted = false
    private val mutedStreams = ArrayList<Int>()
    private val unmuteRunner = Runnable { muteBeeps(false) }

    private fun muteBeeps(on: Boolean) {
        val am = getSystemService(AUDIO_SERVICE) as AudioManager
        if (on) {
            handler.removeCallbacks(unmuteRunner)
            if (beepMuted) return
            beepMuted = true; mutedStreams.clear()
            val streams = mutableListOf(AudioManager.STREAM_NOTIFICATION, AudioManager.STREAM_SYSTEM, AudioManager.STREAM_ACCESSIBILITY)
            if (!mediaPlaying()) streams += AudioManager.STREAM_MUSIC   // 動画・音楽の再生中は止めない
            for (st in streams) try {
                if (!am.isStreamMute(st)) { am.adjustStreamVolume(st, AudioManager.ADJUST_MUTE, 0); mutedStreams += st }
            } catch (e: Exception) { }
            prefs.edit().putString("mutedStreams", mutedStreams.joinToString(",")).apply()
        } else {
            if (!beepMuted) return
            beepMuted = false
            for (st in mutedStreams) try { am.adjustStreamVolume(st, AudioManager.ADJUST_UNMUTE, 0) } catch (e: Exception) { }
            mutedStreams.clear()
            prefs.edit().remove("mutedStreams").apply()
        }
    }

    /** 終了音が鳴り終わるまで少し待ってから戻す */
    private fun unmuteLater(ms: Long = 2200) { handler.removeCallbacks(unmuteRunner); handler.postDelayed(unmuteRunner, ms) }

    private fun speakOut(text: String, id: String) {
        handler.removeCallbacks(unmuteRunner); muteBeeps(false)
        if (useEleven()) {
            stopSpeech(); stopWake(); hud.speaking = true
            val seq = ++speakSeq
            thread {
                val f = java.io.File(cacheDir, "el_out_${seq % 2}.mp3")
                val ok = elevenTts(text, f)
                runOnUiThread {
                    if (seq != speakSeq) return@runOnUiThread   // 新しい発話に置き換わった
                    if (ok) playWithFx(f, id)
                    else { toast("ElevenLabsで読み上げできなかったので、スマホの声で話します"); speakDevice(text, id) }
                }
            }
            return
        }
        speakDevice(text, id)
    }

    private fun speakDevice(text: String, id: String) {
        val t = tts ?: return
        if (!ttsReady) return
        stopSpeech()
        stopWake()
        hud.speaking = true
        if ((voiceStyle() > 0)) {
            val f = java.io.File(cacheDir, "tts_out.wav")
            t.synthesizeToFile(text, null, f, "fx:$id")
        } else t.speak(text, TextToSpeech.QUEUE_FLUSH, null, id)
    }

    private fun utteranceDone(id: String) {
        if (id.startsWith("seg:")) { segLatches.remove(id)?.countDown(); return }
        if (id.startsWith("fx:")) {
            val raw = java.io.File(cacheDir, "tts_out.wav"); val proc = java.io.File(cacheDir, "tts_fx.wav")
            val style = voiceStyle()
            thread {
                val ok = VoiceFx.process(raw, proc, style)
                runOnUiThread { playWithFx(if (ok) proc else raw, id.removePrefix("fx:")) }
            }
        }
        else onSpoken(id)
    }

    private fun playWithFx(f: java.io.File, id: String) {
        try {
            fxPlayer?.release()
            if (reverb == null) reverb = android.media.audiofx.PresetReverb(0, 0).apply {
                preset = android.media.audiofx.PresetReverb.PRESET_LARGEROOM; enabled = true
            }
            val mp = android.media.MediaPlayer()
            mp.setAudioAttributes(android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_ASSISTANT)
                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH).build())
            mp.setDataSource(f.path)
            mp.prepare()
            if (voiceStyle() > 0) reverb?.let { mp.attachAuxEffect(it.id); mp.setAuxEffectSendLevel(if (useEleven()) 0.22f else 0.32f) }
            mp.setOnCompletionListener { it.release(); if (fxPlayer === it) fxPlayer = null; onSpoken(id) }
            fxPlayer = mp
            mp.start()
        } catch (e: Exception) {
            // エフェクトが使えない端末では普通に読み上げ
            onSpoken(id)
        }
    }

    // ---------- ElevenLabs ----------
    private fun elKey() = prefs.getString("elKey", "") ?: ""
    private fun useEleven() = prefs.getString("ttsProvider", "device") == "eleven" && elKey().isNotEmpty() && !prefs.getString("elVoiceId", "").isNullOrEmpty()

    /** ElevenLabs で音声を作って mp3 に保存（バックグラウンドで呼ぶ） */
    private fun elevenTts(text: String, out: java.io.File, voiceId: String? = null): Boolean {
        val vid = voiceId ?: prefs.getString("elVoiceId", "")!!
        // 選んだモデルが使えない場合は、日本語に強い定番モデルへ順に切り替える
        val models = listOf(prefs.getString("elModel", "eleven_v4_turbo")!!, "eleven_multilingual_v2", "eleven_flash_v2_5").distinct()
        for (m in models) {
            try {
                val con = URL("https://api.elevenlabs.io/v1/text-to-speech/$vid?output_format=mp3_44100_128").openConnection() as HttpURLConnection
                con.requestMethod = "POST"; con.doOutput = true; con.connectTimeout = 10000; con.readTimeout = 30000
                con.setRequestProperty("xi-api-key", elKey())
                con.setRequestProperty("content-type", "application/json")
                con.setRequestProperty("accept", "audio/mpeg")
                val body = JSONObject().put("text", text).put("model_id", m)
                    .put("voice_settings", JSONObject().put("stability", 0.55).put("similarity_boost", 0.8).put("style", 0.15))
                con.outputStream.use { it.write(body.toString().toByteArray()) }
                val code = con.responseCode
                if (code in 200..299) {
                    con.inputStream.use { inp -> out.outputStream().use { inp.copyTo(it) } }
                    if (m != prefs.getString("elModel", "eleven_v4_turbo")) prefs.edit().putString("elModel", m).apply()
                    return true
                }
                if (code == 401 || code == 402 || code == 429) return false
            } catch (e: Exception) { }
        }
        return false
    }

    private fun setupEleven() {
        val et = EditText(this).apply {
            hint = "ElevenLabs APIキー"; setSingleLine(); setText(elKey())
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        AlertDialog.Builder(this).setTitle("ElevenLabs APIキー")
            .setMessage("ElevenLabsにログインし、設定のAPIキー画面で発行したキーを貼り付けてください。キーはこの端末の中にだけ保存されます。")
            .setView(et)
            .setPositiveButton("次へ（声を選ぶ）") { _, _ -> prefs.edit().putString("elKey", et.text.toString().trim()).apply(); pickElevenVoice() }
            .setNeutralButton("ElevenLabsを開く") { _, _ -> safeStart(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://elevenlabs.io/app/settings/api-keys"))) }
            .setNegativeButton("キャンセル", null).show()
    }

    private fun pickElevenVoice() {
        if (elKey().isEmpty()) { setupEleven(); return }
        toast("声の一覧を取得しています…")
        thread {
            val list = try {
                val con = URL("https://api.elevenlabs.io/v1/voices").openConnection() as HttpURLConnection
                con.setRequestProperty("xi-api-key", elKey()); con.connectTimeout = 10000; con.readTimeout = 20000
                if (con.responseCode !in 200..299) null else {
                    val arr = JSONObject(con.inputStream.bufferedReader().readText()).getJSONArray("voices")
                    (0 until arr.length()).map { arr.getJSONObject(it) }
                }
            } catch (e: Exception) { null }
            runOnUiThread {
                if (list == null) { toast("取得できませんでした。APIキーを確認してください"); return@runOnUiThread }
                // 男性・低め・落ち着いた声を上に
                fun score(v: JSONObject): Int {
                    val l = v.optJSONObject("labels"); val txt = (l?.toString() ?: "").lowercase() + " " + v.optString("description").lowercase()
                    var sc = 0
                    if (txt.contains("male") && !txt.contains("female")) sc -= 10
                    listOf("deep", "calm", "british", "narrat", "authoritative", "middle").forEach { if (txt.contains(it)) sc -= 2 }
                    return sc
                }
                val voices = list.sortedBy { score(it) }
                val labels = voices.map { v ->
                    val l = v.optJSONObject("labels")
                    val tags = listOfNotNull(l?.optString("gender")?.takeIf { it.isNotEmpty() }, l?.optString("age")?.takeIf { it.isNotEmpty() },
                        l?.optString("accent")?.takeIf { it.isNotEmpty() }, l?.optString("description")?.takeIf { it.isNotEmpty() }).joinToString(" / ")
                    "${v.optString("name")}\n$tags"
                }.toTypedArray()
                var chosen = voices.indexOfFirst { it.optString("voice_id") == prefs.getString("elVoiceId", "") }.coerceAtLeast(0)
                AlertDialog.Builder(this).setTitle("ElevenLabsの声（タップで試聴）")
                    .setSingleChoiceItems(labels, chosen) { _, w ->
                        chosen = w
                        val vid = voices[w].optString("voice_id")
                        stopSpeech(); val seq = ++speakSeq
                        thread {
                            val f = java.io.File(cacheDir, "el_preview.mp3")
                            val ok = elevenTts(sample(), f, vid)
                            runOnUiThread { if (seq == speakSeq) { if (ok) playWithFx(f, "preview") else toast("試聴できませんでした（残りの文字数やキーを確認してください）") } }
                        }
                    }
                    .setPositiveButton("この声にする") { _, _ ->
                        prefs.edit().putString("elVoiceId", voices[chosen].optString("voice_id"))
                            .putString("elVoiceName", voices[chosen].optString("name")).putString("ttsProvider", "eleven").apply()
                        toast("${voices[chosen].optString("name")} の声に切り替えました")
                    }
                    .setNegativeButton("キャンセル", null).show()
            }
        }
    }

    private fun stopSpeech() {
        speakSeq++
        stopReply()
        tts?.stop()
        if (::hud.isInitialized) hud.speaking = false
        fxPlayer?.let { try { it.stop() } catch (e: Exception) { }; it.release() }
        fxPlayer = null
    }

    private fun pickVoice() {
        val t = tts ?: return
        val voices = (t.voices ?: emptySet()).filter { it.locale.language == "ja" }
            .sortedWith(compareBy({ it.isNetworkConnectionRequired }, { -it.quality }, { it.name }))
        if (voices.isEmpty()) { toast("日本語の声が見つかりません。エンジンを切り替えてみてください"); return }
        val labels = voices.mapIndexed { i, v ->
            val kind = if (v.name.contains("male", true) && !v.name.contains("female", true)) "男性系" else ""
            "声 ${i + 1}  ${kind}${if (v.isNetworkConnectionRequired) "（高音質・要通信）" else ""}\n${v.name}"
        }.toTypedArray()
        var chosen = voices.indexOfFirst { it.name == t.voice?.name }.coerceAtLeast(0)
        AlertDialog.Builder(this).setTitle("声を選ぶ（タップで試聴）")
            .setSingleChoiceItems(labels, chosen) { _, w -> chosen = w; t.voice = voices[w]; speakOut(sample(), "preview") }
            .setPositiveButton("決定") { _, _ -> prefs.edit().putString("ttsVoice", voices[chosen].name).apply(); toast("声を保存しました") }
            .setNegativeButton("キャンセル") { _, _ ->
                prefs.getString("ttsVoice", null)?.let { n -> t.voices?.firstOrNull { it.name == n }?.let { t.voice = it } }
            }.show()
    }

    private fun tuneVoice() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(12), dp(24), 0) }
        fun bar(title: String, key: String, def: Float): SeekBar {
            val tv = TextView(this).apply { textSize = 14f }
            val sb = SeekBar(this).apply { max = 100; progress = (((prefs.getFloat(key, def) - 0.5f) / 1.0f) * 100).toInt() }
            fun upd() { tv.text = String.format(Locale.US, "%s：%.2f", title, 0.5f + sb.progress / 100f) }
            upd()
            sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) = upd()
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
            box.addView(tv); box.addView(sb)
            return sb
        }
        val pitch = bar("声の高さ（低いほど落ち着いた声）", "ttsPitch2", 0.8f)
        val rate = bar("話す速さ", "ttsRate", 0.98f)
        AlertDialog.Builder(this).setTitle("声の高さ・速さ").setView(box)
            .setPositiveButton("保存") { _, _ ->
                val p = 0.5f + pitch.progress / 100f; val r = 0.5f + rate.progress / 100f
                prefs.edit().putFloat("ttsPitch2", p).putFloat("ttsRate", r).apply()
                tts?.setPitch(p); tts?.setSpeechRate(r); speakOut(sample(), "preview")
            }
            .setNeutralButton("試聴") { _, _ ->
                tts?.setPitch(0.5f + pitch.progress / 100f); tts?.setSpeechRate(0.5f + rate.progress / 100f); speakOut(sample(), "preview")
                handler.postDelayed({ tuneVoice() }, 300)
            }
            .setNegativeButton("キャンセル", null).show()
    }

    private fun pickEngine() {
        val engines = tts?.engines ?: emptyList()
        if (engines.isEmpty()) { toast("読み上げエンジンが見つかりません"); return }
        AlertDialog.Builder(this).setTitle("読み上げエンジン")
            .setItems(engines.map { it.label }.toTypedArray()) { _, w ->
                prefs.edit().putString("ttsEngine", engines[w].name).remove("ttsVoice").apply()
                initTts(); toast("${engines[w].label} に切り替えました。「声を選ぶ」から声を選んでください")
            }.show()
    }

    /** 通知の演出を試す（本物の通知と同じ流れ） */
    private var testSeq = 0
    private fun testNotification() {
        val line = "jp.naver.line.android"
        val hasLine = try { packageManager.getApplicationInfo(line, 0); true } catch (e: Exception) { false }
        // 試すたびに、メッセージ → メール → 予定 → 緊急 の順で種類が変わる
        val cat = arrayOf("msg", "email", "event", "call")[testSeq % 4]
        val what = arrayOf("メッセージ", "メール", "予定", "緊急")[testSeq % 4]
        testSeq++
        val item = NotifItem("hud-test-" + System.currentTimeMillis(), if (hasLine && cat == "msg") line else packageName,
            if (hasLine && cat == "msg") "LINE" else "HUD TEST", "${aiName()}", "これは「$what」の通知演出のテストです。もう一度試すと、次の種類と別の登場演出に切り替わります。",
            null, false, System.currentTimeMillis(), null, cat)
        onNotif(item, live = true)
    }

    // ---------- payment module ----------
    private val PAY_CANDIDATES = listOf("jp.ne.paypay.android.app", "jp.co.rakuten.pay", "com.nttdocomo.android.dpay", "jp.auone.wallet", "jp.co.rakuten.rpay")

    private fun installed(pkg: String) = try { packageManager.getApplicationInfo(pkg, 0); true } catch (e: Exception) { false }

    private fun payPkg(): String? {
        prefs.getString("payPkg", null)?.let { if (installed(it)) return it }
        return PAY_CANDIDATES.firstOrNull { installed(it) }
    }

    private fun refreshPay() { hud.payEnabled = payPkg() != null }

    /** アプリのショートカット（長押しメニューの項目）を取得。ホームアプリなので使える */
    private fun shortcutsOf(pkg: String): List<android.content.pm.ShortcutInfo> {
        val la = getSystemService(LAUNCHER_APPS_SERVICE) as android.content.pm.LauncherApps
        if (!la.hasShortcutHostPermission()) return emptyList()
        return try {
            val q = android.content.pm.LauncherApps.ShortcutQuery().setPackage(pkg).setQueryFlags(
                android.content.pm.LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST or android.content.pm.LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or
                    android.content.pm.LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED)
            (la.getShortcuts(q, android.os.Process.myUserHandle()) ?: emptyList()).filter { it.isEnabled }.sortedBy { it.rank }
        } catch (e: Exception) { emptyList() }
    }

    private fun payScore(label: String): Int = when {
        listOf("支払", "払う", "バーコード", "コード", "pay").any { label.contains(it, true) } -> 0
        listOf("スキャン", "読み取", "scan").any { label.contains(it, true) } -> 1
        listOf("送る", "送金", "受け取").any { label.contains(it) } -> 2
        else -> 3
    }

    override fun onPay() {
        val pkg = payPkg() ?: run { toast("決済アプリが見つかりません"); return }
        val la = getSystemService(LAUNCHER_APPS_SERVICE) as android.content.pm.LauncherApps
        val dens = resources.displayMetrics.densityDpi
        val acts = shortcutsOf(pkg).sortedBy { payScore(it.shortLabel?.toString() ?: "") }.take(4).map {
            PayOverlay.Action(it.id, (it.shortLabel ?: it.longLabel ?: "").toString(), try { la.getShortcutIconDrawable(it, dens) } catch (e: Exception) { null })
        }
        val appIcon = try { packageManager.getApplicationIcon(pkg) } catch (e: Exception) { null }
        val name = try { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() } catch (e: Exception) { pkg }
        closeDrawer()
        pay.open(name, appIcon, acts + PayOverlay.Action("__app__", "アプリを開く", appIcon))
    }

    override fun onPayAction(action: PayOverlay.Action, src: android.graphics.Rect) {
        val pkg = payPkg() ?: return
        handler.postDelayed({
            pay.close()
            if (action.id == "__app__") openPayApp(pkg, src) else startShortcut(pkg, action.id, src)
        }, 250)
    }

    override fun onPayClose() { pay.close() }

    private fun openPayApp(pkg: String, src: android.graphics.Rect?) {
        packageManager.getLaunchIntentForPackage(pkg)?.let { i ->
            val opts = src?.let { android.app.ActivityOptions.makeClipRevealAnimation(hud, it.left, it.top, it.width(), it.height()).toBundle() }
            try { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), opts) } catch (e: Exception) { toast("開けませんでした") }
        }
    }

    private fun startShortcut(pkg: String, id: String, src: android.graphics.Rect?) {
        val la = getSystemService(LAUNCHER_APPS_SERVICE) as android.content.pm.LauncherApps
        try {
            val opts = src?.let { android.app.ActivityOptions.makeClipRevealAnimation(hud, it.left, it.top, it.width(), it.height()).toBundle() }
            la.startShortcut(pkg, id, src, opts, android.os.Process.myUserHandle())
        } catch (e: Exception) { openPayApp(pkg, src) }
    }

    /** 声やボタンから直接「支払う」「スキャン」を開く */
    private fun payDirect(pkg: String, act: String) {
        val list = shortcutsOf(pkg)
        val hit = when (act) {
            "pay" -> list.firstOrNull { payScore(it.shortLabel?.toString() ?: "") == 0 }
            "scan" -> list.firstOrNull { payScore(it.shortLabel?.toString() ?: "") == 1 }
            else -> null
        }
        if (hit != null) startShortcut(pkg, hit.id, null) else openPayApp(pkg, null)
    }

    private fun pickPayApp() {
        val all = apps.distinctBy { it.pkg }
        val names = all.map { it.label }.toTypedArray()
        AlertDialog.Builder(this).setTitle("¥ PAY で使う決済アプリ")
            .setItems(names) { _, w -> prefs.edit().putString("payPkg", all[w].pkg).apply(); refreshPay(); toast("${all[w].label} を設定しました") }
            .setNegativeButton("キャンセル", null).show()
    }

    // ---------- memory ----------
    private fun memories(): List<String> = try {
        val a = org.json.JSONArray(prefs.getString("memories", "[]")); (0 until a.length()).map { a.getString(it) }
    } catch (e: Exception) { emptyList() }
    private fun saveMemories(list: List<String>) = prefs.edit().putString("memories", org.json.JSONArray(list).toString()).apply()

    private fun showMemories() {
        val list = memories()
        if (list.isEmpty()) { toast("${aiName()}はまだ何も覚えていません"); return }
        val checked = BooleanArray(list.size)
        AlertDialog.Builder(this).setTitle("${aiName()}が覚えていること（チェックして削除）")
            .setMultiChoiceItems(list.toTypedArray(), checked) { _, i, c -> checked[i] = c }
            .setPositiveButton("チェックを削除") { _, _ -> saveMemories(list.filterIndexed { i, _ -> !checked[i] }); toast("削除しました") }
            .setNegativeButton("閉じる", null).show()
    }

    // ---------- face ----------
    /** 手のジェスチャーを使うか（既定：充電中かワークショップモードのときだけ） */
    private fun gesturesWanted(): Boolean = when (prefs.getInt("gestureMode", 0)) {
        1 -> true; 2 -> false; else -> hud.stats.charging || hud.workshop
    }

    private fun startFace() {
        if (pipSafe() || mediaPlaying()) { face?.stop(); return }
        val faceOn = prefs.getBoolean("faceOn", true)
        val g = gesturesWanted()
        if ((!faceOn && !g) || scan.isShowing || !resumed) { face?.stop(); return }
        if (checkSelfPermission(android.Manifest.permission.CAMERA) != android.content.pm.PackageManager.PERMISSION_GRANTED) return
        val f = face ?: FaceWatcher(this, camOwner) { present -> if (prefs.getBoolean("faceOn", true)) onFace(present) }.also { face = it }
        f.onSwipe = { dir -> hud.gestureHit(); if (!assistant.isShowing && !alert.isShowing && !drive.isShowing) { closeDrawer(); if (cockpitOn()) hud.wake() else hud.airSwipe(dir) } }
        f.onStatus = { st, motion ->
            hud.gestureState = when { st == -1 -> -1; st == 0 -> 0; f.gestures -> 2; else -> 1 }
            hud.gestureMotion = motion
        }
        f.onCover = {
            if (!assistant.isShowing && !scan.isShowing) {
                try { (getSystemService(VIBRATOR_MANAGER_SERVICE) as android.os.VibratorManager).defaultVibrator
                    .vibrate(android.os.VibrationEffect.createPredefined(android.os.VibrationEffect.EFFECT_CLICK)) } catch (e: Exception) { }
                hud.gestureHit()
                startAssistant()
            }
        }
        if (!f.running) faceGoneAt = System.currentTimeMillis()
        f.start(g)
    }

    // ---------- workshop mode (Foldを半分に折る) ----------
    private var windowTracker: androidx.window.java.layout.WindowInfoTrackerCallbackAdapter? = null
    private val layoutConsumer = androidx.core.util.Consumer<androidx.window.layout.WindowLayoutInfo> { info ->
        val fold = info.displayFeatures.filterIsInstance<androidx.window.layout.FoldingFeature>().firstOrNull()
        val table = fold != null && fold.state == androidx.window.layout.FoldingFeature.State.HALF_OPENED &&
            fold.orientation == androidx.window.layout.FoldingFeature.Orientation.HORIZONTAL
        val was = hud.workshop
        if (table) {
            val loc = IntArray(2); hud.getLocationInWindow(loc)
            hud.setHinge((fold!!.bounds.centerY() - loc[1]).toFloat())
        } else hud.setHinge(-1f)
        if (hud.workshop != was) {
            if (hud.workshop && canSpeakProactive()) speakOut("ワークショップモードに切り替えます。", "drive")
            startFace()
        }
    }

    // ---------- external display ----------
    private var extHud: ExternalHud? = null
    private val displayListener = object : android.hardware.display.DisplayManager.DisplayListener {
        override fun onDisplayAdded(id: Int) = updateExternal()
        override fun onDisplayRemoved(id: Int) = updateExternal()
        override fun onDisplayChanged(id: Int) {}
    }

    private fun updateExternal() {
        val dm = getSystemService(DISPLAY_SERVICE) as android.hardware.display.DisplayManager
        val d = dm.getDisplays(android.hardware.display.DisplayManager.DISPLAY_CATEGORY_PRESENTATION).firstOrNull()
        if (!prefs.getBoolean("extOn", true) || d == null) { extHud?.dismiss(); extHud = null; return }
        if (extHud?.display?.displayId == d.displayId) return
        extHud?.dismiss()
        extHud = try { ExternalHud(this, d).also { it.show(); syncExternal() } } catch (e: Exception) { null }
    }

    private fun syncExternal() {
        val e = extHud ?: return
        if (!e.isShowing) return
        try {
            e.hud.stats = hud.stats; e.hud.media = hud.media; e.hud.dock = hud.dock
            e.hud.geoLat = hud.geoLat; e.hud.geoLon = hud.geoLon; e.hud.userTag = hud.userTag
            e.hud.notifLink = hud.notifLink; e.hud.speaking = hud.speaking; e.hud.thinking = hud.thinking
            if (e.hud.tasks !== hud.tasks) { e.hud.tasks = hud.tasks; e.hud.tasksStamp = hud.tasksStamp; e.hud.tasksNote = hud.tasksNote }
        } catch (ex: Exception) { }
    }

    private fun onFace(present: Boolean) {
        val now = System.currentTimeMillis()
        if (present) {
            val away = now - faceGoneAt
            faceSeenAt = now
            hud.wake(); applyKeepScreen()
            // しばらく離れていた後に顔が戻ってきたら「本人確認」演出
            if (away > 20_000 && now - bootStartMs() > 4000) {
                hud.faceGreet()
                val lastVoice = prefs.getLong("faceVoiceAt", 0)
                if (away > 5 * 60_000 && now - lastVoice > 30 * 60_000 && canSpeakProactive()) {
                    prefs.edit().putLong("faceVoiceAt", now).apply()
                    speakOut("おかえりなさいませ、${callName()}。", "drive")
                }
            }
        } else faceGoneAt = now
    }

    private var resumedAt = 0L
    private fun bootStartMs() = resumedAt

    // ---------- scan ----------
    override fun onScan() = openScan(null)

    private var scanQuestion: String? = null
    private fun openScan(question: String?) {
        if (checkSelfPermission(android.Manifest.permission.CAMERA) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(android.Manifest.permission.CAMERA), REQ_CAM); return
        }
        if (apiKey().isEmpty()) { askApiKey(); return }
        stopWake(); face?.stop(); closeDrawer()
        scan.open()
        scanQuestion = question
        if (!question.isNullOrBlank()) handler.postDelayed({ if (scan.isShowing) scan.grab()?.let { onScanAnalyze(it, question) } }, 1600)
    }

    override fun onScanClose() {
        stopSpeech(); recognizer?.cancel()
        scan.close()
        startFace()
    }

    override fun onScanAnalyze(frame: Bitmap, question: String?) {
        scan.state = ScanOverlay.State.ANALYZING
        stopSpeech()
        val q = question?.takeIf { it.isNotBlank() } ?: "これは何ですか？見えているものを特定し、役立つ情報をひとつ添えて答えてください。"
        val sys = systemPrompt() + "\nいまカメラのスキャンモードです。画像を見て、執事らしく2〜3文で簡潔に答えてください。商品やラベルの文字が読めれば活用してください。"
        thread {
            val out = try {
                val scaled = scaleDown(frame, 1024)
                val bos = java.io.ByteArrayOutputStream(); scaled.compress(Bitmap.CompressFormat.JPEG, 82, bos)
                agent.apiKey = apiKey()
                agent.vision(android.util.Base64.encodeToString(bos.toByteArray(), android.util.Base64.NO_WRAP), q, sys)
            } catch (e: ClaudeAgent.ApiError) { "ERR:" + e.message }
            runOnUiThread {
                if (!scan.isShowing) return@runOnUiThread
                scan.state = ScanOverlay.State.RESULT
                if (out.startsWith("ERR:")) scan.result = out.removePrefix("ERR:")
                else { scan.result = out; speakOut(out, "scan") }
            }
        }
    }

    private fun scaleDown(b: Bitmap, maxSide: Int): Bitmap {
        val m = maxOf(b.width, b.height); if (m <= maxSide) return b
        val s = maxSide.toFloat() / m
        return Bitmap.createScaledBitmap(b, (b.width * s).toInt(), (b.height * s).toInt(), true)
    }

    override fun onScanAsk() {
        stopSpeech()
        if (!android.speech.SpeechRecognizer.isRecognitionAvailable(this)) return
        recognizer?.destroy()
        val r = makeRecognizer(); recognizer = r
        scan.heard = ""; scan.state = ScanOverlay.State.LISTENING
        r.setRecognitionListener(object : android.speech.RecognitionListener {
            override fun onReadyForSpeech(p: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rms: Float) {}
            override fun onBufferReceived(b: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(t: Int, b: Bundle?) {}
            override fun onPartialResults(b: Bundle?) { b?.getStringArrayList(android.speech.SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let { scan.heard = it } }
            override fun onError(error: Int) { unmuteLater(); recognizer?.destroy(); recognizer = null; if (scan.isShowing) scan.state = ScanOverlay.State.LIVE }
            override fun onResults(b: Bundle?) {
                val q = b?.getStringArrayList(android.speech.SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                if (!scan.isShowing) return
                if (q.isBlank()) { scan.state = ScanOverlay.State.LIVE; return }
                scan.heard = q
                scan.grab()?.let { onScanAnalyze(it, q) }
            }
        })
        muteBeeps(true)
        r.startListening(Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, "ja-JP")
            .putExtra(android.speech.RecognizerIntent.EXTRA_PARTIAL_RESULTS, true))
    }

    // ---------- proactive (アトラスから話しかける) ----------
    private var rainProb: List<Int> = emptyList()
    private val announced = HashSet<String>()
    private var lastBattWarn = 100

    private fun canSpeakProactive() = resumed && ttsReady && !silentMode() && !mediaPlaying() && !assistant.isShowing && !alert.isShowing && fxPlayer == null

    /** 予定一覧（dayOffset日後から days日分） */
    private fun events(dayOffset: Int, days: Int = 1): List<Triple<Long, String, Boolean>> {
        if (checkSelfPermission(android.Manifest.permission.READ_CALENDAR) != android.content.pm.PackageManager.PERMISSION_GRANTED) return emptyList()
        val cal = java.util.Calendar.getInstance().apply { set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0); set(java.util.Calendar.SECOND, 0); add(java.util.Calendar.DAY_OF_MONTH, dayOffset) }
        val start = cal.timeInMillis; val end = start + days * 86_400_000L
        val uri = android.provider.CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            android.content.ContentUris.appendId(it, start); android.content.ContentUris.appendId(it, end)
        }.build()
        val out = ArrayList<Triple<Long, String, Boolean>>()
        try {
            contentResolver.query(uri, arrayOf(android.provider.CalendarContract.Instances.BEGIN, android.provider.CalendarContract.Instances.TITLE, android.provider.CalendarContract.Instances.ALL_DAY),
                null, null, android.provider.CalendarContract.Instances.BEGIN + " ASC")?.use {
                while (it.moveToNext()) out += Triple(it.getLong(0), it.getString(1) ?: "(無題)", it.getInt(2) == 1)
            }
        } catch (e: Exception) { }
        return out
    }

    private fun eventsText(dayOffset: Int, days: Int = 1): String {
        if (checkSelfPermission(android.Manifest.permission.READ_CALENDAR) != android.content.pm.PackageManager.PERMISSION_GRANTED) return "カレンダーへのアクセスが未許可"
        val ev = events(dayOffset, days)
        if (ev.isEmpty()) return "予定なし"
        val f = java.text.SimpleDateFormat(if (days > 1) "M/d(E) H:mm" else "H:mm", Locale.JAPAN)
        return ev.take(10).joinToString("、") { (t, title, allDay) -> if (allDay) "終日 $title" else "${f.format(java.util.Date(t))} $title" }
    }

    /** 朝いちばんにホームを開いたときのブリーフィング */
    private fun maybeMorningBriefing() {
        val now = java.util.Calendar.getInstance()
        val h = now.get(java.util.Calendar.HOUR_OF_DAY)
        val today = java.text.SimpleDateFormat("yyyyMMdd", Locale.US).format(now.time)
        if (h !in 5..10 || prefs.getString("briefDate", "") == today || !canSpeakProactive()) return
        prefs.edit().putString("briefDate", today).apply()
        val s = hud.stats
        val ev = events(0).filter { !it.third && it.first > System.currentTimeMillis() }
        val f = java.text.SimpleDateFormat("H時mm分", Locale.JAPAN)
        val sb = StringBuilder("おはようございます、${callName()}。")
        if (s.temp != null) sb.append("現在の${placeName.split(" ").last()}は${s.weather}、気温${s.temp!!.roundToIntSafe()}度です。")
        s.forecast.firstOrNull()?.let { sb.append("今日は${it.substringAfter("今日").trim().replace("/", "から")}の見込みです。") }
        if ((rainProb.take(12).maxOrNull() ?: 0) >= 50 && !s.weather.contains("雨")) sb.append("午後にかけて雨の可能性がありますので、傘をお持ちください。")
        when {
            ev.isEmpty() -> sb.append("本日の予定は入っておりません。")
            else -> sb.append("本日の予定は${ev.size}件、最初は${f.format(java.util.Date(ev[0].first))}から${ev[0].second}です。")
        }
        if (recentNotifs.isNotEmpty()) sb.append("未確認の通知が${recentNotifs.size}件あります。")
        val openTasks = hud.tasks.filter { !it.done }
        if (openTasks.isNotEmpty()) {
            val urgent = openTasks.count { it.tier == 1 }
            sb.append("対応事項は${openTasks.size}件" + (if (urgent > 0) "、うち急ぎが${urgent}件" else "") + "です。")
        }
        if (s.battery in 1..40 && !s.charging) sb.append("なお、電池が${s.battery}%ですので、お出かけ前に充電をおすすめします。")
        sb.append("良い一日を。")
        announce(sb.toString())
    }

    private fun Float.roundToIntSafe() = Math.round(this)

    /** アシスタントのパネルを出して読み上げ、終わったら閉じる */
    private fun announce(text: String) {
        if (!canSpeakProactive()) return
        closeDrawer()
        assistant.title = aiTag()
        assistant.open()
        assistant.heard = ""
        assistant.state = AssistantOverlay.State.SPEAKING
        assistant.reply = text
        speakOut(text, "announce")
    }

    private fun checkRainSoon() {
        val key = "rain:" + java.text.SimpleDateFormat("yyyyMMddHH", Locale.US).format(java.util.Date()).dropLast(1)
        if (hud.stats.weather.contains("雨") || key in announced) return
        val soon = rainProb.take(3).maxOrNull() ?: 0
        if (soon >= 60 && canSpeakProactive()) { announced += key; announce("${callName()}、まもなく雨が降り出しそうです。降水確率は${soon}%。傘をお忘れなく。") }
    }

    /** 毎分：予定10分前・電池低下 */
    private fun proactiveTick() {
        val nowMs = System.currentTimeMillis()
        for ((t, title, allDay) in events(0)) {
            if (allDay) continue
            val mins = (t - nowMs) / 60000
            val key = "ev:$t:$title"
            if (mins in 9..10 && key !in announced && canSpeakProactive()) {
                announced += key; announce("${callName()}、10分後に「$title」のご予定です。"); return
            }
        }
        val s = hud.stats
        if (!s.charging && s.battery in 1..20 && lastBattWarn > 20 && canSpeakProactive()) {
            lastBattWarn = s.battery
            announce("電池残量が${s.battery}%になりました。そろそろ充電をおすすめします。")
        } else if (s.charging || s.battery > 25) lastBattWarn = 100
    }

    // ---------- Claude assistant ----------
    private fun apiKey() = prefs.getString("apiKey", "") ?: ""

    override fun onCoreLongPress() {
        AlertDialog.Builder(this).setTitle("HUD 設定")
            .setItems(arrayOf("Claude APIキーを設定", "呼び名を変更（いま：${callName()}）",
                if (useEleven()) "声を選ぶ（ElevenLabs：${prefs.getString("elVoiceName", "")}）" else "声を選ぶ（スマホの声）", "声の高さ・速さ（スマホの声）",
                "声の加工：${arrayOf("ナチュラル", "AIボイス", "AIボイス強め")[voiceStyle()]}", "読み上げエンジンを切り替え",
                "会話をリセット", "アラーム一覧を開く", "ホームアプリを切り替え",
                "画面の常時点灯：${arrayOf("常に", "充電中のみ", "OFF")[prefs.getInt("screenOn", 0)]}",
                "アシスタントの名前（いま：${aiName()}）",
                "呼びかけ起動：${arrayOf("開いて10秒", "10秒＋充電・運転中", "OFF")[prefs.getInt("wakeMode2", 0)]}",
                "ドライブモードの車を設定", "ドライブモードを試す",
                "声のサービス：${if (useEleven()) "ElevenLabs" else "スマホ"}",
                "顔認識：${if (prefs.getBoolean("faceOn", true)) "ON" else "OFF"}", "${aiName()}が覚えていること", "スキャンモード",
                "手のジェスチャー：${arrayOf("充電中・ワークショップ時", "常に", "OFF")[prefs.getInt("gestureMode", 0)]}", "外部ディスプレイ表示：${if (prefs.getBoolean("extOn", true)) "ON" else "OFF"}", "パネルの並びを元に戻す", "通知の演出をテスト", "¥ PAY の決済アプリ", "よく使うアプリをスマホ全体の使用時間で判定",
                "PiP互換モード：${if (pipSafe()) "ON" else "OFF"}", "音楽リングを実際の音に連動：${if (prefs.getBoolean("realSpectrum", false)) "ON" else "OFF"}",
                "タスク（追加・同期・合言葉）", "ジャービスのデザイン：${HudView.CORE_STYLES[prefs.getInt("coreStyle", 0).coerceIn(0, HudView.CORE_STYLES.size - 1)]}",
                "ホームのデザイン：${if (cockpitOn()) "コックピット" else "HUD"}")) { _, w ->
                when (w) {
                    28 -> AlertDialog.Builder(this).setTitle("ホームのデザイン")
                        .setSingleChoiceItems(arrayOf("HUD", "コックピット"), if (cockpitOn()) 1 else 0) { d, which ->
                            d.dismiss(); setCockpit(which == 1)
                        }.show()
                    27 -> AlertDialog.Builder(this).setTitle("ジャービスのデザイン")
                        .setSingleChoiceItems(HudView.CORE_STYLES, prefs.getInt("coreStyle", 0)) { d, which ->
                            prefs.edit().putInt("coreStyle", which).apply(); hud.coreStyle = which
                            extHud?.hud?.coreStyle = which
                            SoundFx.play(SoundFx.Fx.DONE); d.dismiss()
                        }.show()
                    26 -> tasksMenu()
                    0 -> askApiKey(); 1 -> askName(); 2 -> if (useEleven()) pickElevenVoice() else pickVoice(); 3 -> tuneVoice()
                    4 -> AlertDialog.Builder(this).setTitle("声の加工")
                        .setSingleChoiceItems(arrayOf("ナチュラル（加工なし）", "AIボイス（低音＋金属的な響き＋残響）", "AIボイス・強め"), voiceStyle()) { d, which ->
                            prefs.edit().putInt("voiceStyle", which).apply(); d.dismiss(); speakOut(sample(), "preview")
                        }.show()
                    5 -> pickEngine()
                    6 -> { agent.reset(); toast("会話をリセットしました") }
                    7 -> safeStart(Intent(AlarmClock.ACTION_SHOW_ALARMS)); 8 -> onHomeSettings()
                    9 -> AlertDialog.Builder(this).setTitle("ホーム表示中の画面")
                        .setSingleChoiceItems(arrayOf("常に点灯（触らないと待機モードで暗くなります）", "充電中のみ常に点灯", "通常どおり自動で消灯"), prefs.getInt("screenOn", 0)) { d, which ->
                            prefs.edit().putInt("screenOn", which).apply(); applyKeepScreen(); d.dismiss()
                        }.show()
                    10 -> askAiName()
                    11 -> AlertDialog.Builder(this).setTitle("「${aiName()}」の呼びかけで起動")
                        .setSingleChoiceItems(arrayOf("ホームを開いてから10秒間だけ", "10秒間＋充電中・ドライブ中は常に", "OFF（ダブルタップだけ）"), prefs.getInt("wakeMode2", 0)) { d, which ->
                            prefs.edit().putInt("wakeMode2", which).apply(); updateTalkHint(); stopWake(); startWake(500); d.dismiss()
                        }.show()
                    12 -> pickCar()
                    13 -> { driveDismissed = false; enterDrive("TEST") }
                    15 -> { val v = !prefs.getBoolean("faceOn", true); prefs.edit().putBoolean("faceOn", v).apply()
                            startFace(); toast(if (v) "顔認識をONにしました" else "顔認識をOFFにしました") }
                    16 -> showMemories()
                    17 -> openScan(null)
                    18 -> AlertDialog.Builder(this).setTitle("手のジェスチャー")
                        .setSingleChoiceItems(arrayOf("充電中・ワークショップモードのときだけ（おすすめ）", "常に使う（電池を使います）", "OFF"), prefs.getInt("gestureMode", 0)) { d, which ->
                            prefs.edit().putInt("gestureMode", which).apply(); d.dismiss(); startFace()
                        }.show()
                    19 -> { val v = !prefs.getBoolean("extOn", true); prefs.edit().putBoolean("extOn", v).apply(); updateExternal() }
                    20 -> { prefs.edit().remove("order:wide").remove("order:narrow").remove("order:ws").apply(); recreate() }
                    21 -> handler.postDelayed({ testNotification() }, 800)
                    22 -> pickPayApp()
                    23 -> { toast("一覧から「HUD Launcher」を選んで許可してください"); safeStart(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
                    24 -> { val v = !pipSafe(); prefs.edit().putBoolean("pipSafe", v).apply()
                            toast(if (v) "PiP互換モードON：カメラ・マイク・3D描画を止めました" else "PiP互換モードOFF"); recreate() }
                    25 -> { val v = !prefs.getBoolean("realSpectrum", false); prefs.edit().putBoolean("realSpectrum", v).apply()
                            if (v) startVisualizer() else stopVisualizer() }
                    14 -> AlertDialog.Builder(this).setTitle("声のサービス")
                        .setItems(arrayOf("ElevenLabs（高品質・要APIキー）", "スマホの読み上げ（無料・オフラインでも可）")) { _, which ->
                            if (which == 0) setupEleven() else { prefs.edit().putString("ttsProvider", "device").apply(); toast("スマホの声に戻しました") }
                        }.show()
                }
            }.show()
    }

    private fun callName() = prefs.getString("callName", "Yudaiさん") ?: "Yudaiさん"

    private fun askName() {
        val et = EditText(this).apply { setText(callName()); setSingleLine() }
        AlertDialog.Builder(this).setTitle("呼び名").setView(et)
            .setPositiveButton("保存") { _, _ -> prefs.edit().putString("callName", et.text.toString().trim()).apply() }
            .setNegativeButton("キャンセル", null).show()
    }

    private fun askApiKey() {
        val et = EditText(this).apply {
            hint = "sk-ant-..."; setSingleLine()
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            setText(apiKey())
        }
        AlertDialog.Builder(this).setTitle("Claude APIキー")
            .setMessage("console.anthropic.com で発行したAPIキーを貼り付けてください。キーはこの端末の中にだけ保存されます。")
            .setView(et)
            .setPositiveButton("保存") { _, _ -> prefs.edit().putString("apiKey", et.text.toString().trim()).apply(); agent.reset(); toast("保存しました。コアをタップして話しかけてください") }
            .setNeutralButton("発行ページを開く") { _, _ -> safeStart(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://console.anthropic.com/settings/keys"))) }
            .setNegativeButton("キャンセル", null).show()
    }

    private fun startAssistant(initial: String? = null) {
        if (apiKey().isEmpty()) { toast("先にClaudeのAPIキーを設定してください"); askApiKey(); return }
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), REQ_MIC); return
        }
        stopWake()
        closeDrawer()
        hud.wake()
        assistant.title = aiTag()
        assistant.open()
        if (!initial.isNullOrBlank()) { assistant.heard = initial; think(initial) } else listen()
    }

    // ---------- assistant name & wake word ----------
    private fun aiName(): String {
        val n = prefs.getString("aiName", null)
        return if (n == null || n == "アトラス") "ジャービス" else n   // 既定はジャービス
    }
    private fun aiTag(): String { val n = aiName(); return when (n) { "ジャービス", "ジャーヴィス" -> "JARVIS"; "アトラス" -> "ATLAS"; else -> if (n.all { it.code < 128 }) n.uppercase() else n } }

    private fun kataToHira(s: String) = s.map { if (it in 'ァ'..'ヶ') (it.code - 0x60).toChar() else it }.joinToString("")
    private fun wakeWords(): List<String> {
        val n = aiName().lowercase()
        val list = mutableListOf(n, kataToHira(n), aiTag().lowercase())
        if (n == "アトラス") list += listOf("あとらす", "atlas", "アトラス")
        if (n == "ジャービス" || n == "ジャーヴィス") list += listOf("ジャービス", "ジャーヴィス", "じゃーびす", "ジャビス", "じゃびす", "jarvis", "ジャーベス", "ジャービズ")
        return list.distinct().filter { it.length >= 2 }
    }

    private var wakeRec: android.speech.SpeechRecognizer? = null
    private var wakeDeadline = 0L
    private val WAKE_WINDOW_MS = 10_000L
    private var wakeActive = false
    private var resumed = false

    /** マナーモード（バイブ・サイレント）中か */
    private fun silentMode(): Boolean =
        (getSystemService(AUDIO_SERVICE) as AudioManager).ringerMode != AudioManager.RINGER_MODE_NORMAL

    /** 動画や音楽を再生中か（ピクチャーインピクチャーの動画も含む） */
    private fun mediaPlaying(): Boolean {
        val am = getSystemService(AUDIO_SERVICE) as AudioManager
        return am.isMusicActive || controller?.playbackState?.state == android.media.session.PlaybackState.STATE_PLAYING
    }

    private fun wakeAllowed(): Boolean {
        if (pipSafe()) return false
        if (silentMode() && !drive.isShowing) return false
        // 動画・音楽の再生中はマイクを使わない（マイクを開くと動画アプリが一時停止したりPiPが閉じたりするため）
        if (mediaPlaying() && !drive.isShowing) return false
        val mode = prefs.getInt("wakeMode2", 0)
        val always = mode == 1 && (hud.stats.charging || drive.isShowing)
        return resumed && mode != 2 && (System.currentTimeMillis() < wakeDeadline || always) &&
            checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED &&
            !assistant.isShowing && !alert.listening && fxPlayer == null && apiKey().isNotEmpty()
    }

    private fun updateTalkHint() {
        val m = prefs.getInt("wakeMode2", 0)
        val left = ((wakeDeadline - System.currentTimeMillis()) / 1000).toInt()
        val always = m == 1 && (hud.stats.charging || drive.isShowing)
        hud.talkHint = when {
            apiKey().isEmpty() || m == 2 || (silentMode() && !drive.isShowing) -> "DOUBLE TAP TO TALK"
            always -> "SAY \"${aiTag()}\"  /  DOUBLE TAP"
            left >= 0 && wakeActive -> "SAY \"${aiTag()}\""
            else -> "DOUBLE TAP TO TALK"
        }
    }

    private fun startWake(delay: Long = 300) {
        handler.removeCallbacks(wakeRunner)
        handler.postDelayed(wakeRunner, delay)
    }

    private val wakeRunner = Runnable {
        if (!wakeAllowed()) { wakeActive = false; return@Runnable }
        if (!android.speech.SpeechRecognizer.isRecognitionAvailable(this)) return@Runnable
        try {
            if (wakeRec == null) {
                wakeRec = if (Build.VERSION.SDK_INT >= 33 && android.speech.SpeechRecognizer.isOnDeviceRecognitionAvailable(this))
                    android.speech.SpeechRecognizer.createOnDeviceSpeechRecognizer(this)
                else android.speech.SpeechRecognizer.createSpeechRecognizer(this)
            }
            val r = wakeRec!!
            wakeActive = true
            r.setRecognitionListener(object : android.speech.RecognitionListener {
                override fun onReadyForSpeech(p: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rms: Float) {}
                override fun onBufferReceived(b: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onEvent(t: Int, b: Bundle?) {}
                override fun onPartialResults(b: Bundle?) { check(b, false) }
                override fun onResults(b: Bundle?) { if (!check(b, true)) startWake(150) }
                override fun onError(error: Int) {
                    val busy = error == android.speech.SpeechRecognizer.ERROR_RECOGNIZER_BUSY || error == android.speech.SpeechRecognizer.ERROR_CLIENT
                    if (busy) { wakeRec?.destroy(); wakeRec = null }
                    startWake(if (busy) 1500 else 250)
                }
                private fun check(b: Bundle?, final: Boolean): Boolean {
                    val text = b?.getStringArrayList(android.speech.SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull() ?: return false
                    val low = text.lowercase()
                    val w = wakeWords().firstOrNull { low.contains(it) } ?: return false
                    if (!final) return false.also { } // 呼びかけの続き（命令）まで聞き切ってから動く
                    val rest = text.substring((low.indexOf(w) + w.length).coerceAtMost(text.length)).trim(' ', '、', '。', ',', '!', '！', '?', '？')
                    stopWake()
                    SoundFx.play(SoundFx.Fx.LISTEN)
                    startAssistant(if (rest.length >= 2) rest else null)
                    return true
                }
            })
            muteBeeps(true)
        r.startListening(Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, "ja-JP")
                .putExtra(android.speech.RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                .putExtra(android.speech.RecognizerIntent.EXTRA_PREFER_OFFLINE, true))
        } catch (e: Exception) { wakeRec = null; startWake(3000) }
    }

    private fun stopWake() {
        handler.removeCallbacks(wakeRunner)
        try { wakeRec?.cancel() } catch (e: Exception) { }
        if (wakeActive && !sessionActive && !alert.listening) unmuteLater()
        wakeActive = false
    }

    private fun askAiName() {
        val et = EditText(this).apply { setText(aiName()); setSingleLine() }
        AlertDialog.Builder(this).setTitle("アシスタントの名前（呼びかけの言葉）")
            .setMessage("3〜4音のはっきりした名前が聞き取りやすいです")
            .setView(et)
            .setPositiveButton("保存") { _, _ ->
                val n = et.text.toString().trim(); if (n.isNotEmpty()) prefs.edit().putString("aiName", n).apply()
                agent.reset(); updateTalkHint(); toast("「${aiName()}」と呼びかけてください")
            }.setNegativeButton("キャンセル", null).show()
    }

    // ---------- drive mode ----------
    private var driveDismissed = false
    private var speedListener: android.location.LocationListener? = null
    private val REQ_BT = 53
    private val REQ_CAM = 55
    private val REQ_FINE = 54

    private fun btGranted() = Build.VERSION.SDK_INT < 31 ||
        checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) == android.content.pm.PackageManager.PERMISSION_GRANTED

    @Suppress("MissingPermission")
    private fun isCar(d: android.bluetooth.BluetoothDevice?): Boolean {
        d ?: return false
        if (!btGranted()) return false
        val saved = prefs.getString("carAddr", null)
        if (saved != null) return d.address == saved
        val cls = d.bluetoothClass?.deviceClass
        val name = (d.name ?: "").lowercase()
        return cls == android.bluetooth.BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO ||
            cls == android.bluetooth.BluetoothClass.Device.AUDIO_VIDEO_HANDSFREE ||
            name.contains("tesla") || name.contains("model ") || name.contains("car")
    }

    private val btReceiver = object : android.content.BroadcastReceiver() {
        @Suppress("MissingPermission")
        override fun onReceive(ctx: Context, i: Intent) {
            val d: android.bluetooth.BluetoothDevice? = if (Build.VERSION.SDK_INT >= 33)
                i.getParcelableExtra(android.bluetooth.BluetoothDevice.EXTRA_DEVICE, android.bluetooth.BluetoothDevice::class.java)
            else @Suppress("DEPRECATION") i.getParcelableExtra(android.bluetooth.BluetoothDevice.EXTRA_DEVICE)
            if (!isCar(d)) return
            when (i.action) {
                android.bluetooth.BluetoothDevice.ACTION_ACL_CONNECTED -> {
                    if (prefs.getString("carAddr", null) == null && d != null) prefs.edit().putString("carAddr", d.address).apply()
                    driveDismissed = false; enterDrive(d?.name ?: "")
                }
                android.bluetooth.BluetoothDevice.ACTION_ACL_DISCONNECTED -> { driveDismissed = false; exitDrive() }
            }
        }
    }

    @Suppress("MissingPermission")
    private fun checkCarConnected() {
        if (!btGranted() || driveDismissed) return
        val ad = (getSystemService(BLUETOOTH_SERVICE) as android.bluetooth.BluetoothManager).adapter ?: return
        for (profile in listOf(android.bluetooth.BluetoothProfile.HEADSET, android.bluetooth.BluetoothProfile.A2DP)) {
            try {
                ad.getProfileProxy(this, object : android.bluetooth.BluetoothProfile.ServiceListener {
                    override fun onServiceConnected(p: Int, proxy: android.bluetooth.BluetoothProfile) {
                        val car = proxy.connectedDevices.firstOrNull { isCar(it) }
                        if (car != null && !drive.isShowing && !driveDismissed) enterDrive(car.name ?: "")
                        ad.closeProfileProxy(p, proxy)
                    }
                    override fun onServiceDisconnected(p: Int) {}
                }, profile)
            } catch (e: Exception) { }
        }
    }

    private fun enterDrive(name: String) {
        if (drive.isShowing) return
        closeDrawer()
        drive.carName = name; drive.assistantName = aiName()
        drive.stats = hud.stats; drive.media = hud.media
        drive.open()
        moduleFrame.visibility = View.INVISIBLE
        startSpeed()
        if (ttsReady) speakOut("ドライブモードに切り替えました。安全運転でどうぞ。", "drive")
    }

    private fun exitDrive() {
        if (!drive.isShowing) return
        drive.close(); stopSpeed()
        moduleFrame.visibility = View.VISIBLE
    }

    @Suppress("MissingPermission")
    private fun startSpeed() {
        if (checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            if (!prefs.getBoolean("askedFine", false)) { prefs.edit().putBoolean("askedFine", true).apply(); requestPermissions(arrayOf(android.Manifest.permission.ACCESS_FINE_LOCATION), REQ_FINE) }
            return
        }
        val lm = getSystemService(LOCATION_SERVICE) as android.location.LocationManager
        val l = android.location.LocationListener { loc -> drive.speedKmh = if (loc.hasSpeed()) loc.speed * 3.6f else -1f }
        speedListener = l
        try { lm.requestLocationUpdates(android.location.LocationManager.GPS_PROVIDER, 1000L, 0f, l, mainLooper) } catch (e: Exception) { }
    }

    private fun stopSpeed() {
        speedListener?.let { (getSystemService(LOCATION_SERVICE) as android.location.LocationManager).removeUpdates(it) }
        speedListener = null; drive.speedKmh = -1f
    }

    override fun onDriveAction(action: String) {
        when (action) {
            "exit" -> { driveDismissed = true; exitDrive() }
            "talk" -> startAssistant()
            "nav" -> safeStart(packageManager.getLaunchIntentForPackage("com.google.android.apps.maps") ?: Intent(Intent.ACTION_VIEW, android.net.Uri.parse("geo:0,0?q=")))
            "phone" -> safeStart(Intent(Intent.ACTION_DIAL))
            "music" -> {
                val c = controller
                if (c != null) onMediaAction("open")
                else safeStart(Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MUSIC))
            }
            "prev", "toggle", "next" -> onMediaAction(action)
        }
    }

    @Suppress("MissingPermission")
    private fun pickCar() {
        if (!btGranted()) { requestPermissions(arrayOf(android.Manifest.permission.BLUETOOTH_CONNECT), REQ_BT); return }
        val ad = (getSystemService(BLUETOOTH_SERVICE) as android.bluetooth.BluetoothManager).adapter
        val devs = ad?.bondedDevices?.toList() ?: emptyList()
        if (devs.isEmpty()) { toast("ペアリング済みの機器がありません"); return }
        val names = (listOf("自動（車載機器を自動判定）") + devs.map { it.name ?: it.address }).toTypedArray()
        AlertDialog.Builder(this).setTitle("ドライブモードを起動する車")
            .setItems(names) { _, w ->
                if (w == 0) prefs.edit().remove("carAddr").apply() else prefs.edit().putString("carAddr", devs[w - 1].address).apply()
                toast("設定しました")
            }.show()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_CALW) { TaskCal.flush(this); return }
        if (requestCode == REQ_LOC) { lastWeather = 0; fetchWeather(); checkCarConnected(); startVisualizer(); startWake(800); return }
        if (requestCode == REQ_CAM) { if (grantResults.firstOrNull() == android.content.pm.PackageManager.PERMISSION_GRANTED) openScan(scanQuestion); return }
        if (requestCode == REQ_BT) { if (btGranted()) { checkCarConnected(); pickCar() }; return }
        if (requestCode == REQ_FINE) { if (drive.isShowing) startSpeed(); return }
        if (requestCode == REQ_MIC) {
            if (grantResults.firstOrNull() == android.content.pm.PackageManager.PERMISSION_GRANTED) startAssistant()
            else AlertDialog.Builder(this).setTitle("マイクが許可されていません")
                .setMessage("話しかけるには、設定でマイクを許可してください。")
                .setPositiveButton("設定を開く") { _, _ -> safeStart(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:$packageName"))) }
                .setNegativeButton("閉じる", null).show()
        }
    }

    // ---------- conversation session (「アトラス」で開始 →「終了」で閉じる) ----------
    private var sessionActive = false
    private var lastVoiceAt = 0L
    private var recErrors = 0
    private var onDeviceOk = true
    private val SESSION_SILENCE_MS = 180_000L
    private val END_WORDS = listOf("終了", "しゅうりょう", "おわり", "終わり", "バイバイ", "ばいばい", "おやすみ", "閉じて", "とじて", "もういいよ", "以上")

    private fun makeRecognizer(): android.speech.SpeechRecognizer =
        if (onDeviceOk && Build.VERSION.SDK_INT >= 33 && android.speech.SpeechRecognizer.isOnDeviceRecognitionAvailable(this))
            android.speech.SpeechRecognizer.createOnDeviceSpeechRecognizer(this)
        else android.speech.SpeechRecognizer.createSpeechRecognizer(this)

    private fun isEnd(text: String): Boolean {
        val t = text.replace(" ", "").replace("、", "").replace("。", "")
        return END_WORDS.any { t == it || t.endsWith(it) && t.length <= it.length + 6 }
    }

    private fun endSession(farewell: Boolean) {
        unmuteLater()
        sessionActive = false
        recognizer?.cancel()
        if (farewell && (ttsReady || useEleven())) {
            val bye = listOf("承知しました。いつでもどうぞ。", "では、待機に戻ります。", "お役に立てたなら何よりです。", "了解です。また後ほど。", "かしこまりました。").random()
            assistant.state = AssistantOverlay.State.SPEAKING; assistant.reply = bye
            speakOut(bye, "bye")
        } else { assistant.close(); startWake(600) }
    }

    private fun listen(auto: Boolean = false) {
        stopSpeech()
        if (!android.speech.SpeechRecognizer.isRecognitionAvailable(this)) {
            assistant.state = AssistantOverlay.State.ERROR; assistant.reply = "この端末では音声認識が使えないようです"; return
        }
        if (!auto) { sessionActive = true; lastVoiceAt = System.currentTimeMillis(); recErrors = 0; SoundFx.play(SoundFx.Fx.LISTEN) }
        val r = recognizer ?: makeRecognizer().also { recognizer = it }
        assistant.level = 0f
        assistant.state = AssistantOverlay.State.LISTENING
        r.setRecognitionListener(object : android.speech.RecognitionListener {
            override fun onReadyForSpeech(p: Bundle?) {}
            override fun onBeginningOfSpeech() { lastVoiceAt = System.currentTimeMillis() }
            override fun onRmsChanged(rms: Float) { assistant.level = ((rms + 2f) / 12f).coerceIn(0f, 1f); hud.voiceLevel = assistant.level }
            override fun onBufferReceived(b: ByteArray?) {}
            override fun onEndOfSpeech() { assistant.level = 0f }
            override fun onError(error: Int) {
                assistant.level = 0f
                if (!assistant.isShowing || !sessionActive) return
                val quiet = error == android.speech.SpeechRecognizer.ERROR_NO_MATCH || error == android.speech.SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                if (quiet) {
                    // 無音なら表示はそのまま、静かに聞き取りを続ける
                    if (System.currentTimeMillis() - lastVoiceAt > SESSION_SILENCE_MS) { endSession(false); return }
                    handler.postDelayed({ if (sessionActive && assistant.isShowing) listen(auto = true) }, 120)
                    return
                }
                if (error == 12 || error == 13) onDeviceOk = false  // 端末内認識が日本語非対応 → 通常の認識に切替
                recognizer?.destroy(); recognizer = null
                recErrors++
                if (recErrors > 5) { assistant.state = AssistantOverlay.State.ERROR; assistant.reply = "音声認識がうまく動きません（$error）。マイクをタップして再開できます。"; sessionActive = false; return }
                handler.postDelayed({ if (sessionActive && assistant.isShowing) listen(auto = true) }, 700)
            }
            override fun onResults(b: Bundle?) {
                if (!assistant.isShowing) return
                var text = b?.getStringArrayList(android.speech.SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()
                if (text.isEmpty()) { handler.postDelayed({ if (sessionActive) listen(auto = true) }, 120); return }
                recErrors = 0; lastVoiceAt = System.currentTimeMillis()
                // 先頭の呼びかけ（アトラス、）は取り除く
                wakeWords().firstOrNull { text.lowercase().startsWith(it) }?.let { w -> text = text.substring(w.length).trim(' ', '、', '。', ',') }
                if (text.isEmpty()) { SoundFx.play(SoundFx.Fx.TAP); listen(auto = true); return }
                assistant.heard = text
                if (isEnd(text)) { endSession(true); return }
                think(text)
            }
            override fun onPartialResults(b: Bundle?) {
                b?.getStringArrayList(android.speech.SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let { if (it.isNotBlank()) { assistant.heard = it; lastVoiceAt = System.currentTimeMillis() } }
            }
            override fun onEvent(t: Int, b: Bundle?) {}
        })
        try {
            muteBeeps(true)
        r.startListening(Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, "ja-JP")
                .putExtra(android.speech.RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                .putExtra(android.speech.RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 850L)
                .putExtra(android.speech.RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 650L))
        } catch (e: Exception) { recognizer = null; handler.postDelayed({ if (sessionActive) listen(auto = true) }, 700) }
    }

    private fun playBeep() {
        try { android.media.ToneGenerator(android.media.AudioManager.STREAM_MUSIC, 35).startTone(android.media.ToneGenerator.TONE_PROP_BEEP, 90) } catch (e: Exception) { }
    }

    private fun systemPrompt(): String {
        val s = hud.stats
        val now = java.text.SimpleDateFormat("yyyy年M月d日(E) H:mm", Locale.JAPAN).format(java.util.Date())
        val m = hud.media
        val media = if (m == null) "なし" else "${m.title} / ${m.artist}（${if (m.playing) "再生中" else "一時停止"}）"
        val notifs = recentNotifs.mapIndexed { i, n -> "${i + 1}. ${n.appLabel}：${n.title}「${n.text.take(40)}」${if (n.reply != null) "［返信可］" else ""}" }.joinToString("\n").ifEmpty { "なし" }
        val appNames = apps.joinToString("、") { it.label }
        return """あなたは${callName()}のスマートフォン（Galaxy Z Fold7）のホーム画面に組み込まれたAIアシスタント「${aiName()}」です（中身はAnthropicのClaude）。名前を聞かれたら${aiName()}と名乗ってください。
${if (drive.isShowing) "現在${callName()}は運転中です。返答はとくに短く、画面を見なくて済む内容にし、運転の妨げになる操作は勧めないでください。" else ""}
あなたの人格：映画のジャービスのような、落ち着いた有能な相棒。丁寧語だが堅すぎず、短く要点を言い、ときどき乾いたユーモアや軽い皮肉をひとことだけ混ぜる（毎回ではない）。相手は「${callName()}」と呼ぶが、毎回呼びかける必要はない。
【話し方のルール】
・これは音声の会話です。人と話すように、話し言葉で返す。ふだんは1〜2文、長くても3文まで。
・決まった言い出しを繰り返さない。「かしこまりました」「承知しました」で始めるのは、頼まれた操作をするときにたまにだけ。質問には答えから言う。
・直前のやりとりを踏まえて返す。前の話の続きなら、それとわかる自然な受け方をする。
・聞き返しが必要なときは、短く一つだけ聞く。説明口調・前置き・要約・「何かあればお申し付けください」のような締めの決まり文句は言わない。
・一歩先の提案は、本当に役立つときだけひとこと（例：雨予報なら傘、電池が少なければ充電）。
・記号・箇条書き・絵文字・URLは使わない。読み上げで不自然になる括弧やカタカナ英語の多用も避ける。
・相手が「ありがとう、もういいよ」「大丈夫」「またね」など会話を終えたそうなら、ひとことだけ返してから end_conversation を使う。
通知への返信は、必ず先に「〇〇さんに『…』と返信します。よろしいですか？」と確認し、了承されてからreply_notificationを使うこと。
端末の操作が必要なときはツールを使い、実行後は結果をひとことで伝えてください。わからないことや最新情報は推測で断言せず、必要ならweb_searchを使ってください。
テスラ車の直接操作はできません。頼まれたら、ホームのMODULE欄のテスラウィジェットかテスラアプリを案内してください。

【現在の状況】
日時：$now
バッテリー：${s.battery}%（${if (s.charging) "充電中" else "放電中"}）、端末温度 ${s.battTemp}℃
天気（${placeName}）：${s.weather}、気温 ${s.temp ?: "不明"}℃、湿度 ${s.humidity}%、風速 ${s.wind}m/s
予報：${s.forecast.joinToString("／")}
今日の予定：${eventsText(0)}
再生中：$media
最近の通知：
$notifs
タスク（未完了）：${hud.tasks.filter { !it.done }.take(12).joinToString("／") { (when (it.tier) { 1 -> "［急ぎ］"; 2 -> "［今日］"; 3 -> "［今週］"; 4 -> "［来週］"; else -> "" }) + it.text }.ifEmpty { "なし" }}
インストール済みアプリ：$appNames
【あなたが覚えていること】
${memories().ifEmpty { listOf("（まだなし）") }.joinToString("\n") { "・$it" }}
相手が好み・習慣・家族や仕事のこと・覚えてほしいことを話したら、rememberで短く覚えておくこと（機密情報は除く）。覚えたことは会話に自然に活かすこと。"""
    }

    private fun think(text: String) {
        assistant.state = AssistantOverlay.State.THINKING
        hud.thinking = true
        agent.apiKey = apiKey()
        val sys = systemPrompt()
        endAfterReply = false
        val canSpeak = ttsReady || useEleven()
        val gen = replyBegin()
        val shown = StringBuilder()
        thread {
            val out = try {
                agent.askStream(text, sys, ClaudeAgent.tools(), { name, input -> runTool(name, input) }) { sentence ->
                    if (gen != replyGen) return@askStream
                    if (canSpeak) replySentence(sentence)
                    runOnUiThread {
                        if (gen != replyGen || !assistant.isShowing) return@runOnUiThread
                        hud.thinking = false
                        shown.append(sentence)
                        assistant.state = AssistantOverlay.State.SPEAKING; assistant.reply = shown.toString()
                    }
                }
            } catch (e: ClaudeAgent.ApiError) { "ERR:" + e.message }
            runOnUiThread {
                hud.thinking = false
                if (gen != replyGen || !assistant.isShowing) return@runOnUiThread
                if (out.startsWith("ERR:")) {
                    stopReply()
                    SoundFx.play(SoundFx.Fx.ERROR)
                    assistant.state = AssistantOverlay.State.ERROR; assistant.reply = out.removePrefix("ERR:")
                    if (sessionActive) handler.postDelayed({ if (sessionActive && assistant.isShowing) listen(auto = true) }, 2500)
                } else {
                    assistant.state = AssistantOverlay.State.SPEAKING; assistant.reply = out
                    if (canSpeak) { replyDone = true; checkReplyEnd(gen) }
                    else handler.postDelayed({ onReplyFinished() }, 1500)
                }
            }
        }
    }

    // ---------- 返事の読み上げ：届いた文から順に音声にして、途切れずに流す ----------
    private val replyQueue = java.util.concurrent.LinkedBlockingQueue<String>()
    private val readyAudio = java.util.ArrayDeque<java.io.File>()
    private val replyPending = java.util.concurrent.atomic.AtomicInteger(0)
    private val segLatches = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.CountDownLatch>()
    @Volatile private var replyGen = 0
    private var replyDone = false
    private var replyPlayer: android.media.MediaPlayer? = null
    private var endAfterReply = false
    private val bargeIn = BargeIn {
        // 話している途中で話しかけられたら、すぐ止めて聞き取りへ
        runOnUiThread {
            if (!assistant.isShowing || !sessionActive) return@runOnUiThread
            stopSpeech()
            listen(auto = true)
        }
    }

    /** 新しい返事を始める。番号を返す（古い返事の残りが混ざらないように使う） */
    private fun replyBegin(): Int {
        stopSpeech(); stopWake()
        handler.removeCallbacks(unmuteRunner); muteBeeps(false)   // 聞き取り中に消した音を戻してから話す
        val gen = ++replyGen
        replyQueue.clear(); readyAudio.clear(); replyPending.set(0); replyDone = false
        thread(name = "reply-voice") {
            var n = 0
            while (gen == replyGen) {
                val text = replyQueue.poll(200, java.util.concurrent.TimeUnit.MILLISECONDS) ?: continue
                val f = try { renderSegment(text, gen, n++) } catch (e: Exception) { null }
                runOnUiThread {
                    if (gen != replyGen) return@runOnUiThread
                    if (f != null) { readyAudio.add(f); playNextReply(gen) } else { replyPending.decrementAndGet(); checkReplyEnd(gen) }
                }
            }
        }
        return gen
    }

    private fun replySentence(s: String) {
        val clean = s.replace(Regex("[*#`_~>|「」『』（）()\\[\\]]"), "").trim()
        if (clean.isEmpty() || clean.all { !it.isLetterOrDigit() }) return
        replyPending.incrementAndGet()
        replyQueue.add(clean)
    }

    /** 1文を音声ファイルにする（バックグラウンドで呼ぶ） */
    private fun renderSegment(text: String, gen: Int, n: Int): java.io.File? {
        if (useEleven()) {
            val f = java.io.File(cacheDir, "seg_${gen % 4}_$n.mp3")
            if (elevenTts(text, f)) return f
        }
        val t = tts ?: return null
        if (!ttsReady) return null
        val raw = java.io.File(cacheDir, "seg_${gen % 4}_$n.wav")
        val id = "seg:$gen:$n"
        val latch = java.util.concurrent.CountDownLatch(1)
        segLatches[id] = latch
        t.synthesizeToFile(text, null, raw, id)
        if (!latch.await(15, java.util.concurrent.TimeUnit.SECONDS) || gen != replyGen) { segLatches.remove(id); return null }
        if (voiceStyle() > 0) {
            val fx = java.io.File(cacheDir, "seg_${gen % 4}_${n}_fx.wav")
            if (VoiceFx.process(raw, fx, voiceStyle())) return fx
        }
        return raw
    }

    private fun playNextReply(gen: Int) {
        if (gen != replyGen || replyPlayer != null) return
        val f = readyAudio.poll() ?: return
        try {
            if (voiceStyle() > 0 && reverb == null) reverb = android.media.audiofx.PresetReverb(0, 0).apply {
                preset = android.media.audiofx.PresetReverb.PRESET_LARGEROOM; enabled = true
            }
            val mp = android.media.MediaPlayer()
            mp.setAudioAttributes(android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_ASSISTANT)
                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH).build())
            mp.setDataSource(f.path); mp.prepare()
            if (voiceStyle() > 0) reverb?.let { mp.attachAuxEffect(it.id); mp.setAuxEffectSendLevel(if (useEleven()) 0.22f else 0.32f) }
            mp.setOnCompletionListener {
                it.release(); if (replyPlayer === it) replyPlayer = null
                f.delete()
                if (gen != replyGen) return@setOnCompletionListener
                replyPending.decrementAndGet()
                if (readyAudio.isNotEmpty()) playNextReply(gen) else checkReplyEnd(gen)
            }
            replyPlayer = mp
            hud.speaking = true
            mp.start()
            if (sessionActive) bargeIn.start()
        } catch (e: Exception) {
            replyPlayer = null; replyPending.decrementAndGet(); f.delete()
            if (readyAudio.isNotEmpty()) playNextReply(gen) else checkReplyEnd(gen)
        }
    }

    private fun checkReplyEnd(gen: Int) {
        if (gen != replyGen || !replyDone || replyPending.get() > 0 || replyPlayer != null) return
        hud.speaking = false
        bargeIn.stop()
        replyGen++                     // 読み上げの係を終わらせる
        onReplyFinished()
    }

    private fun onReplyFinished() {
        if (endAfterReply) { endAfterReply = false; endSession(false); return }
        onSpoken("assistant")
    }

    private fun stopReply() {
        replyGen++
        bargeIn.stop()
        replyQueue.clear(); readyAudio.clear(); replyPending.set(0)
        replyPlayer?.let { try { it.stop() } catch (e: Exception) { }; it.release() }
        replyPlayer = null
    }

    private fun speakReply(text: String) {
        if (!ttsReady) { assistant.state = AssistantOverlay.State.IDLE; return }
        speakOut(text, "assistant")
    }

    /** Claude が呼ぶ端末操作（バックグラウンドスレッドから呼ばれる） */
    private fun runTool(name: String, input: JSONObject): String {
        fun ui(block: () -> Unit) = runOnUiThread(block)
        return when (name) {
            "end_conversation" -> { endAfterReply = true; "OK。ひとことだけ挨拶して終える" }
            "open_app" -> {
                val q = input.optString("name").lowercase().replace(" ", "")
                val hit = apps.firstOrNull { it.label.lowercase().replace(" ", "") == q }
                    ?: apps.firstOrNull { it.label.lowercase().replace(" ", "").contains(q) }
                    ?: apps.firstOrNull { q.contains(it.label.lowercase().replace(" ", "")) && it.label.length >= 2 }
                if (hit == null) "見つかりませんでした。候補: " + apps.filter { a -> q.take(2).let { a.label.lowercase().contains(it) } }.take(5).joinToString { it.label }
                else {
                    ui {
                        handler.postDelayed({
                            sessionActive = false; recognizer?.cancel(); assistant.close()
                            val r = android.graphics.Rect(hud.width / 2 - 100, hud.height / 2 - 100, hud.width / 2 + 100, hud.height / 2 + 100)
                            hud.flashLaunch(r, hit.label); launch(hit, r, 320)
                        }, 1600)
                    }
                    "${hit.label}を起動します"
                }
            }
            "media_control" -> {
                val c = controller ?: return "再生中のメディアがありません"
                when (input.optString("action")) {
                    "play" -> c.transportControls.play(); "pause" -> c.transportControls.pause()
                    "next" -> c.transportControls.skipToNext(); "previous" -> c.transportControls.skipToPrevious()
                }
                "OK"
            }
            "set_timer" -> {
                val sec = input.optInt("seconds")
                safeStart(Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, sec)
                    .putExtra(AlarmClock.EXTRA_MESSAGE, input.optString("label", "HUD")).putExtra(AlarmClock.EXTRA_SKIP_UI, true))
                "${sec}秒のタイマーをセットしました"
            }
            "set_alarm" -> {
                safeStart(Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR, input.optInt("hour"))
                    .putExtra(AlarmClock.EXTRA_MINUTES, input.optInt("minute"))
                    .putExtra(AlarmClock.EXTRA_MESSAGE, input.optString("label", "HUD")).putExtra(AlarmClock.EXTRA_SKIP_UI, true))
                "アラームをセットしました"
            }
            "flashlight" -> try {
                val cm = getSystemService(CAMERA_SERVICE) as android.hardware.camera2.CameraManager
                val id = cm.cameraIdList.first { cm.getCameraCharacteristics(it).get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
                cm.setTorchMode(id, input.optBoolean("on")); if (input.optBoolean("on")) "点灯しました" else "消灯しました"
            } catch (e: Exception) { "ライトを操作できませんでした" }
            "web_search" -> {
                ui { handler.postDelayed({ assistant.close(); safeStart(Intent(Intent.ACTION_WEB_SEARCH).putExtra(android.app.SearchManager.QUERY, input.optString("query"))) }, 1600) }
                "検索を開きます"
            }
            "reply_notification" -> {
                val n = recentNotifs.toList().getOrNull(input.optInt("index") - 1) ?: return "その番号の通知はありません"
                val a = n.reply ?: return "この通知には返信できません"
                val text = input.optString("text")
                try {
                    val intent = Intent()
                    val b = Bundle()
                    a.remoteInputs.filter { it.allowFreeFormInput }.forEach { b.putCharSequence(it.resultKey, text) }
                    android.app.RemoteInput.addResultsToIntent(a.remoteInputs, intent, b)
                    a.actionIntent.send(this, 0, intent)
                    "${n.title}さんに返信しました"
                } catch (e: Exception) { "返信に失敗しました" }
            }
            "get_calendar" -> when (input.optString("day")) { "tomorrow" -> eventsText(1); "week" -> eventsText(0, 7); else -> eventsText(0) }
            "call_contact" -> {
                if (checkSelfPermission(android.Manifest.permission.READ_CONTACTS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
                    return "連絡先へのアクセスが許可されていません。設定から許可してください"
                val q = input.optString("name")
                val cur = contentResolver.query(android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    arrayOf(android.provider.ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, android.provider.ContactsContract.CommonDataKinds.Phone.NUMBER),
                    "${android.provider.ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?", arrayOf("%$q%"), null)
                val hit = cur?.use { if (it.moveToFirst()) it.getString(0) to it.getString(1) else null } ?: return "「$q」は連絡先に見つかりませんでした"
                val canCall = checkSelfPermission(android.Manifest.permission.CALL_PHONE) == android.content.pm.PackageManager.PERMISSION_GRANTED
                ui { handler.postDelayed({
                    sessionActive = false; recognizer?.cancel(); assistant.close()
                    safeStart(Intent(if (canCall) Intent.ACTION_CALL else Intent.ACTION_DIAL, android.net.Uri.parse("tel:" + hit.second)))
                }, 1800) }
                "${hit.first}さんに発信します"
            }
            "open_pay" -> {
                val pkg = payPkg() ?: return "決済アプリが見つかりません"
                val act = input.optString("action")
                ui { handler.postDelayed({
                    sessionActive = false; recognizer?.cancel(); assistant.close()
                    when (act) { "menu" -> onPay(); else -> payDirect(pkg, act) }
                }, 1200) }
                when (act) { "pay" -> "支払い画面を開きます"; "scan" -> "スキャン画面を開きます"; "menu" -> "支払いモジュールを開きます"; else -> "アプリを開きます" }
            }
            "camera_scan" -> {
                val q = input.optString("question")
                ui { handler.postDelayed({ sessionActive = false; recognizer?.cancel(); assistant.close(); openScan(q) }, 1300) }
                "スキャンモードを開きます"
            }
            "remember" -> {
                val f = input.optString("fact").trim()
                if (f.isEmpty()) "覚える内容が空です" else { saveMemories((memories().filter { it != f } + f).takeLast(60)); "覚えました：$f" }
            }
            "forget" -> {
                val k = input.optString("keyword")
                val before = memories(); val after = before.filterNot { it.contains(k) }
                saveMemories(after); if (after.size == before.size) "該当する記憶はありません" else "${before.size - after.size}件忘れました"
            }
            "add_task" -> {
                val t = input.optString("text").trim()
                if (t.isEmpty()) "タスクの内容が空です" else { TaskStore.addLocal(this, t); ui { refreshTasks() }; "タスクに追加しました：$t" }
            }
            "complete_task" -> {
                val done = TaskStore.completeMatching(this, input.optString("keyword"))
                ui { refreshTasks(); if (done != null && TaskStore.all(this).any { it.text == done && it.tier > 0 }) syncTaskToCalendar(done, true) }
                if (done == null) "該当する未完了のタスクはありません" else "完了にしました：$done"
            }
            "open_notification" -> {
                val n = recentNotifs.toList().getOrNull(input.optInt("index") - 1) ?: return "その番号の通知はありません"
                ui { handler.postDelayed({ assistant.close(); onAlertOpen(n, null) }, 1400) }
                "${n.appLabel}の通知を開きます"
            }
            else -> "unknown tool"
        }
    }

    override fun onAssistantMic() { SoundFx.play(SoundFx.Fx.TAP); if (assistant.state != AssistantOverlay.State.LISTENING) listen() }

    private fun endSessionQuiet() { sessionActive = false }

    override fun onAssistantClose() {
        unmuteLater()
        SoundFx.play(SoundFx.Fx.BACK)
        sessionActive = false
        recognizer?.cancel(); stopSpeech()
        assistant.close()
        startWake(600)
    }

    // ---------- media ----------
    private var mediaMgr: android.media.session.MediaSessionManager? = null
    private var controller: android.media.session.MediaController? = null
    private val mediaCb = object : android.media.session.MediaController.Callback() {
        override fun onMetadataChanged(metadata: android.media.MediaMetadata?) = pushMedia()
        override fun onPlaybackStateChanged(state: android.media.session.PlaybackState?) { pickController(); pushMedia() }
        override fun onSessionDestroyed() { pickController(); pushMedia() }
    }
    private val sessionsListener = android.media.session.MediaSessionManager.OnActiveSessionsChangedListener { pickController(); pushMedia() }

    private fun startMedia() {
        if (!notifAccessEnabled()) return
        try {
            val mm = getSystemService(MEDIA_SESSION_SERVICE) as android.media.session.MediaSessionManager
            mediaMgr = mm
            mm.addOnActiveSessionsChangedListener(sessionsListener, ComponentName(this, NotifService::class.java))
            pickController(); pushMedia()
        } catch (e: Exception) { }
    }

    private fun stopMedia() {
        try { mediaMgr?.removeOnActiveSessionsChangedListener(sessionsListener) } catch (e: Exception) { }
        controller?.unregisterCallback(mediaCb); controller = null
    }

    private fun pickController() {
        val list = try { mediaMgr?.getActiveSessions(ComponentName(this, NotifService::class.java)) } catch (e: Exception) { null } ?: emptyList()
        val best = list.firstOrNull { it.playbackState?.state == android.media.session.PlaybackState.STATE_PLAYING } ?: list.firstOrNull()
        if (best?.sessionToken != controller?.sessionToken) {
            controller?.unregisterCallback(mediaCb)
            controller = best
            best?.registerCallback(mediaCb, handler)
        }
    }

    private fun pushMedia() {
        val c = controller
        val md = c?.metadata
        if (c == null || md == null) { hud.media = null; drive.media = null; cockpit.media = null; return }
        val st = c.playbackState
        val title = md.getString(android.media.MediaMetadata.METADATA_KEY_TITLE) ?: md.getString(android.media.MediaMetadata.METADATA_KEY_DISPLAY_TITLE) ?: ""
        val artist = md.getString(android.media.MediaMetadata.METADATA_KEY_ARTIST) ?: md.getString(android.media.MediaMetadata.METADATA_KEY_ALBUM) ?: ""
        val art = md.getBitmap(android.media.MediaMetadata.METADATA_KEY_ALBUM_ART) ?: md.getBitmap(android.media.MediaMetadata.METADATA_KEY_ART)
            ?: md.getBitmap(android.media.MediaMetadata.METADATA_KEY_DISPLAY_ICON)
        if (title.isEmpty() && artist.isEmpty()) { hud.media = null; drive.media = null; cockpit.media = null; return }
        hud.media = MediaInfo(title, artist, art,
            st?.state == android.media.session.PlaybackState.STATE_PLAYING,
            md.getLong(android.media.MediaMetadata.METADATA_KEY_DURATION),
            st?.position ?: 0L, st?.lastPositionUpdateTime ?: android.os.SystemClock.elapsedRealtime(), st?.playbackSpeed ?: 1f)
        drive.media = hud.media; cockpit.media = hud.media
    }

    override fun onMediaAction(action: String) {
        val c = controller ?: return
        val tc = c.transportControls
        when (action) {
            "prev" -> tc.skipToPrevious()
            "next" -> tc.skipToNext()
            "toggle" -> if (c.playbackState?.state == android.media.session.PlaybackState.STATE_PLAYING) tc.pause() else tc.play()
            "open" -> try { c.sessionActivity?.send() } catch (e: Exception) {
                packageManager.getLaunchIntentForPackage(c.packageName)?.let { safeStart(it) }
            }
        }
    }

    // ---------- drawer ----------
    private fun buildDrawer(): LinearLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.argb(235, 1, 8, 16))
            visibility = View.GONE
            isClickable = true
        }
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        header.addView(TextView(this).apply {
            text = "APPLICATIONS"
            setTextColor(CYAN); textSize = 22f; letterSpacing = 0.2f
            typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(TextView(this).apply {
            text = "✕"; setTextColor(CYAN); textSize = 24f
            setPadding(dp(16), dp(8), dp(8), dp(8))
            setOnClickListener { closeDrawer() }
        })
        box.addView(header)
        box.addView(TextView(this).apply {
            text = "タップで起動 ／ 長押しでリングに登録・解除"
            setTextColor(Color.argb(160, 0, 229, 255)); textSize = 12f
            setPadding(0, dp(2), 0, dp(10))
        })
        search = EditText(this).apply {
            hint = "SEARCH"; setHintTextColor(Color.argb(110, 0, 229, 255))
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_GO
            // 決定キーで、いちばん上の候補を起動
            setOnEditorActionListener { v, _, _ ->
                val top = filtered.firstOrNull()
                if (top != null && text.toString().isNotBlank()) { SoundFx.play(SoundFx.Fx.OPEN); launch(top); closeDrawer(); true } else false
            }
            setTextColor(CYAN); textSize = 16f; isSingleLine = true
            background = frameBg(80)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) = applyFilter()
            })
        }
        box.addView(search, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        // 種類で絞り込むタブ
        chipRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        AppText.CATS.forEachIndexed { idx, name ->
            chipRow.addView(TextView(this).apply {
                text = name; textSize = 13f; setPadding(dp(14), dp(7), dp(14), dp(7))
                typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
                setOnClickListener { SoundFx.play(SoundFx.Fx.TAP); catSel = idx; styleChips(); applyFilter(); grid.setSelection(0) }
            }, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(6) })
        }
        styleChips()
        box.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(chipRow) }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        // よく使うアプリ（横並び・大きめ）
        freqBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        freqTitle = TextView(this).apply {
            text = "◆ RECENT  ｜  FREQUENTLY USED"; setTextColor(CYAN); textSize = 13f; letterSpacing = 0.2f
            typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD); setPadding(dp(2), 0, 0, dp(6))
        }
        freqBox.addView(freqTitle)
        freqRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        freqBox.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(freqRow) })
        freqBox.addView(View(this).apply { setBackgroundColor(Color.argb(90, 120, 222, 255)) }, LinearLayout.LayoutParams(-1, dp(1)).apply { topMargin = dp(10); bottomMargin = dp(10) })
        box.addView(freqBox)
        grid = GridView(this).apply {
            numColumns = GridView.AUTO_FIT
            columnWidth = dp(92)
            stretchMode = GridView.STRETCH_COLUMN_WIDTH
            horizontalSpacing = dp(8); verticalSpacing = dp(8)
            adapter = object : BaseAdapter() {
                override fun getCount() = filtered.size
                override fun getItem(p: Int) = filtered[p]
                override fun getItemId(p: Int) = p.toLong()
                override fun getView(p: Int, cv: View?, parent: ViewGroup?): View {
                    val cell = (cv as? LinearLayout) ?: LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                        setPadding(dp(4), dp(10), dp(4), dp(8))
                        val ring = FrameLayout(this@MainActivity).apply {
                            background = GradientDrawable().apply {
                                shape = GradientDrawable.OVAL
                                setColor(Color.argb(50, 0, 229, 255)); setStroke(dp(1), Color.argb(170, 0, 229, 255))
                            }
                            setPadding(dp(7), dp(7), dp(7), dp(7))
                            addView(ImageView(this@MainActivity), FrameLayout.LayoutParams(dp(44), dp(44)))
                        }
                        addView(ring, LinearLayout.LayoutParams(dp(58), dp(58)))
                        addView(TextView(this@MainActivity).apply {
                            setTextColor(CYAN); textSize = 11.5f; gravity = Gravity.CENTER
                            maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END
                            setPadding(0, dp(6), 0, 0)
                            typeface = Typeface.create("sans-serif-condensed", Typeface.NORMAL)
                        }, LinearLayout.LayoutParams(-1, -2))
                    }
                    val app = filtered[p]
                    val docked = hud.dock.any { it.key == app.key }
                    val ring = cell.getChildAt(0) as FrameLayout
                    (ring.getChildAt(0) as ImageView).setImageDrawable(iconOf(app))
                    (ring.background as GradientDrawable).setStroke(dp(if (docked) 2 else 1), Color.argb(if (docked) 255 else 150, 0, 229, 255))
                    (cell.getChildAt(1) as TextView).text = if (docked) "◆ ${app.label}" else app.label
                    cell.background = null
                    return cell
                }
            }
            setOnItemClickListener { _, v, p, _ ->
                SoundFx.play(SoundFx.Fx.OPEN)
                val loc = IntArray(2); v.getLocationInWindow(loc)
                launch(filtered[p], android.graphics.Rect(loc[0], loc[1], loc[0] + v.width, loc[1] + v.height)); closeDrawer()
            }
            setOnItemLongClickListener { _, _, p, _ ->
                SoundFx.play(SoundFx.Fx.DONE)
                val app = filtered[p]
                if (Shortcuts.isShortcut(app)) {
                    val docked = hud.dock.any { it.key == app.key }
                    AlertDialog.Builder(this@MainActivity).setTitle(app.label)
                        .setItems(arrayOf(if (docked) "リングから外す" else "リングに登録", "ホームから削除")) { _, w ->
                            if (w == 0) toggleDock(app)
                            else {
                                Shortcuts.remove(this@MainActivity, app); iconCache.remove(app.key)
                                if (docked) toggleDock(app)
                                toast("削除しました：${app.label}"); loadApps()
                            }
                            (adapter as BaseAdapter).notifyDataSetChanged()
                        }.show()
                    return@setOnItemLongClickListener true
                }
                showAppMenu(app) { (adapter as BaseAdapter).notifyDataSetChanged() }; true
            }
        }
        indexBar = IndexBar(this).apply {
            onPick = { g ->
                val pos = filtered.indexOfFirst { appGroup[it.key] == g }
                if (pos >= 0) grid.setSelection(pos)
            }
        }
        val listRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listRow.addView(grid, LinearLayout.LayoutParams(0, -1, 1f))
        listRow.addView(indexBar, LinearLayout.LayoutParams(dp(30), -1).apply { leftMargin = dp(4) })
        box.addView(listRow, LinearLayout.LayoutParams(-1, 0, 1f))
        return box
    }

    private fun frameBg(alpha: Int) = GradientDrawable().apply {
        setColor(Color.argb(60, 0, 40, 60)); setStroke(dp(1), Color.argb(alpha, 0, 229, 255))
    }

    private val iconCache = HashMap<String, android.graphics.drawable.Drawable>()
    private var frequentCount = 0

    private fun iconOf(app: AppEntry): android.graphics.drawable.Drawable? = iconCache.getOrPut(app.key) {
        if (Shortcuts.isShortcut(app)) return Shortcuts.icon(this, app)?.also { iconCache[app.key] = it }
        try { packageManager.getActivityIcon(ComponentName(app.pkg, app.cls)) } catch (e: Exception) {
            try { packageManager.getApplicationIcon(app.pkg) } catch (e2: Exception) { return null }
        }
    }

    private fun countOf(app: AppEntry) = prefs.getInt("cnt:" + app.key, 0)

    // スマホ全体の使用時間（「使用状況へのアクセス」を許可したときだけ）
    private var usageCache: Map<String, Long> = emptyMap()
    private var usageAt = 0L
    private fun usageAllowed(): Boolean = try {
        val ops = getSystemService(APP_OPS_SERVICE) as android.app.AppOpsManager
        ops.unsafeCheckOpNoThrow(android.app.AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), packageName) == android.app.AppOpsManager.MODE_ALLOWED
    } catch (e: Exception) { false }
    private fun usage(): Map<String, Long> {
        if (!usageAllowed()) return emptyMap()
        val now = System.currentTimeMillis()
        if (now - usageAt < 10 * 60_000 && usageCache.isNotEmpty()) return usageCache
        usageCache = try {
            val um = getSystemService(USAGE_STATS_SERVICE) as android.app.usage.UsageStatsManager
            um.queryAndAggregateUsageStats(now - 14L * 86_400_000, now).mapValues { it.value.totalTimeInForeground }
        } catch (e: Exception) { emptyMap() }
        usageAt = now
        return usageCache
    }

    /** よく使う度合い：このホームから開いた回数 ＋ 使用時間（5分＝1回分） */
    private fun freqScore(app: AppEntry, u: Map<String, Long>): Float = countOf(app) + (u[app.pkg] ?: 0L) / 300_000f

    private fun styleChips() {
        if (!::chipRow.isInitialized) return
        for (k in 0 until chipRow.childCount) {
            val tv = chipRow.getChildAt(k) as TextView
            val on = k == catSel
            tv.setTextColor(if (on) Color.rgb(1, 10, 20) else CYAN)
            tv.background = GradientDrawable().apply {
                cornerRadius = dp(4).toFloat()
                setColor(if (on) Color.argb(235, 120, 222, 255) else Color.argb(50, 0, 40, 60))
                setStroke(dp(1), Color.argb(if (on) 255 else 110, 0, 229, 255))
            }
        }
    }

    private fun lastUsed(app: AppEntry) = prefs.getLong("last:" + app.key, 0L)

    private fun applyFilter() {
        if (!::grid.isInitialized) return
        val qn = AppText.norm(search.text.toString().trim())
        frequentCount = 0
        if (qn.isEmpty()) {
            if (catSel == 0) {
                val u = usage()
                val recent = apps.filter { lastUsed(it) > 0L }.sortedByDescending { lastUsed(it) }.distinctBy { it.pkg }.take(4)
                val freq = apps.filter { a -> recent.none { it.pkg == a.pkg } }.map { it to freqScore(it, u) }.filter { it.second > 0f }
                    .sortedByDescending { it.second }.map { it.first }.distinctBy { it.pkg }.take(8)
                buildFreqRow(recent, freq)
                freqBox.visibility = if (recent.isEmpty() && freq.isEmpty()) View.GONE else View.VISIBLE
                filtered = apps
            } else {
                freqBox.visibility = View.GONE
                filtered = apps.filter { appCat[it.key] == catSel }
            }
        } else {
            // 検索は種類タブに関係なく全アプリから。かな・カナ・ローマ字のどれで打っても当たる
            freqBox.visibility = View.GONE
            val variants = listOfNotNull(qn, AppText.romajiToHira(qn)).distinct()
            filtered = apps.mapNotNull { a ->
                val text = appText[a.key] ?: AppText.norm(a.label)
                val name = text.substringBefore(' ')
                val rank = when {
                    variants.any { name.startsWith(it) } -> 0
                    variants.any { name.contains(it) } -> 1
                    variants.any { text.contains(it) } -> 2
                    else -> -1
                }
                if (rank < 0) null else a to rank
            }.sortedBy { it.second }.map { it.first }
        }
        // 索引は、絞り込んでいない長い一覧のときだけ
        val showIndex = qn.isEmpty() && filtered.size >= 20
        indexBar.visibility = if (showIndex) View.VISIBLE else View.GONE
        if (showIndex) { val present = filtered.mapNotNull { appGroup[it.key] }.toSet(); indexBar.entries = AppText.GROUPS.filter { it in present } }
        (grid.adapter as BaseAdapter).notifyDataSetChanged()
    }

    private fun buildFreqRow(recent: List<AppEntry>, freq: List<AppEntry>) {
        freqRow.removeAllViews()
        freqTitle.text = when { recent.isEmpty() -> "◆ FREQUENTLY USED"; freq.isEmpty() -> "◆ RECENT"; else -> "◆ RECENT  ｜  FREQUENTLY USED" }
        for ((idx, app) in (recent + freq).withIndex()) {
            if (idx == recent.size && recent.isNotEmpty() && freq.isNotEmpty()) {
                freqRow.addView(View(this).apply { setBackgroundColor(Color.argb(120, 120, 222, 255)) },
                    LinearLayout.LayoutParams(dp(1), dp(64)).apply { leftMargin = dp(6); rightMargin = dp(6); topMargin = dp(8) })
            }
            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(6), dp(4), dp(6), dp(4))
            }
            val ring = FrameLayout(this).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.argb(70, 120, 222, 255)); setStroke(dp(2), Color.argb(230, 150, 230, 255))
                }
                setPadding(dp(9), dp(9), dp(9), dp(9))
                addView(ImageView(this@MainActivity).apply { setImageDrawable(iconOf(app)) }, FrameLayout.LayoutParams(dp(52), dp(52)))
                elevation = dp(6).toFloat()
            }
            cell.addView(ring, LinearLayout.LayoutParams(dp(72), dp(72)))
            cell.addView(TextView(this).apply {
                text = app.label; setTextColor(CYAN); textSize = 11.5f; gravity = Gravity.CENTER
                maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(0, dp(5), 0, 0)
            }, LinearLayout.LayoutParams(dp(84), -2))
            cell.setOnClickListener { v ->
                val loc = IntArray(2); v.getLocationInWindow(loc)
                launch(app, android.graphics.Rect(loc[0], loc[1], loc[0] + v.width, loc[1] + v.height)); closeDrawer()
            }
            cell.setOnLongClickListener { SoundFx.play(SoundFx.Fx.DONE); showAppMenu(app) { applyFilter() }; true }
            freqRow.addView(cell)
        }
    }

    private fun openDrawer() {
        drawer.alpha = 0f; drawer.translationY = dp(40).toFloat()
        drawer.visibility = View.VISIBLE
        drawer.animate().alpha(1f).translationY(0f).setDuration(180).start()
    }

    private fun closeDrawer() {
        if (drawer.visibility != View.VISIBLE) return
        if (catSel != 0) { catSel = 0; styleChips() }
        search.setText("")
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(search.windowToken, 0)
        drawer.visibility = View.GONE
    }

    // ---------- stats ----------
    private var lastRx = -1L
    private var lastTx = -1L
    private var lastSample = 0L
    private var tick = 0
    private val rxHist = ArrayDeque<Float>()
    private val txHist = ArrayDeque<Float>()
    private val memHist = ArrayDeque<Float>()
    private val battHist = ArrayDeque<Float>()

    private fun push(q: ArrayDeque<Float>, v: Float, max: Int) { q.addLast(v); while (q.size > max) q.removeFirst() }

    private val statsLoop = object : Runnable {
        override fun run() {
            val s = hud.stats.copy()
            registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.let {
                val lv = it.getIntExtra(BatteryManager.EXTRA_LEVEL, 0)
                val sc = it.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                s.battery = lv * 100 / sc.coerceAtLeast(1)
                val st = it.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                s.charging = st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL
                s.battTemp = it.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10f
                s.voltage = it.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0)
            }
            val mi = ActivityManager.MemoryInfo()
            (getSystemService(ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(mi)
            s.memory = (100 - mi.availMem * 100 / mi.totalMem.coerceAtLeast(1)).toInt()
            if (tick % 10 == 0) {
                val fs = StatFs(Environment.getDataDirectory().path)
                s.storage = (100 - fs.availableBytes * 100 / fs.totalBytes.coerceAtLeast(1)).toInt()
            }
            s.uptimeMs = SystemClock.elapsedRealtime()

            val nowMs = SystemClock.elapsedRealtime()
            val rx = TrafficStats.getTotalRxBytes(); val tx = TrafficStats.getTotalTxBytes()
            if (lastRx >= 0 && rx >= lastRx && tx >= lastTx && nowMs > lastSample) {
                val sec = (nowMs - lastSample) / 1000f
                s.rxKbps = (rx - lastRx) / 1024f / sec
                s.txKbps = (tx - lastTx) / 1024f / sec
            }
            lastRx = rx; lastTx = tx; lastSample = nowMs
            push(rxHist, s.rxKbps, 60); push(txHist, s.txKbps, 60)
            if (tick % 2 == 0) push(memHist, s.memory.toFloat(), 60)
            if (battHist.isEmpty()) { push(battHist, s.battery.toFloat(), 120); push(battHist, s.battery.toFloat(), 120) }
            if (tick % 60 == 0) push(battHist, s.battery.toFloat(), 120)
            s.rxHist = rxHist.toList(); s.txHist = txHist.toList()
            s.memHist = memHist.toList(); s.battHist = battHist.toList()
            hud.stats = s
            syncExternal()
            if (tick % 5 == 0 && resumed && !scan.isShowing && face?.let { it.running && it.gestures != gesturesWanted() } == true) startFace()
            drive.stats = s
            if (cockpitOn()) tickCockpit(s)
            hud.lowPower = !s.charging
            updateTalkHint()
            hud.notifLink = notifAccessEnabled() && NotifService.instance != null
            if (wakeActive && !wakeAllowed()) stopWake()
            if (tick % 60 == 30) proactiveTick()
            face?.let { f ->
                // 顔が見えないときの待機は、15秒以上触っていない場合だけ。ワークショップモードはカメラの角度で顔が映らないので使わない
                val nowMs = System.currentTimeMillis()
                if (f.running && !f.present && prefs.getBoolean("faceOn", true) && !hud.workshop &&
                    nowMs - faceGoneAt > 15_000 && nowMs - hud.lastTouchAt > 15_000 &&
                    !assistant.isShowing && !drive.isShowing && !alert.isShowing) hud.idleNow()
                if (f.running && f.present) hud.wake()
            }
            if (prefs.getInt("screenOn", 0) == 0 && !s.charging && !drive.isShowing && !assistant.isShowing &&
                System.currentTimeMillis() - hud.lastTouchAt > 180_000) {
                window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            } else if (tick % 10 == 0) applyKeepScreen()
            tick++
            if (System.currentTimeMillis() - lastWeather > 30 * 60 * 1000) fetchWeather()
            handler.postDelayed(this, 1000)
        }
    }

    private fun locate(then: () -> Unit) {
        if (checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION) != android.content.pm.PackageManager.PERMISSION_GRANTED) { then(); return }
        val lm = getSystemService(LOCATION_SERVICE) as android.location.LocationManager
        val provider = when {
            lm.isProviderEnabled(android.location.LocationManager.NETWORK_PROVIDER) -> android.location.LocationManager.NETWORK_PROVIDER
            Build.VERSION.SDK_INT >= 31 && lm.isProviderEnabled(android.location.LocationManager.FUSED_PROVIDER) -> android.location.LocationManager.FUSED_PROVIDER
            else -> null
        }
        if (provider == null) { then(); return }
        var done = false
        val finish = { loc: android.location.Location? ->
            if (!done) {
                done = true
                if (loc != null) {
                    lat = loc.latitude; lon = loc.longitude
                    hud.geoLat = lat; hud.geoLon = lon
                    cockpit.lat = lat; cockpit.lon = lon; cockpit.located = true; cockpit.invalidate()
                    thread {
                        try {
                            @Suppress("DEPRECATION")
                            val a = android.location.Geocoder(this, Locale.JAPAN).getFromLocation(lat, lon, 1)?.firstOrNull()
                            if (a != null) {
                                val city = a.locality ?: a.subAdminArea ?: ""
                                val ward = a.subLocality ?: ""
                                val name = listOf(a.adminArea ?: "", city + ward).filter { it.isNotEmpty() }.joinToString(" ")
                                if (name.isNotEmpty()) runOnUiThread { placeName = name; hud.stats = hud.stats.copy(place = placeName) }
                            }
                        } catch (e: Exception) { }
                    }
                }
                then()
            }
        }
        try {
            lm.getCurrentLocation(provider, null, mainExecutor) { finish(it ?: lm.getLastKnownLocation(provider)) }
            handler.postDelayed({ finish(try { lm.getLastKnownLocation(provider) } catch (e: SecurityException) { null }) }, 10000)
        } catch (e: SecurityException) { then() }
    }

    private fun fetchWeather() {
        lastWeather = System.currentTimeMillis()
        locate { fetchWeatherAt() }
    }

    private fun fetchWeatherAt() {
        lastWeather = System.currentTimeMillis()
        thread {
            try {
                val url = URL("https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
                        "&current=temperature_2m,apparent_temperature,relative_humidity_2m,weather_code,wind_speed_10m&wind_speed_unit=ms" +
                        "&daily=weather_code,temperature_2m_max,temperature_2m_min,sunrise,sunset&timezone=Asia%2FTokyo&forecast_days=4&hourly=temperature_2m,precipitation_probability&forecast_hours=24")
                val con = url.openConnection() as HttpURLConnection
                con.connectTimeout = 8000; con.readTimeout = 8000
                val body = con.inputStream.bufferedReader().readText()
                val j = JSONObject(body)
                val cur = j.getJSONObject("current")
                val daily = j.getJSONObject("daily")
                val codes = daily.getJSONArray("weather_code")
                val hi = daily.getJSONArray("temperature_2m_max")
                val lo = daily.getJSONArray("temperature_2m_min")
                val names = arrayOf("今日", "明日", "明後日", "3日後")
                val lines = (0 until minOf(3, codes.length())).map {
                    String.format("%s  %s  %d° / %d°", names[it], wx(codes.getInt(it)),
                        Math.round(hi.getDouble(it)), Math.round(lo.getDouble(it)))
                }
                runOnUiThread {
                    hud.stats = hud.stats.copy(
                        temp = cur.getDouble("temperature_2m").toFloat(),
                        humidity = cur.getInt("relative_humidity_2m"),
                        weather = wx(cur.getInt("weather_code")),
                        feels = cur.getDouble("apparent_temperature").toFloat(),
                        wind = cur.getDouble("wind_speed_10m").toFloat(),
                        sunrise = daily.getJSONArray("sunrise").getString(0).takeLast(5),
                        sunset = daily.getJSONArray("sunset").getString(0).takeLast(5),
                        forecast = lines,
                        hourly = j.optJSONObject("hourly")?.optJSONArray("temperature_2m")?.let { a -> (0 until a.length()).map { a.getDouble(it).toFloat() } } ?: emptyList(),
                    )
                    rainProb = j.optJSONObject("hourly")?.optJSONArray("precipitation_probability")?.let { a -> (0 until a.length()).map { a.optInt(it) } } ?: emptyList()
                    checkRainSoon()
                }
            } catch (e: Exception) {
                lastWeather = System.currentTimeMillis() - 25 * 60 * 1000 // 5分後に再試行
            }
        }
    }

    private fun wx(c: Int) = when (c) {
        0 -> "快晴"; 1 -> "晴れ"; 2 -> "薄曇り"; 3 -> "曇り"
        45, 48 -> "霧"; in 51..57 -> "霧雨"; in 61..67 -> "雨"
        in 71..77 -> "雪"; in 80..82 -> "にわか雨"; 85, 86 -> "にわか雪"
        in 95..99 -> "雷雨"; else -> "---"
    }

    // ---------- tasks (Claudeの定期タスクのまとめ＋自分で足したタスク) ----------
    private var lastTaskSyncTry = 0L
    private var taskSyncing = false

    private fun refreshTasks() {
        hud.tasks = TaskStore.all(this)
        hud.tasksStamp = TaskStore.stamp(this)
        hud.tasksNote = if (TaskStore.key(this).isEmpty()) "同期の合言葉が未設定です" else "タスクはありません"
        hud.tasksError = TaskStore.lastError(this)
    }

    private fun syncTasks(manual: Boolean) {
        if (taskSyncing) return
        taskSyncing = true; lastTaskSyncTry = System.currentTimeMillis()
        thread {
            var msg: String? = null; var changed = false
            try { changed = TaskStore.sync(this) } catch (e: TaskStore.SyncError) { msg = e.message } catch (e: Exception) { msg = "同期できませんでした" }
            runOnUiThread {
                taskSyncing = false
                refreshTasks()
                if (changed) {
                    hud.tasksPulse(); SoundFx.play(SoundFx.Fx.SYNC, haptic = false)
                    val open = hud.tasks.count { !it.done }
                    if (!manual && canSpeakProactive() && prefs.getBoolean("voice", true) && open > 0) announce("新しいまとめが届きました。対応事項は${open}件です。")
                }
                if (manual) {
                    val n = hud.tasks.size
                    AlertDialog.Builder(this).setTitle(if (msg == null) "同期しました" else "同期できませんでした")
                        .setMessage(msg ?: (if (changed) "新しいまとめを受け取りました。" else "最新の状態です。") + "\nTASKSに表示中：${n}件")
                        .setPositiveButton("OK", null)
                        .setNeutralButton("診断") { _, _ -> diagnoseTasks() }.show()
                }
            }
        }
    }

    private fun diagnoseTasks() {
        toast("確認しています…")
        thread {
            val r = try { TaskStore.diagnose(this) } catch (e: Exception) { "診断できませんでした（${e.javaClass.simpleName}）" }
            runOnUiThread { refreshTasks(); AlertDialog.Builder(this).setTitle("同期の診断").setMessage(r).setPositiveButton("OK", null).show() }
        }
    }

    override fun onTaskToggle(id: String) {
        TaskStore.toggle(this, id); refreshTasks()
        TaskStore.all(this).firstOrNull { it.id == id && it.tier > 0 }?.let { syncTaskToCalendar(it.text, it.done) }
    }

    /** 待ち受けで完了にしたタスクを、カレンダーの予定からも消す（翌朝のまとめが完了として扱う） */
    private fun syncTaskToCalendar(text: String, done: Boolean) {
        if (!done) { TaskCal.undo(this, text); return }
        TaskCal.complete(this, text)
        if (!TaskCal.canWrite(this)) requestPermissions(arrayOf(android.Manifest.permission.READ_CALENDAR, android.Manifest.permission.WRITE_CALENDAR), REQ_CALW)
    }

    private fun askNewTask() {
        val et = EditText(this).apply { hint = "やること"; setSingleLine() }
        AlertDialog.Builder(this).setTitle("タスクを追加").setView(et)
            .setPositiveButton("追加") { _, _ -> TaskStore.addLocal(this, et.text.toString()); refreshTasks() }
            .setNegativeButton("やめる", null).show()
    }

    private fun askTaskKey() {
        val et = EditText(this).apply { setText(TaskStore.key(this@MainActivity)); hint = "Claudeから受け取った合言葉を貼り付け"; setSingleLine() }
        AlertDialog.Builder(this).setTitle("同期の合言葉")
            .setMessage("Claudeの定期タスク（朝のまとめ・週のまとめ）を受け取るための合言葉です。Claudeとの会話に表示されたものを、そのまま貼り付けてください。")
            .setView(et)
            .setPositiveButton("保存して同期") { _, _ -> TaskStore.setKey(this, et.text.toString()); refreshTasks(); if (TaskStore.key(this).isNotEmpty()) syncTasks(manual = true) }
            .setNegativeButton("やめる", null).show()
    }

    private fun tasksMenu() {
        val last = TaskStore.syncAge(this)
        AlertDialog.Builder(this).setTitle("TASKS")
            .setItems(arrayOf("タスクを追加", "今すぐ同期" + (if (last.isNotEmpty()) "（最終：$last）" else ""), "完了した自分のタスクを消す", "同期の合言葉を設定", "同期を診断")) { _, w ->
                when (w) {
                    0 -> askNewTask()
                    1 -> if (TaskStore.key(this).isEmpty()) askTaskKey() else syncTasks(manual = true)
                    2 -> { val n = TaskStore.clearDone(this); refreshTasks(); toast(if (n > 0) "${n}件消しました" else "消すタスクはありません") }
                    3 -> askTaskKey()
                    4 -> diagnoseTasks()
                }
            }.show()
    }

    // ---------- HUD callbacks ----------
    override fun onOpenDrawer() = openDrawer()
    override fun onLaunch(app: AppEntry, src: android.graphics.Rect?) = launch(app, src, delayMs = 320)
    override fun onDockLongPress(app: AppEntry) = toggleDock(app)
    override fun onClockTap() = startAssistant()
    override fun onHomeSettings() = safeStart(Intent(Settings.ACTION_HOME_SETTINGS))
    override fun onPanelTap(panel: String) {
        when (panel) {
            "TASKS" -> tasksMenu()
            "POWER" -> safeStart(Intent(Intent.ACTION_POWER_USAGE_SUMMARY))
            "WEATHER", "FORECAST" -> { lastWeather = 0; fetchWeather(); toast("天気を更新中…") }
            "SYSTEM" -> safeStart(Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS))
            "CALENDAR" -> openCalendarApp()
            "NETWORK" -> safeStart(Intent(Settings.ACTION_WIFI_SETTINGS))
            "MEDIA" -> if (controller != null) onMediaAction("open") else safeStart(Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MUSIC))
        }
    }

    private fun safeStart(i: Intent) {
        try { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) { toast("開けませんでした") }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
