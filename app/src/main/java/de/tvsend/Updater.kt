package de.tvsend

import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class Update(val version: String, val apkUrl: String, val sha256: String?)

/** Sucht das neueste GitHub-Release und lädt dessen APK. Alle Netzaufrufe blockieren. */
class Updater(private val repo: String, private val current: String) {
    fun check(): Update? {
        if (repo.isEmpty()) return null
        val c = open("https://api.github.com/repos/$repo/releases/latest")
        try {
            if (c.responseCode == 404) return null
            if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode}")
            return parse(c.inputStream.bufferedReader().readText(), current)
        } finally {
            c.disconnect()
        }
    }

    fun download(update: Update, target: File, onProgress: (Int) -> Unit) {
        target.parentFile?.mkdirs()
        val c = open(update.apkUrl)
        try {
            if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode}")
            val total = c.contentLength
            var done = 0L
            target.outputStream().use { out ->
                c.inputStream.use { input ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        done += n
                        if (total > 0) onProgress((done * 100 / total).toInt())
                    }
                }
            }
        } finally {
            c.disconnect()
        }
        if (!verify(target, update.sha256)) {
            target.delete()
            throw IOException("Die heruntergeladene Datei ist beschädigt")
        }
    }

    private fun open(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000
        readTimeout = 30_000
        setRequestProperty("User-Agent", "tv-send")
    }

    companion object {
        fun parse(json: String, current: String): Update? {
            val o = JSONObject(json)
            val tag = o.getString("tag_name")
            if (!isNewer(tag, current)) return null
            val assets = o.getJSONArray("assets")
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                if (!a.getString("name").endsWith(".apk")) continue
                val digest = a.optString("digest").takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:")
                return Update(tag.removePrefix("v"), a.getString("browser_download_url"), digest)
            }
            return null
        }

        fun isNewer(tag: String, current: String): Boolean {
            val a = numbers(tag) ?: return false
            val b = numbers(current) ?: return false
            for (i in 0..2) if (a[i] != b[i]) return a[i] > b[i]
            return false
        }

        private fun numbers(version: String): List<Int>? =
            Regex("^v?(\\d+)\\.(\\d+)\\.(\\d+)$").find(version)?.groupValues?.drop(1)?.map { it.toInt() }

        fun verify(file: File, sha256: String?): Boolean {
            if (sha256 == null) return true
            val md = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { s ->
                val b = ByteArray(64 * 1024)
                while (true) { val n = s.read(b); if (n < 0) break; md.update(b, 0, n) }
            }
            return md.digest().joinToString("") { "%02x".format(it) }.equals(sha256, ignoreCase = true)
        }
    }
}
