package de.tvsend

import fi.iki.elonen.NanoHTTPD
import java.net.URLDecoder

class RemoteServer(
    port: Int,
    private val pairing: Pairing,
    private val asset: (String) -> String,
    private val onPlay: (PlayRequest) -> Unit,
) : NanoHTTPD(port) {

    override fun serve(session: IHTTPSession): Response = when (session.uri) {
        "/" -> setup(session)
        "/play" -> play(session)
        else -> text(Response.Status.NOT_FOUND, "Nicht gefunden")
    }

    private fun setup(session: IHTTPSession): Response {
        val code = param(session, "code")
        if (code == null || !pairing.tryCode(code)) {
            val message = if (code == null) "" else "Der Code stimmt nicht. Schau auf den Fernseher."
            return html(asset("code.html").replace("{{MESSAGE}}", message))
        }
        val host = session.headers["host"].orEmpty()
        if (!host.matches(Regex("[A-Za-z0-9.-]+(:[0-9]+)?"))) return text(Response.Status.BAD_REQUEST, "Ungültige Adresse")
        val base = "http://$host"
        val script = asset("phone.js").replace("{{BASE}}", base).replace("{{KEY}}", pairing.token)
        val escaped = script.replace("&", "&amp;").replace("<", "&lt;")
        return html(
            asset("setup.html").replace("{{SCRIPT}}", escaped)
                .replace("{{CHROME}}", "$base/play?k=${pairing.token}&amp;url="),
        )
    }

    private fun play(session: IHTTPSession): Response {
        if (!pairing.isValidToken(param(session, "k"))) {
            return text(Response.Status.FORBIDDEN, "Nicht gekoppelt. Richte den Kurzbefehl neu ein.")
        }
        val request = param(session, "d")?.let(PlayRequest::fromJson)
            ?: rawUrl(session)?.let(PlayRequest::fromUrl)
            ?: return text(Response.Status.BAD_REQUEST, "Keine gültige Seite erhalten.")
        onPlay(request)
        return text(Response.Status.OK, "Wird am Fernseher geöffnet.")
    }

    /** Chrome-Variante: Die Adresse hängt oft unkodiert als letzter Parameter an, samt eigener "&". */
    private fun rawUrl(session: IHTTPSession): String? {
        val query = session.queryParameterString ?: return null
        val start = if (query.startsWith("url=")) 4 else query.indexOf("&url=").takeIf { it >= 0 }?.plus(5) ?: return null
        val raw = query.substring(start)
        return if (raw.contains("://")) raw else URLDecoder.decode(raw, "UTF-8")
    }

    private fun param(session: IHTTPSession, name: String) = session.parameters[name]?.firstOrNull()

    private fun text(status: Response.Status, body: String) =
        newFixedLengthResponse(status, "text/plain; charset=utf-8", body)

    private fun html(body: String) =
        newFixedLengthResponse(Response.Status.OK, "text/html; charset=utf-8", body).apply {
            addHeader("Cache-Control", "no-store")
            addHeader("X-Frame-Options", "DENY")
        }
}
