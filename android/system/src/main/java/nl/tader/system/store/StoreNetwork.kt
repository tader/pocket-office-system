package nl.tader.system.store

import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean

/** Public HTTPS only. No account tokens, cookies or Office credentials are used. */
internal open class StoreNetwork(private val connection: (String) -> HttpURLConnection = { URL(it).openConnection() as HttpURLConnection }) {
    private val active = java.util.concurrent.ConcurrentHashMap<AtomicBoolean, HttpURLConnection>()
    open fun cancel(flag: AtomicBoolean) { flag.set(true); active.remove(flag)?.disconnect() }
    private fun connect(value: String, api: Boolean, cancel: AtomicBoolean? = null): HttpURLConnection {
        var url = value
        repeat(6) {
            require(if (api) url.startsWith("https://api.github.com/repos/tader/") else StoreCatalog.redirectUrl(url))
            val c = connection(url)
            c.instanceFollowRedirects = false; c.connectTimeout = 15000; c.readTimeout = 20000; c.useCaches = false
            c.setRequestProperty("User-Agent", "PocketOffice-AppStore")
            c.setRequestProperty("Accept", if (api) "application/vnd.github+json" else "application/octet-stream")
            if (api) c.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            if (cancel != null) active[cancel] = c
            try {
            if (cancel?.get() == true) throw IOException("cancelled")
            if (c.responseCode in listOf(301, 302, 303, 307, 308)) {
                val next = c.getHeaderField("Location"); if (cancel != null) active.remove(cancel, c); c.disconnect()
                if (api || next == null) throw IOException("redirect")
                url = URL(URL(url), next).toString()
            } else return c
            } catch (e: Exception) { if (cancel != null) active.remove(cancel, c); c.disconnect(); throw e }
        }
        throw IOException("redirect")
    }
    open fun latest(app: StoreApp): ReleaseResult {
        val c = connect("https://api.github.com/repos/tader/${app.repository}/releases/latest", true)
        try {
            return when (c.responseCode) {
                404 -> ReleaseResult.Missing
                403, 429 -> ReleaseResult.Failed("rate-limit")
                200 -> {
                    val body = c.inputStream.use { it.readNBytesBounded(1024 * 1024) }
                    StoreCatalog.parse(app, JSONObject(String(body, Charsets.UTF_8)), android.os.Build.SUPPORTED_ABIS.toList())
                }
                else -> ReleaseResult.Failed("unavailable")
            }
        } finally { c.disconnect() }
    }
    open fun download(app: StoreApp, release: StoreRelease, file: File, cancel: AtomicBoolean, progress: (Long) -> Unit) {
        require(StoreCatalog.releaseUrl(app, release) && release.size in 4..StoreCatalog.MAX_APK)
        val c = connect(release.url, false, cancel)
        try {
            if (c.responseCode != 200) throw IOException("download")
            val length = c.getHeaderFieldLong("Content-Length", -1)
            if (length >= 0 && length != release.size) throw IOException("size")
            c.inputStream.use { StoreDownload.copy(it, file, release.size, release.sha256, cancel, progress) }
        } finally { active.remove(cancel, c); c.disconnect() }
    }
}
private fun java.io.InputStream.readNBytesBounded(limit: Int): ByteArray {
    val output = java.io.ByteArrayOutputStream(); val bytes = ByteArray(8192)
    while (true) { val n = read(bytes); if (n < 0) break; if (output.size() + n > limit) throw IOException("metadata"); output.write(bytes, 0, n) }
    return output.toByteArray()
}
