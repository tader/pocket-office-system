package nl.tader.system.store

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean

/** Device authentication is confined to the configured Office server. */
internal open class StoreNetwork(
    private val context: Context? = null,
    private val deviceToken: (StoreBinding) -> String = StoreBinding::token,
    private val connection: (String) -> HttpURLConnection = { URL(it).openConnection() as HttpURLConnection }
) {
    companion object {
        private val refreshLock = Any()
        private const val METADATA_LIMIT = 1024 * 1024
    }
    private var directRetrySeconds = 0L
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
                403, 429 -> {
                    val retry = c.getHeaderField("Retry-After")
                    val exhausted = c.getHeaderField("X-RateLimit-Remaining") == "0"
                    val limited = c.responseCode == 429 || exhausted || retry != null ||
                        runCatching {
                            val body = c.errorStream?.use { it.readNBytesBounded(8192) }
                            body != null && JSONObject(String(body, Charsets.UTF_8))
                                .optString("message").contains("rate limit", ignoreCase = true)
                        }.getOrDefault(false)
                    if (limited) {
                        directRetrySeconds = retrySeconds(retry, c.getHeaderField("X-RateLimit-Reset").takeIf { exhausted })
                        ReleaseResult.Failed("rate-limit")
                    } else ReleaseResult.Failed("permission")
                }
                200 -> {
                    val body = c.inputStream.use { it.readNBytesBounded(METADATA_LIMIT) }
                    StoreCatalog.parse(app, JSONObject(String(body, Charsets.UTF_8)), android.os.Build.SUPPORTED_ABIS.toList())
                }
                else -> ReleaseResult.Failed("unavailable")
            }
        } finally { c.disconnect() }
    }
    fun refresh(apps: List<StoreApp>): Map<String, StoreListing> = synchronized(refreshLock) {
        val preferences = context?.getSharedPreferences("appstore-catalog", 0)
        val now = System.currentTimeMillis()
        val binding = context?.let(StoreBinding::read)
        val serverKey = binding?.cacheKey.orEmpty()
        val next = preferences?.getLong("next", 0) ?: 0
        if (preferences != null && preferences.getString("binding", "") == serverKey &&
            next - now in 1..3_600_000L
        ) {
            return@synchronized apps.associate { app ->
                val rowIssue = preferences.getString("issue-${app.repository}", null)
                val cached = cached(app, rowIssue)
                val issue = rowIssue ?: "unavailable"
                app.repository to (cached ?: StoreListing(ReleaseResult.Failed(issue), issue)).copy(retryAt = next)
            }
        }

        val olderServer = preferences != null &&
            preferences.getString("unsupported-binding", null) == serverKey &&
            preferences.getLong("unsupported-until", 0) - now in 1..3_600_000L
        val catalog = if (binding != null && !olderServer) {
            try {
                serverCatalog(binding)
            } catch (_: StoreUnsupported) {
                preferences?.edit()?.putString("unsupported-binding", serverKey)
                    ?.putLong("unsupported-until", now + 3_600_000L)?.apply()
                null
            } catch (failure: StoreFailure) {
                ServerCatalog(issue = failure.issue)
            } catch (_: Exception) {
                ServerCatalog(issue = "offline")
            }
        } else null

        directRetrySeconds = 0
        val rows = apps.associate { app ->
            val received = if (catalog == null) {
                val result = if (directRetrySeconds > 0) ReleaseResult.Failed("rate-limit") else try {
                    latest(app)
                } catch (_: Exception) {
                    ReleaseResult.Failed("offline")
                }
                StoreListing(result, (result as? ReleaseResult.Failed)?.reason)
            } else catalog.listing(app)
            val previous = when (received.result) {
                is ReleaseResult.Failed -> cached(app, received.issue)
                ReleaseResult.Missing -> cached(app, received.issue ?: "unavailable")
                    ?.takeIf { it.result is ReleaseResult.Available }
                else -> null
            }
            val listing = previous ?: received.copy(saved = received.issue != null &&
                received.result !is ReleaseResult.Failed).also { save(app, it.result) }
            app.repository to listing
        }
        val retry = maxOf(directRetrySeconds, catalog?.retryAfter ?: 0)
        val delay = when {
            retry > 0 -> retry
            catalog == null && rows.values.all { it.issue == null } -> 900L
            else -> 30L
        }
        val retryAt = if (preferences != null) System.currentTimeMillis() + delay * 1000 else 0
        preferences?.edit()?.apply {
            putString("binding", serverKey)
            putLong("next", retryAt)
            for ((repo, listing) in rows) putString("issue-$repo", listing.issue)
        }?.apply()
        rows.mapValues { (_, listing) ->
            if (listing.issue == null) listing else listing.copy(retryAt = retryAt)
        }
    }

    private fun serverCatalog(binding: StoreBinding): ServerCatalog {
        val c = connection(binding.catalogUrl())
        try {
            c.instanceFollowRedirects = false
            c.connectTimeout = 8000
            c.readTimeout = 30000
            c.useCaches = false
            c.setRequestProperty("Accept", "application/json")
            c.setRequestProperty("Authorization", "Bearer ${deviceToken(binding)}")
            when (c.responseCode) {
                404, 405, 501 -> throw StoreUnsupported()
                401, 403 -> throw StoreFailure("server-auth")
                429 -> return ServerCatalog(issue = "rate-limit", retryAfter = retrySeconds(c.getHeaderField("Retry-After"), null))
                200 -> Unit
                else -> throw StoreFailure("unavailable")
            }
            val raw = c.inputStream.use { it.readNBytesBounded(3 * METADATA_LIMIT) }
            val json = JSONObject(String(raw, Charsets.UTF_8))
            return ServerCatalog(json.getJSONObject("releases"), retryAfter = json.optLong("retryAfter").coerceIn(0, 3600))
        } finally {
            c.disconnect()
        }
    }

    private data class ServerCatalog(val releases: JSONObject? = null, val issue: String? = null, val retryAfter: Long = 0) {
        fun listing(app: StoreApp): StoreListing {
            val row = releases?.optJSONObject(app.repository)
            val problem = row?.optString("issue")?.takeIf { it in setOf("rate-limit", "permission", "unavailable") } ?: issue
            val result = when (val release = row?.opt("release")) {
                is JSONObject -> StoreCatalog.parse(app, release, android.os.Build.SUPPORTED_ABIS.toList())
                JSONObject.NULL -> if (problem == null) ReleaseResult.Missing else ReleaseResult.Failed(problem)
                else -> ReleaseResult.Failed(problem ?: "unavailable")
            }
            return StoreListing(result, problem ?: (result as? ReleaseResult.Failed)?.reason)
        }
    }

    private fun retrySeconds(retry: String?, reset: String?): Long {
        val epoch = System.currentTimeMillis() / 1000
        val date = retry?.let {
            runCatching { java.time.ZonedDateTime.parse(it, java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME).toEpochSecond() - epoch }.getOrNull()
        }
        return listOfNotNull(retry?.toLongOrNull() ?: date, reset?.toLongOrNull()?.let { it - epoch })
            .maxOrNull()?.coerceIn(1, 3600) ?: 60
    }

    fun cached(app: StoreApp, issue: String? = null): StoreListing? {
        val raw = context?.getSharedPreferences("appstore-catalog", 0)?.getString(app.repository, null) ?: return null
        return runCatching {
            val json = JSONObject(raw)
            val result = when (json.getString("state")) {
                "available" -> {
                    val release = StoreRelease(json.getString("tag"), json.getString("asset"), json.getString("url"), json.getLong("size"), json.getString("sha256"))
                    require(StoreCatalog.releaseUrl(app, release) && release.size in 4..StoreCatalog.MAX_APK && release.sha256.matches(Regex("[a-f0-9]{64}")))
                    ReleaseResult.Available(release)
                }
                "missing" -> ReleaseResult.Missing
                "no-apk" -> ReleaseResult.NoApk
                "no-checksum" -> ReleaseResult.NoChecksum
                else -> error("Invalid saved release")
            }
            StoreListing(result, issue, saved = true)
        }.getOrNull()
    }

    private fun save(app: StoreApp, result: ReleaseResult) {
        val preferences = context?.getSharedPreferences("appstore-catalog", 0) ?: return
        val json = when (result) {
            is ReleaseResult.Available -> with(result.release) {
                JSONObject().put("state", "available").put("tag", tag).put("asset", asset)
                    .put("url", url).put("size", size).put("sha256", sha256)
            }
            ReleaseResult.Missing -> JSONObject().put("state", "missing")
            ReleaseResult.NoApk -> JSONObject().put("state", "no-apk")
            ReleaseResult.NoChecksum -> JSONObject().put("state", "no-checksum")
            is ReleaseResult.Failed -> return
        }
        preferences.edit().putString(app.repository, json.toString()).apply()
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

internal data class StoreListing(
    val result: ReleaseResult,
    val issue: String? = null,
    val saved: Boolean = false,
    val retryAt: Long = 0
)
private class StoreUnsupported : IOException()
internal class StoreFailure(val issue: String) : IOException()
