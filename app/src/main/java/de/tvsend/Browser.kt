package de.tvsend

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Message
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.UserAgentMetadata
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONObject

data class PlayState(
    val position: Double, val duration: Double, val paused: Boolean, val waiting: Boolean,
    val ended: Boolean, val error: Int, val drm: Boolean, val height: Int, val levels: List<Int>,
)

/** Die WebView samt Verbindung zu inject.js in allen Frames. Nur auf dem Hauptthread benutzen. */
class Browser(
    private val activity: Activity,
    private val container: ViewGroup,
    private val blocker: () -> AdBlocker?,
    private val listener: Listener,
) {
    interface Listener {
        fun onPageStarted()
        fun onPageFinished()
        fun onVideos(videos: List<Video>)
        fun onState(state: PlayState)
        fun onVideoLost()
        /** Eine Abfrage liegt über der Seite oder ist verschwunden. */
        fun onGate(on: Boolean, human: Boolean)
        fun onLoadError()
        fun onCrashed()
        /** Eine andere Website will übernehmen. */
        fun onLeaveSite(url: String, byUser: Boolean)
    }

    private class Frame(val proxy: JavaScriptReplyProxy) { var videos = emptyList<Video>(); var seen = 0L }

    private val frames = LinkedHashMap<String, Frame>()
    private var selectedFrame: String? = null
    private val diag = mutableListOf<String>()
    private val blocked = LinkedHashSet<String>()
    var adBlock = true
        private set
    var desktop = false
        private set
    private var settled = false
    private var allowOnce: String? = null
    private var customView: View? = null
    private var customCallback: WebChromeClient.CustomViewCallback? = null
    @Volatile private var pageHost = ""

    /** Die Seite ist fertig geladen. */
    var finished = false
        private set
    var webView: WebView? = null
        private set
    val inFullscreen get() = customView != null

    @SuppressLint("SetJavaScriptEnabled")
    fun load(address: String, useAdBlock: Boolean, useDesktop: Boolean, referer: String? = null, plain: Boolean = false) {
        val url = if (useDesktop) Sites.desktopUrl(address) else address
        desktop = useDesktop
        destroy()
        adBlock = useAdBlock
        settled = false
        finished = false
        pageHost = hostOf(url)
        if (BuildConfig.DEBUG) WebView.setWebContentsDebuggingEnabled(true)
        val web = WebView(activity)
        webView = web
        web.setBackgroundColor(Color.BLACK)
        web.isFocusableInTouchMode = true
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            useWideViewPort = true
            loadWithOverviewMode = true
            // Mehrere Fenster an und onCreateWindow = false: Pop-ups laufen ins Leere.
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = false
            allowFileAccess = false
            allowContentAccess = false
            // Prüfungen wie „Ich bin ein Mensch“ scheitern an einer veränderten Browserkennung.
            if (!plain) userAgentString = userAgentString.replace("; wv", "").replace(Regex("Version/\\S+ "), "")
            if (useDesktop) userAgentString = userAgentString.replaceFirst(Regex("\\([^)]*\\)"), "(X11; Linux x86_64)").replace(" Mobile ", " ")
        }
        if (useDesktop && WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) runCatching {
            val m = UserAgentMetadata.Builder(WebSettingsCompat.getUserAgentMetadata(web.settings)).setMobile(false).setPlatform("Linux").setModel("")
            WebSettingsCompat.setUserAgentMetadata(web.settings, m.build())
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)
        web.webViewClient = client
        web.webChromeClient = chrome
        WebViewCompat.addWebMessageListener(web, "tvBridge", setOf("*")) { _, message, _, isMainFrame, proxy ->
            message.data?.let { onMessage(it, proxy, isMainFrame) }
        }
        val script = activity.assets.open("inject.js").bufferedReader().readText()
            .let { if (plain) it.replace("var PLAIN = false", "var PLAIN = true") else it }
        WebViewCompat.addDocumentStartJavaScript(web, script, setOf("*"))
        container.addView(web, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        if (referer == null) web.loadUrl(url) else web.loadUrl(url, mapOf("Referer" to referer))
    }

    fun openAnyway(url: String) { allowOnce = url; settled = false; webView?.loadUrl(url) }

    fun videos(): List<Video> {
        val now = System.currentTimeMillis()
        return frames.values.filter { now - it.seen < 5000 }.flatMap { it.videos }
    }

    fun select(video: Video, hint: PlayRequest?) {
        val target = frames[video.frame] ?: return listener.onVideoLost()
        if (selectedFrame != null && selectedFrame != video.frame) send(frames[selectedFrame], "release")
        selectedFrame = video.frame
        frames.forEach { (id, f) -> if (id != video.frame) send(f, "quiet") }
        val c = JSONObject().put("cmd", "select").put("id", video.id)
            .put("position", hint?.position ?: 0.0).put("duration", hint?.duration ?: 0.0)
        target.proxy.postMessage(c.toString())
    }

    fun release() { selectedFrame = null; frames.values.forEach { send(it, "release") } }
    fun toggle() = send(frames[selectedFrame], "toggle")
    fun play() = send(frames[selectedFrame], "play")
    fun pause() = send(frames[selectedFrame], "pause")
    fun seek(by: Int) { frames[selectedFrame]?.proxy?.postMessage(JSONObject().put("cmd", "seek").put("by", by).toString()) }
    fun seekTo(seconds: Double) { frames[selectedFrame]?.proxy?.postMessage(JSONObject().put("cmd", "seek").put("to", seconds).toString()) }
    fun quality(height: Int) { frames[selectedFrame]?.proxy?.postMessage(JSONObject().put("cmd", "quality").put("height", height).toString()) }
    fun clickPlay(buttons: Boolean) {
        val c = JSONObject().put("cmd", "clickPlay").put("buttons", buttons).toString()
        frames.values.forEach { it.proxy.postMessage(c) }
    }

    /** Das gewählte Video läuft nicht an: erst echt antippen (es füllt den Bildschirm), dann den Startknopf drücken. */
    fun kick(buttons: Boolean) {
        val web = webView ?: return
        if (buttons) frames[selectedFrame]?.proxy?.postMessage(JSONObject().put("cmd", "clickPlay").put("buttons", true).toString())
        else CursorView.tap(web, web.width / 2f, web.height / 2f)
    }

    fun hasBlocked() = synchronized(blocked) { blocked.isNotEmpty() }

    /** Technischer Zustand der Seite für die Fehlersuche. Enthält nur Servernamen, keine Adressen. */
    fun diagnose(done: (String) -> Unit) {
        diag.clear()
        frames.values.forEach { send(it, "diag") }
        container.postDelayed({
            val version = WebViewCompat.getCurrentWebViewPackage(activity)?.versionName ?: "?"
            val stopped = synchronized(blocked) { blocked.toList() }.takeLast(12)
            done((listOf("App ${BuildConfig.VERSION_NAME}, WebView $version, ${if (finished) "geladen" else "lädt noch"}, Frames: ${frames.size}, ${if (desktop) "Computer" else "Mobil"}-Version, Blocker ${if (adBlock) "an" else "aus"}") + diag +
                "Blockiert: ${stopped.joinToString(", ").ifEmpty { "nichts" }}").joinToString("\n"))
        }, 1500)
    }

    /** Ab jetzt gelten Wechsel zu fremden Seiten als Werbung. */
    fun settle() { settled = true }

    fun exitFullscreen() {
        customView?.let(container::removeView)
        customView = null
        customCallback?.onCustomViewHidden()
        customCallback = null
    }

    fun destroy() {
        exitFullscreen()
        frames.clear()
        synchronized(blocked) { blocked.clear() }
        selectedFrame = null
        webView?.let { container.removeView(it); it.stopLoading(); it.destroy() }
        webView = null
        CookieManager.getInstance().flush()
    }

    private fun send(frame: Frame?, cmd: String) { frame?.proxy?.postMessage("""{"cmd":"$cmd"}""") }

    private fun onMessage(data: String, proxy: JavaScriptReplyProxy, isMainFrame: Boolean) {
        val m = runCatching { JSONObject(data) }.getOrNull() ?: return
        val id = m.optString("frame")
        // Das Skript meldet sich oft schon vor onPageStarted. Deshalb beginnt hier die neue Seite.
        if (isMainFrame && m.optString("type") == "hello") { frames.clear(); selectedFrame = null }
        val frame = frames.getOrPut(id) { Frame(proxy) }
        when (m.optString("type")) {
            "hello" -> if (selectedFrame != null) send(frame, "quiet")
            "videos" -> {
                val list = m.getJSONArray("videos")
                frame.seen = System.currentTimeMillis()
                frame.videos = List(list.length()) { i ->
                    val v = list.getJSONObject(i)
                    Video(
                        frame = id, id = v.getInt("id"), src = v.optString("src"), duration = seconds(v),
                        area = v.optDouble("area", 0.0), muted = v.optBoolean("muted"), loop = v.optBoolean("loop"),
                        playing = v.optBoolean("playing"), height = v.optInt("height"), signature = v.optString("signature"), linked = v.optBoolean("linked"),
                    )
                }
                listener.onVideos(videos())
            }
            "state" -> if (id == selectedFrame) listener.onState(
                PlayState(
                    m.optDouble("position", 0.0), seconds(m), m.optBoolean("paused"), m.optBoolean("waiting"),
                    m.optBoolean("ended"), m.optInt("error"), m.optBoolean("drm"), m.optInt("height"),
                    m.optJSONArray("levels")?.let { a -> List(a.length()) { a.optInt(it) } }.orEmpty(),
                ),
            )
            "gate" -> if (isMainFrame) listener.onGate(m.optBoolean("on"), m.optBoolean("human"))
            "tap" -> if (isMainFrame) webView?.let {
                CursorView.tap(it, (m.optDouble("x") * it.width).toFloat(), (m.optDouble("y") * it.height).toFloat())
            }
            "diag" -> diag += m.optString("text")
            "lost" -> if (id == selectedFrame) { selectedFrame = null; release(); listener.onVideoLost() }
        }
    }

    private fun seconds(o: JSONObject) =
        if (o.optString("duration") == "live") Double.POSITIVE_INFINITY else o.optDouble("duration", -1.0)

    private val client = object : WebViewClient() {
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            if (!adBlock || request.isForMainFrame) return null
            val host = request.url.host ?: return null
            if (Sites.sameSite(host, pageHost)) return null
            if (blocker()?.blocks(host) != true) return null
            synchronized(blocked) { blocked += host }
            return WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), "".byteInputStream())
        }

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val scheme = request.url.scheme?.lowercase()
            if (scheme != "http" && scheme != "https") return true
            if (!request.isForMainFrame) return false
            val url = request.url.toString()
            // Weiterleitungen gehören beim ersten Laden dazu (z. B. Kurzlinks), danach sind sie verdächtig.
            if (!settled || url == allowOnce || Sites.sameSite(request.url.host.orEmpty(), pageHost)) return false
            listener.onLeaveSite(url, request.hasGesture())
            return true
        }

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            pageHost = hostOf(url)
            finished = false
            listener.onPageStarted()
        }

        override fun onPageFinished(view: WebView, url: String) {
            settled = true
            finished = true
            listener.onPageFinished()
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (request.isForMainFrame) listener.onLoadError()
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            destroy()
            listener.onCrashed()
            return true
        }
    }

    private val chrome = object : WebChromeClient() {
        override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message) = false
        override fun onPermissionRequest(request: PermissionRequest) {
            val drm = request.resources.filter { it == PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID }
            if (drm.isEmpty()) request.deny() else request.grant(drm.toTypedArray())
        }
        override fun onShowCustomView(view: View, callback: CustomViewCallback) {
            if (customView != null) { callback.onCustomViewHidden(); return }
            customView = view
            customCallback = callback
            container.addView(view, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        override fun onHideCustomView() = exitFullscreen()
    }

    companion object {
        fun supported() = WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) &&
            WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
    }
}
