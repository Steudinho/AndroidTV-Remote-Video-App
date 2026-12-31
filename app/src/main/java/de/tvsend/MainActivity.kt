package de.tvsend

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface
import kotlin.concurrent.thread

class MainActivity : Activity(), Browser.Listener, DirectPlayer.Listener {
    private enum class Mode { HOME, SETTINGS, LOADING, PLAYING, PAGE }

    private val ui = Handler(Looper.getMainLooper())
    private lateinit var store: Store
    private lateinit var pairing: Pairing
    private lateinit var browser: Browser
    private var server: RemoteServer? = null
    @Volatile private var blocker: AdBlocker? = null

    private var mode = Mode.HOME
    private var request: PlayRequest? = null
    private var site = ""
    private var current: Video? = null
    private var candidate: Video? = null
    private var startedAt = 0L
    private var finishedAt = 0L
    private var clicks = 0
    /** In der Seitenansicht: startet der Nutzer ein Video, geht es ins Vollbild. */
    private var pickUpPlaying = false
    /** Über der Seite liegt eine Abfrage. Sobald der Nutzer sie erledigt hat, geht die Suche weiter. */
    private var gate = false
    private var awaitingGate = false
    private var human = false
    private var stuckSince = 0L
    private val spent = HashSet<String>()
    private val ways = ArrayDeque<Way>()
    private var way: Way? = null
    /** Spielt gerade die Videoadresse vom iPhone, ohne Webseite. */
    private var direct: DirectPlayer? = null
    private var endedSince = 0L
    private var playSince = 0L
    /** Wie oft die App nachgeholfen hat, seit das Video gewählt ist. 9: es lief schon. */
    private var kicks = 0
    /** Von Hand gewählt: dann bleibt es dabei, auch wenn es kurz ist. */
    private var chosenByUser = false
    private var position = 0.0
    private var levels = emptyList<Int>()
    private var height = 0
    private var okHeld = false
    private var update: Update? = null
    /** Fortschrittstext, solange ein Update lädt. */
    private var downloading: String? = null

    private fun <T : View> v(id: Int): T = findViewById(id)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.main)
        store = Store(this)
        pairing = Pairing(store.token) { ui.post { refresh() } }
        browser = Browser(this, v(R.id.web), { blocker }, this)
        thread { blocker = AdBlocker.load(assets.open("blocklist.txt").bufferedReader()) }
        v<Button>(R.id.openSettings).setOnClickListener { showSettings(Section.PAIR) }
        showHome()
        checkForUpdate(silent = true)
    }

    override fun onStart() {
        super.onStart()
        startServer()
        ui.post(ticker)
    }

    override fun onStop() {
        super.onStop()
        ui.removeCallbacks(ticker)
        direct?.pause()
        browser.pause()
        browser.webView?.onPause()
        server?.stop()
        server = null
    }

    override fun onResume() {
        super.onResume()
        browser.webView?.onResume()
    }

    override fun onDestroy() {
        stopDirect()
        browser.destroy()
        ui.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun deviceName(): String =
        (if (Build.VERSION.SDK_INT >= 25) Settings.Global.getString(contentResolver, Settings.Global.DEVICE_NAME) else null)
            ?.takeIf { it.isNotBlank() } ?: Build.MODEL ?: "Fernseher"

    private fun startServer() {
        val s = RemoteServer(PORT, deviceName(), pairing, { assets.open(it).bufferedReader().readText() }) { r -> ui.post { open(r) } }
        server = runCatching { s.start(); s }.getOrNull()
        refresh()
    }

    // ---- Ablauf ----

    internal fun open(r: PlayRequest, useDirect: Boolean = true) {
        if (isFinishing) return
        store.used = true
        if (openInProviderApp(r.url)) return
        stopDirect()
        browser.destroy()
        request = r
        site = Sites.siteOf(hostOf(r.url))
        current = null
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (!useDirect || r.directUrls().isEmpty()) return openPage(r)
        setMode(Mode.LOADING)
        v<TextView>(R.id.loadingText).text = "Öffne das Video von $site"
        direct = DirectPlayer(this, v(R.id.web), r, this)
    }

    private fun openInProviderApp(url: String): Boolean {
        val provider = ProviderApps.forUrl(url) ?: return false
        for (name in provider.packages) {
            val video = Intent(Intent.ACTION_VIEW, Uri.parse(url)).setPackage(name)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra("source", "30") // Netflix startet Links auf dem Fernseher nur damit direkt.
            if (runCatching { startActivity(video) }.isSuccess) {
                goHome()
                return true
            }
            val app = packageManager.getLeanbackLaunchIntentForPackage(name)
                ?: packageManager.getLaunchIntentForPackage(name) ?: continue
            if (runCatching { startActivity(app) }.isSuccess) {
                goHome()
                toast("${provider.name} kann den Link nicht direkt öffnen. Wähle das Video bitte dort aus.")
                return true
            }
        }
        return false
    }

    private fun resetSearch() {
        startedAt = System.currentTimeMillis()
        candidate = null
        clicks = 0
        stuckSince = 0
    }

    private val ticker = object : Runnable {
        private var lastAddress = ""
        override fun run() {
            when (mode) {
                Mode.LOADING -> if (direct == null) search()
                Mode.HOME, Mode.SETTINGS -> address().let { if (it != lastAddress) { lastAddress = it; refresh() } }
                else -> {}
            }
            ui.postDelayed(this, 1000)
        }
    }

    private fun ranked() = Ranker.rank(browser.videos(), request, store.player(site))

    /** Ohne die kurzen Clips, die schon zu Ende gelaufen sind. */
    private fun fresh() = ranked().filter { clipKey(it.video) !in spent }

    private fun clipKey(v: Video) = "${v.frame}/${v.id}/${v.src}"

    private fun search() {
        val elapsed = System.currentTimeMillis() - startedAt
        val ranked = fresh()
        val winner = Ranker.clearWinner(ranked)
        // Ein Sieger muss zwei Sekunden lang vorn bleiben, Seiten laden ihre Videos nacheinander.
        if (winner != null && elapsed > 2500) {
            if (candidate?.let { it.frame == winner.frame && it.id == winner.id } == true) return play(winner)
        }
        candidate = winner
        val asking = gate || hostOf(browser.webView?.url).startsWith("consent.")
        if (winner == null && asking && browser.finished && elapsed > 4000) {
            if (human && way?.referer == null) {
                // Der eingebettete Player vom iPhone braucht die geprüfte Seite nicht.
                val embed = ways.firstOrNull { it.referer != null }
                if (embed != null) {
                    ways.remove(embed)
                    ways.addFirst(Way(request!!.url, store.adBlock(site), store.desktop(site), "Zurück zu $site"))
                    store.setPlain(site)
                    return load(embed)
                }
                if (!store.plain(site)) {
                    store.setPlain(site)
                    return load(Way(request!!.url, store.adBlock(site), false, "Lade $site für die Prüfung neu"))
                }
            }
            showPage("Die Seite fragt zuerst etwas, zum Beispiel Alter, Cookies oder „Ich bin ein Mensch“. Bestätige es mit dem Zeiger, danach sucht die App weiter.", pickUp = true)
            awaitingGate = true
            return
        }
        if (winner == null && browser.finished && ((elapsed > 5000 && clicks == 0) || (elapsed > 10_000 && clicks == 1))) {
            clicks++
            browser.settle()
            browser.clickPlay(buttons = clicks == 2)
        }
        // Langsame Fernseher und schwere Seiten: Die Frist läuft erst, wenn die Seite geladen ist.
        if (elapsed < 60_000 && (!browser.finished || System.currentTimeMillis() - finishedAt < 13_000)) return
        // Läuft gerade Werbung, kommt das eigentliche Video erst danach.
        if (elapsed < 90_000 && ranked.none { !it.video.isShort && !it.video.linked && it.video.playing } &&
            ranked.any { it.video.isShort && it.video.playing && !it.video.loop && !it.video.linked && it.video.area > 0.05 }) {
            v<TextView>(R.id.loadingText).text = "Warte auf das Ende der Werbung"
            return
        }
        val last = Ranker.clearWinner(ranked, lastChance = true)
        if (last == null && ranked.none { !it.video.linked } && spent.isEmpty() && tryAnotherWay()) return
        when {
            last != null -> play(last)
            ranked.isNotEmpty() -> { pickUpPlaying = false; setMode(Mode.PAGE); showList() }
            spent.isNotEmpty() -> showPage("Nach dem kurzen Clip kam kein weiteres Video. Starte es mit dem Zeiger, dann geht es ins Vollbild.", pickUp = true)
            else -> showPage("Kein Video gefunden. Starte es mit dem Zeiger, dann geht es ins Vollbild.", pickUp = true)
        }
    }

    private class Way(val url: String, val adBlock: Boolean, val desktop: Boolean, val text: String, val referer: String? = null)

    /** Weitere Versuche, falls auf der Seite kein Video zu finden ist. */
    private fun otherWays(r: PlayRequest): List<Way> {
        val block = store.adBlock(site)
        val desktop = store.desktop(site)
        return listOfNotNull(
            r.embed?.let { Way(it, block, desktop, "Öffne den eingebetteten Player", DirectPlayer.originOf(r.url)) },
            if (block) Way(r.url, false, desktop, "Nächster Versuch ohne Werbeblocker") else null,
            if (store.plain(site)) null else Way(r.url, block, !desktop, "Letzter Versuch mit der ${if (desktop) "Mobil" else "Computer"}-Version"),
        )
    }

    private fun tryAnotherWay(): Boolean {
        while (true) {
            val way = ways.removeFirstOrNull() ?: return false
            if (!way.adBlock && browser.adBlock && !browser.hasBlocked()) continue
            load(way)
            return true
        }
    }

    private fun load(way: Way) {
        this.way = way
        v<TextView>(R.id.loadingText).text = way.text
        gate = false
        resetSearch()
        human = false
        browser.load(way.url, way.adBlock, way.desktop && !store.plain(site), way.referer, store.plain(site))
    }

    /** Die Webseite laden und das Video dort suchen. */
    private fun openPage(r: PlayRequest) {
        stopDirect()
        if (!Browser.supported()) {
            return showHome("Bitte „Android System WebView“ aktualisieren", "Die Version auf diesem Fernseher ist zu alt. Du findest das Update im Play Store.")
        }
        current = null
        awaitingGate = false
        spent.clear()
        setMode(Mode.LOADING)
        ways.clear()
        ways += otherWays(r)
        load(Way(r.url, store.adBlock(site), store.desktop(site), "Suche das Video auf $site"))
    }

    private fun stopDirect() {
        direct?.release()
        direct = null
    }

    override fun onDirectReady() {
        levels = emptyList()
        height = 0
        stuckSince = 0
        setMode(Mode.PLAYING)
        showBar()
    }

    override fun onDirectState(state: PlayState) = onState(state)

    override fun onDirectFailed() {
        direct = null
        request?.let(::openPage)
    }

    private fun play(video: Video, byUser: Boolean = false) {
        chosenByUser = byUser
        val hint = request?.takeIf { it.position > 0 }
        current = video
        way?.takeIf { it.referer == null && !video.isShort }?.let {
            // Dieser Weg hat funktioniert. Beim nächsten Mal gleich so laden.
            store.setAdBlock(site, it.adBlock)
            store.setDesktop(site, it.desktop)
        }
        browser.settle()
        playSince = System.currentTimeMillis()
        kicks = 0
        browser.select(video, hint)
        levels = emptyList()
        height = 0
        stuckSince = 0
        endedSince = 0
        setMode(Mode.PLAYING)
        showBar()
    }

    private fun showPage(message: String?, pickUp: Boolean) {
        browser.release()
        browser.settle()
        current = null
        pickUpPlaying = pickUp
        awaitingGate = false
        setMode(Mode.PAGE)
        message?.let(::toast)
    }

    private fun setMode(m: Mode) {
        endSeek()
        landing = -1.0
        length = -1.0
        mode = m
        v<View>(R.id.home).show(m == Mode.HOME)
        v<View>(R.id.settings).show(m == Mode.SETTINGS)
        v<View>(R.id.loading).show(m == Mode.LOADING)
        v<View>(R.id.cursor).show(m == Mode.PAGE)
        v<View>(R.id.web).visibility = if (m == Mode.HOME || m == Mode.SETTINGS) View.INVISIBLE else View.VISIBLE
        v<View>(R.id.bar).show(false)
        v<View>(R.id.list).show(false)
    }

    private fun View.show(on: Boolean) { visibility = if (on) View.VISIBLE else View.GONE }

    private fun goHome(title: String = "Bereit", message: String? = null) {
        stopDirect()
        browser.destroy()
        request = null
        current = null
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        showHome(title, message)
    }

    // ---- Startseite ----

    private fun showHome(title: String = "Bereit", message: String? = null) {
        setMode(Mode.HOME)
        v<TextView>(R.id.title).text = title
        v<TextView>(R.id.message).text = message
            ?: "Starte das Video kurz in Safari. Tippe auf „Teilen“ und dann auf „An TV senden“."
        refreshHome()
        v<Button>(R.id.openSettings).requestFocus()
    }

    private fun refreshHome() {
        v<TextView>(R.id.hint).text = when {
            address().isEmpty() -> "Der Fernseher ist nicht mit dem Netzwerk verbunden."
            server == null -> "Der Empfang ließ sich nicht starten. Öffne die App noch einmal."
            update != null -> "Version ${update?.version} ist da. Du findest sie in den Einstellungen."
            !store.used -> "Zum ersten Mal hier? Verbinde dein iPhone in den Einstellungen."
            else -> ""
        }
    }

    // ---- Einstellungen ----

    private enum class Section(val label: String) {
        PAIR("iPhone verbinden"), UPDATE("Updates")
    }

    private var section = Section.PAIR

    private fun showSettings(focus: Section) {
        setMode(Mode.SETTINGS)
        val rows = v<LinearLayout>(R.id.settingsRows)
        rows.removeAllViews()
        for (s in Section.entries) row(rows, s.label, "") { onSectionClicked(s) }.setOnFocusChangeListener { _, on -> if (on) showDetail(s) }
        showDetail(focus)
        rows.getChildAt(focus.ordinal).requestFocus()
    }

    private fun showDetail(s: Section) {
        section = s
        v<View>(R.id.pair).show(s == Section.PAIR)
        val (title, text, action) = when (s) {
            Section.PAIR -> Triple(
                "iPhone verbinden",
                "Scanne den Code mit der iPhone-Kamera und folge der Anleitung auf dem iPhone. Das ist nur einmal nötig. Beide Geräte müssen im selben WLAN sein.", "",
            )
            Section.UPDATE -> Triple(
                "Updates",
                "Installiert ist Version ${BuildConfig.VERSION_NAME}." + (update?.let { "\nVersion ${it.version} ist verfügbar." } ?: ""),
                downloading ?: update?.let { "OK: Version ${it.version} installieren" } ?: "OK: Nach Updates suchen",
            )
        }
        v<TextView>(R.id.detailTitle).text = title
        v<TextView>(R.id.detailText).text = text
        v<TextView>(R.id.detailAction).text = action
        if (s == Section.PAIR) showPairing()
    }

    private fun onSectionClicked(s: Section) {
        if (s == Section.UPDATE) onUpdateClicked()
    }

    /** Nach Netzwerkwechsel, neuem Code oder Update-Prüfung. */
    private fun refresh() {
        if (mode == Mode.HOME) refreshHome()
        if (mode == Mode.SETTINGS) showDetail(section)
    }

    private fun showPairing() {
        val address = address()
        val code = v<TextView>(R.id.code)
        val label = v<TextView>(R.id.address)
        val qr = v<ImageView>(R.id.qr)
        val ready = address.isNotEmpty() && server != null
        qr.show(ready)
        if (!ready) {
            code.text = if (address.isEmpty()) "Kein Netzwerk" else "Nicht erreichbar"
            label.text = if (address.isEmpty()) "Verbinde zuerst den Fernseher" else "Öffne die App noch einmal"
            return
        }
        code.text = pairing.code.chunked(3).joinToString(" ")
        label.text = "$address:$PORT"
        qr.setImageBitmap(qrCode("http://$address:$PORT/?code=${pairing.code}"))
    }

    private fun address(): String = runCatching {
        NetworkInterface.getNetworkInterfaces().asSequence()
            .filter { it.isUp && !it.isLoopback }
            .sortedBy { if (it.name.startsWith("eth") || it.name.startsWith("wlan")) 0 else 1 }
            .flatMap { it.inetAddresses.asSequence() }
            .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }?.hostAddress
    }.getOrNull().orEmpty()

    private fun qrCode(text: String): Bitmap {
        val size = 440
        val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, mapOf(EncodeHintType.MARGIN to 2))
        val pixels = IntArray(size * size) { if (m.get(it % size, it / size)) Color.BLACK else Color.WHITE }
        return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.RGB_565)
    }

    // ---- Wiedergabeleiste und Liste ----

    private val hideBar = Runnable { v<View>(R.id.bar).show(false) }

    private fun showBar() {
        if (mode != Mode.PLAYING) return
        v<View>(R.id.bar).show(true)
        ui.removeCallbacks(hideBar)
        ui.postDelayed(hideBar, 4000)
    }

    private fun showList() {
        val rows = v<LinearLayout>(R.id.rows)
        rows.removeAllViews()
        v<TextView>(R.id.listTitle).text = "Welches Video?"
        ranked().take(8).forEachIndexed { i, r ->
            val running = current?.let { it.frame == r.video.frame && it.id == r.video.id } == true
            val note = if (running) "läuft gerade" else if (i == 0) "empfohlen" else ""
            row(rows, "${i + 1}   ${describe(r.video)}", note) {
                store.rememberPlayer(site, r.video.signature)
                // Beim Wechsel gehört die Position vom iPhone nicht zum neuen Video.
                if (current != null && !Ranker.matchesHint(r.video, request)) request = request?.copy(position = 0.0)
                play(r.video, byUser = true)
            }
        }
        if (direct != null) {
            row(rows, "Dieses Video", "läuft gerade") { hideList() }
        } else if (rows.childCount == 0) row(rows, "Keine Videos gefunden", "") { hideList() }
        if ((current != null || direct != null) && levels.size > 1) row(rows, "Qualität ändern", if (height > 0) "jetzt ${height}p" else "") { showQualities() }
        val link = ProviderApps.youtubeLink(browser.webView?.url ?: request?.url.orEmpty(), if (current != null) position else 0.0)
        if (link != null && packageManager.getLeanbackLaunchIntentForPackage(ProviderApps.YOUTUBE) != null) {
            row(rows, "In der YouTube-App öffnen", "bis 4K") {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(link)).setPackage(ProviderApps.YOUTUBE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { startActivity(intent) }.onSuccess { goHome() }.onFailure { toast("Die YouTube-App lässt sich nicht öffnen.") }
            }
        }
        if (direct != null) {
            row(rows, "Falsches Video? Webseite öffnen", "sucht das Video dort") { request?.let(::openPage) }
            v<View>(R.id.bar).show(false)
            v<View>(R.id.list).show(true)
            rows.getChildAt(0).requestFocus()
            return
        }
        row(rows, "Webseite anzeigen", "") { showPage(null, pickUp = false) }
        val on = store.adBlock(site)
        row(rows, if (on) "Werbeblocker hier ausschalten" else "Werbeblocker hier einschalten", "lädt die Seite neu") {
            store.setAdBlock(site, !on)
            open(PlayRequest(browser.webView?.url ?: request?.url ?: return@row), useDirect = false)
        }
        val desktop = browser.desktop
        row(rows, if (desktop) "Mobile Version laden" else "Computer-Version laden", "lädt die Seite neu") {
            store.setDesktop(site, !desktop)
            open(request ?: return@row, useDirect = false)
        }
        row(rows, "Technische Details", "hilft bei der Fehlersuche") {
            browser.diagnose { text ->
                if (!isFinishing) AlertDialog.Builder(this).setTitle("Technische Details").setMessage(text).setPositiveButton("Schließen", null).show()
            }
        }
        v<View>(R.id.bar).show(false)
        v<View>(R.id.list).show(true)
        rows.getChildAt(0).requestFocus()
    }

    private fun showQualities() {
        val rows = v<LinearLayout>(R.id.rows)
        rows.removeAllViews()
        v<TextView>(R.id.listTitle).text = "Welche Qualität?"
        levels.forEach { h ->
            row(rows, "${h}p", if (h == height) "läuft gerade" else "") {
                direct?.quality(h) ?: browser.quality(h)
                hideList()
                showBar()
            }
        }
        rows.getChildAt(0)?.requestFocus()
    }

    private fun hideList() = v<View>(R.id.list).show(false)

    private fun row(parent: LinearLayout, text: String, note: String, action: () -> Unit): Button {
        val b = Button(this).apply {
            this.text = if (note.isEmpty()) text else "$text\n$note"
            isAllCaps = false
            isFocusableInTouchMode = true
            textSize = 18f
            gravity = android.view.Gravity.CENTER_VERTICAL or android.view.Gravity.START
            setBackgroundResource(R.drawable.row)
            setTextColor(getColorStateList(R.color.row_text))
            stateListAnimator = null
            val p = (16 * resources.displayMetrics.density).toInt()
            setPadding(p, p / 2, p, p / 2)
            setOnClickListener { action() }
        }
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.bottomMargin = (8 * resources.displayMetrics.density).toInt()
        parent.addView(b, lp)
        return b
    }

    private fun describe(video: Video): String {
        val length = when {
            video.duration == Double.POSITIVE_INFINITY -> "Livestream"
            video.duration > 0 -> clock(video.duration)
            else -> "Länge unbekannt"
        }
        return if (video.height > 0) "$length   ${video.height}p" else length
    }

    // ---- Meldungen aus der Seite ----

    override fun onPageStarted() {
        gate = false
        if (mode == Mode.PLAYING || awaitingGate) setMode(Mode.LOADING)
        awaitingGate = false
        if (mode == Mode.LOADING) resetSearch()
    }

    override fun onPageFinished() { finishedAt = System.currentTimeMillis() }

    override fun onGate(on: Boolean, human: Boolean) {
        gate = on
        this.human = human
        if (on || !awaitingGate || mode != Mode.PAGE) return
        awaitingGate = false
        finishedAt = System.currentTimeMillis()
        setMode(Mode.LOADING)
        resetSearch()
    }

    override fun onVideos(videos: List<Video>) {
        if (mode != Mode.PAGE || !pickUpPlaying || v<View>(R.id.list).visibility == View.VISIBLE) return
        videos.filter { it.playing && !it.linked && !it.isShort && it.area > 0.1 && (!it.muted || it.duration >= 60) }.maxByOrNull { it.area }?.let { play(it) }
    }

    override fun onState(state: PlayState) {
        if (mode != Mode.PLAYING) return
        // Erst wenn die Position vom iPhone erreicht ist, ist sie verbraucht. Vorher kann der Player noch wechseln.
        request?.let { if (it.position > 0 && state.position >= it.position) request = it.copy(position = 0.0) }
        length = state.duration
        if (landing >= 0 && (kotlin.math.abs(state.position - landing) < 5 || SystemClock.uptimeMillis() > landingUntil)) landing = -1.0
        position = if (landing >= 0) landing else state.position
        levels = state.levels
        height = state.height
        val live = state.duration == Double.POSITIVE_INFINITY
        val status = when { state.ended -> "Zu Ende"; state.paused -> "Pause"; state.waiting -> "Lädt"; else -> "" }
        if (!scrubber.active) v<TextView>(R.id.time).text = listOf(
            if (live) "Livestream" else "${clock(position)} / ${clock(state.duration)}",
            if (state.height > 0) "${state.height}p" else "", status,
        ).filter { it.isNotEmpty() }.joinToString("     ")
        if (!scrubber.active) v<ProgressBar>(R.id.progress).progress = if (live || state.duration <= 0) 0 else (position / state.duration * 1000).toInt()
        if (state.paused || state.ended) showBar()

        val now = System.currentTimeMillis()
        if (!state.waiting) stuckSince = 0 else if (stuckSince == 0L) stuckSince = now
        val stuck = stuckSince != 0L && now - stuckSince > 25_000
        if (direct == null) {
            if (!state.paused && !state.waiting) kicks = 9
            else if ((kicks == 0 && now - playSince > 3000) || (kicks == 1 && now - playSince > 7000)) browser.kick(buttons = kicks++ == 1)
        }
        if (leaveShortClip(state, now)) return
        if (state.error == 0 && !stuck) return
        if (state.drm) {
            val provider = request?.let { ProviderApps.forUrl(it.url) }?.name ?: "des Anbieters"
            return goHome("Kopiergeschützt", "Der Anbieter gibt das Video für diesen Fernseher nur in seiner App frei. Installiere die App $provider aus dem Play Store und sende das Video noch einmal.")
        }
        if (direct != null) { request?.let(::openPage); return }
        showPage(
            if (stuck) "Das Video lädt nicht weiter. Hier ist die Seite." else "Der Fernseher kann dieses Video nicht abspielen. Hier ist die Seite.",
            pickUp = false,
        )
    }

    /** Läuft nur ein kurzer Clip, wartet die App auf das richtige Video und wechselt dann dorthin. */
    private fun leaveShortClip(state: PlayState, now: Long): Boolean {
        val shown = current ?: return false
        val clip = browser.videos().firstOrNull { it.frame == shown.frame && it.id == shown.id } ?: return false
        if (!clip.isShort || chosenByUser) return false
        val better = Ranker.clearWinner(fresh().filter { it.video.id != clip.id || it.video.frame != clip.frame })
        if (better != null && !better.isShort) {
            play(better)
            return true
        }
        if (!state.ended && state.error == 0) { endedSince = 0; return false }
        if (endedSince == 0L) endedSince = now
        if (now - endedSince < 3000) return true
        spent += clipKey(clip)
        browser.release()
        current = null
        finishedAt = now
        setMode(Mode.LOADING)
        resetSearch()
        return true
    }

    override fun onVideoLost() {
        // Viele Player tauschen das Element nach der Werbung aus. Dann neu suchen.
        if (mode != Mode.PLAYING) return
        current = null
        setMode(Mode.LOADING)
        resetSearch()
    }

    override fun onLoadError() = goHome("Seite nicht erreichbar", "Prüfe die Internetverbindung des Fernsehers und sende die Seite noch einmal.")

    override fun onCrashed() = goHome("Die Seite ist abgestürzt", "Sende sie noch einmal. Hilft das nicht, ist sie zu groß für diesen Fernseher.")

    override fun onLeaveSite(url: String, byUser: Boolean) {
        if (mode != Mode.PAGE || !byUser) return
        AlertDialog.Builder(this)
            .setTitle("Zu ${Sites.siteOf(hostOf(url))} wechseln?")
            .setMessage("Oft ist das Werbung. Für eine Anmeldung kann es nötig sein.")
            .setNegativeButton("Hier bleiben", null)
            .setPositiveButton("Wechseln") { _, _ -> browser.openAnyway(url) }
            .show().getButton(AlertDialog.BUTTON_NEGATIVE).requestFocus()
    }

    // ---- Fernbedienung ----

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val down = e.action == KeyEvent.ACTION_DOWN
        val listOpen = v<View>(R.id.list).visibility == View.VISIBLE
        if (e.keyCode == KeyEvent.KEYCODE_BACK) {
            if (mode == Mode.HOME) return super.dispatchKeyEvent(e)
            if (e.action == KeyEvent.ACTION_UP && !e.isCanceled) back(listOpen)
            return true
        }
        if (listOpen || mode == Mode.HOME || mode == Mode.SETTINGS || mode == Mode.LOADING) return super.dispatchKeyEvent(e)
        if (e.keyCode == KeyEvent.KEYCODE_MENU) { if (down) showList(); return true }
        val handled = if (mode == Mode.PLAYING) playingKey(e, down) else pageKey(e, down)
        return handled || super.dispatchKeyEvent(e)
    }

    private fun back(listOpen: Boolean) {
        when {
            mode == Mode.HOME -> {}
            listOpen -> hideList()
            scrubber.active -> cancelSeek()
            browser.inFullscreen -> browser.exitFullscreen()
            else -> goHome()
        }
    }

    private fun playingKey(e: KeyEvent, down: Boolean): Boolean {
        // Jede andere Taste beendet das Spulen an der gezeigten Stelle.
        if (down && scrubber.active && e.keyCode !in SEEK_KEYS) {
            commitSeek()
            if (e.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || e.keyCode == KeyEvent.KEYCODE_ENTER) return true
        }
        when (e.keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_SPACE ->
                if (down && e.repeatCount == 0) direct?.toggle() ?: browser.toggle()
            KeyEvent.KEYCODE_MEDIA_PLAY -> if (down) direct?.play() ?: browser.play()
            KeyEvent.KEYCODE_MEDIA_PAUSE -> if (down) direct?.pause() ?: browser.pause()
            KeyEvent.KEYCODE_MEDIA_STOP -> if (down) { goHome(); return true }
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND -> seekKey(e, down, -1)
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> seekKey(e, down, 1)
            KeyEvent.KEYCODE_DPAD_UP -> {}
            KeyEvent.KEYCODE_DPAD_DOWN -> { if (down) showList(); return true }
            else -> return false
        }
        showBar()
        return true
    }

    // ---- Spulen ----

    private val scrubber = Scrubber()
    private var length = -1.0
    /** Bis das Video an der neuen Stelle ist, zeigt die Leiste schon das Ziel. */
    private var landing = -1.0
    private var landingUntil = 0L

    private fun seekKey(e: KeyEvent, down: Boolean, direction: Int) {
        if (length <= 0 || length == Double.POSITIVE_INFINITY) {
            // Livestream: Es gibt keine Leiste, also nur springen.
            if (down) direct?.seek(direction * 10) ?: browser.seek(direction * 10)
            return
        }
        val now = SystemClock.uptimeMillis()
        if (down && e.repeatCount == 0) {
            ui.removeCallbacks(commit)
            scrubber.press(direction, if (landing >= 0) landing else position, length, now)
            ui.removeCallbacks(scrub)
            ui.post(scrub)
        } else if (!down) {
            scrubber.release()
            ui.removeCallbacks(scrub)
            // Nach kurzem Tippen etwas warten, damit mehrere Sprünge zusammenzählen.
            if (scrubber.held) commitSeek() else ui.postDelayed(commit, 500)
        }
    }

    private val commit = Runnable { commitSeek() }

    private val scrub = object : Runnable {
        override fun run() {
            if (!scrubber.active || !scrubber.pressed || mode != Mode.PLAYING) return
            val before = scrubber.held
            scrubber.tick(SystemClock.uptimeMillis())
            if (scrubber.held && !before) direct?.pause() ?: browser.pause()
            showSeek()
            showBar()
            ui.postDelayed(this, 40)
        }
    }

    private fun showSeek() {
        val bubble = v<TextView>(R.id.seekTime)
        val bar = v<ProgressBar>(R.id.progress)
        val part = (scrubber.target / length).coerceIn(0.0, 1.0)
        bubble.text = clock(scrubber.target)
        bubble.visibility = View.VISIBLE
        bubble.translationX = (part * bar.width - bubble.width / 2f).toFloat().coerceIn(0f, maxOf(0f, (bar.width - bubble.width).toFloat()))
        bar.progress = (part * 1000).toInt()
        v<TextView>(R.id.time).text = "${clock(scrubber.target)} / ${clock(length)}"
    }

    private fun commitSeek() {
        if (!scrubber.active) return
        val held = scrubber.held
        landing = scrubber.target
        landingUntil = SystemClock.uptimeMillis() + 5000
        endSeek()
        direct?.seekTo(landing) ?: browser.seekTo(landing)
        if (held) direct?.play() ?: browser.play()
        showBar()
    }

    private fun endSeek() {
        scrubber.stop()
        ui.removeCallbacks(commit)
        ui.removeCallbacks(scrub)
        v<View>(R.id.seekTime).visibility = View.GONE
    }

    /** Zurück während des Spulens: an der alten Stelle weiter. */
    private fun cancelSeek() {
        val held = scrubber.held
        endSeek()
        if (held) direct?.play() ?: browser.play()
    }

    private fun pageKey(e: KeyEvent, down: Boolean): Boolean {
        val page: View = browser.webView ?: return false
        val cursor = v<CursorView>(R.id.cursor)
        when (e.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> if (down) cursor.move(-1, 0, e.repeatCount, page)
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (down) cursor.move(1, 0, e.repeatCount, page)
            KeyEvent.KEYCODE_DPAD_UP -> if (down) cursor.move(0, -1, e.repeatCount, page)
            KeyEvent.KEYCODE_DPAD_DOWN -> if (down) cursor.move(0, 1, e.repeatCount, page)
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> when {
                down && e.repeatCount == 0 -> okHeld = false
                down && e.repeatCount > 0 && !okHeld -> { okHeld = true; showList() }
                !down && !okHeld -> { page.requestFocus(); cursor.click(page) }
            }
            else -> return false
        }
        return true
    }

    // ---- Updates ----

    private val updater = Updater(BuildConfig.GITHUB_REPO, BuildConfig.VERSION_NAME)

    private fun checkForUpdate(silent: Boolean) {
        if (BuildConfig.GITHUB_REPO.isEmpty()) return
        thread {
            val result = runCatching { updater.check() }
            ui.post {
                if (isDestroyed) return@post
                update = result.getOrNull()
                refresh()
                if (silent) return@post
                if (result.isFailure) toast("GitHub ist gerade nicht erreichbar. Versuche es später noch einmal.")
                else if (update == null) toast("Du hast die neueste Version.")
            }
        }
    }

    private fun onUpdateClicked() {
        if (downloading != null) return
        val u = update ?: return checkForUpdate(silent = false)
        if (Build.VERSION.SDK_INT >= 26 && !packageManager.canRequestPackageInstalls()) {
            toast("Erlaube „An TV senden“, Apps zu installieren. Drücke danach hier noch einmal OK.")
            val direct = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName"))
            runCatching { startActivity(direct) }.onFailure {
                runCatching { startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS)) }
            }
            return
        }
        downloading = "Lädt Version ${u.version}"
        refresh()
        val file = File(cacheDir, "updates/an-tv-senden.apk")
        thread {
            val result = runCatching { updater.download(u, file) { p -> ui.post { if (downloading != null) { downloading = "Lädt Version ${u.version}: $p %"; refresh() } } } }
            ui.post {
                if (isDestroyed) return@post
                downloading = null
                refresh()
                result.onSuccess { install(file) }.onFailure { toast("Update nicht geladen: ${it.message}") }
            }
        }
    }

    private fun install(file: File) {
        val uri = FileProvider.getUriForFile(this, "$packageName.files", file)
        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        runCatching { startActivity(intent) }.onFailure { toast("Der Fernseher kann die Installation nicht öffnen.") }
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    companion object {
        const val PORT = 8099
        private val SEEK_KEYS = setOf(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD)

        fun clock(seconds: Double): String {
            if (!seconds.isFinite() || seconds < 0) return "--:--"
            val s = seconds.toInt()
            return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
        }
    }
}
