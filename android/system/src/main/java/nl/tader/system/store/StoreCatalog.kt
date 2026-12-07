package nl.tader.system.store

import org.json.JSONObject
import java.net.URI

/** Public publisher allowlist. Library-only applications are delivered inside Pocket Office. */
data class StoreApp(val name: String, val repository: String, val packageName: String, val summary: String, val bundled: Boolean = false, val signerSha256: String = "1e72cab42b58f76797cd3420da12958744fc6ea54f3cbd4894c8ed072913eec4") {
    val releasesUrl get() = "https://github.com/tader/$repository/releases"
}
data class StoreRelease(val tag: String, val asset: String, val url: String, val size: Long, val sha256: String)
sealed class ReleaseResult {
    data class Available(val release: StoreRelease) : ReleaseResult()
    object Missing : ReleaseResult()
    object NoApk : ReleaseResult()
    object NoChecksum : ReleaseResult()
    data class Failed(val reason: String) : ReleaseResult()
}
object StoreCatalog {
    const val MAX_APK = 150L * 1024 * 1024
    val apps = listOf(
        StoreApp("Pocket Office", "pocket-office-launcher", "nl.tader.pocketoffice", "System, Agenda, Word, Sheet and more"),
        StoreApp("FreeCell", "pocket-office-freecell", "nl.tader.pocketoffice.freecell", "Offline cards with keyboard controls and saved games"),
        StoreApp("Chat", "pocket-office-chat", "nl.tader.pocketoffice.chat", "Human conversations"),
        *listOf("Agenda", "Word", "Sheet", "Email", "Browser", "Memo", "SSH", "Mijnenveger").map { name ->
            val repo = if (name == "Mijnenveger") "mines" else name.lowercase(java.util.Locale.ROOT)
            StoreApp(name, "pocket-office-$repo", "nl.tader.pocketoffice", "Included in Pocket Office", true)
        }.toTypedArray()
    )
    fun newer(tag: String, installed: String): Boolean? {
        fun numbers(value: String): List<Int>? = value.removePrefix("v").takeIf { it.matches(Regex("[0-9]+(?:\\.[0-9]+){1,3}")) }?.split('.')?.map { it.toIntOrNull() ?: return null }
        val next = numbers(tag) ?: return null; val current = numbers(installed) ?: return null
        for (i in 0 until maxOf(next.size, current.size)) { val comparison = (next.getOrNull(i) ?: 0).compareTo(current.getOrNull(i) ?: 0); if (comparison != 0) return comparison > 0 }
        return false
    }
    fun assetUrl(app: StoreApp, value: String): Boolean = try {
        val u = URI(value)
        u.scheme == "https" && u.host == "github.com" && u.port == -1 && u.userInfo == null && u.fragment == null && u.query == null && u.path.startsWith("/tader/${app.repository}/releases/download/") && u.path.split('/').none { it == "." || it == ".." }
    } catch (_: Exception) { false }
    fun releaseUrl(app: StoreApp, release: StoreRelease): Boolean = assetUrl(app, release.url) && try {
        URI(release.url).path == "/tader/${app.repository}/releases/download/${release.tag}/${release.asset}"
    } catch (_: Exception) { false }
    fun redirectUrl(value: String): Boolean = try {
        val u = URI(value)
        u.scheme == "https" && u.host in setOf("github.com", "api.github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com", "github-releases.githubusercontent.com") && u.userInfo == null && u.fragment == null && u.port == -1
    } catch (_: Exception) { false }
    /** Never offer test/unsigned APKs or choose an architecture-specific build arbitrarily. */
    fun parse(app: StoreApp, json: JSONObject, abis: List<String>): ReleaseResult {
        if (json.optBoolean("draft") || json.optBoolean("prerelease")) return ReleaseResult.Missing
        val tag = json.optString("tag_name").take(100)
        if (tag.isBlank()) return ReleaseResult.Failed("metadata")
        val assets = json.optJSONArray("assets") ?: return ReleaseResult.NoApk
        val eligible = (0 until minOf(assets.length(), 500)).mapNotNull { assets.optJSONObject(it) }.filter { a ->
            val name = a.optString("name")
            name.matches(Regex("[A-Za-z0-9._-]+\\.apk")) && !name.contains("unsigned", true) && !name.contains("androidtest", true) && a.optString("state") == "uploaded" && a.optLong("size") in 4..MAX_APK && releaseUrl(app, StoreRelease(tag, name, a.optString("browser_download_url"), a.optLong("size"), ""))
        }
        val architecture = listOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86")
        val candidates = eligible.filter { a -> architecture.none { a.optString("name").contains(it) } || abis.any { a.optString("name").contains(it) } }
        val universal = candidates.filter { a -> architecture.none { a.optString("name").contains(it) } }
        val selected = if (universal.size == 1) universal.single() else if (universal.isEmpty()) abis.firstNotNullOfOrNull { abi -> candidates.singleOrNull { it.optString("name").contains(abi) } } else null
        if (selected == null) return ReleaseResult.NoApk
        val digest = selected.optString("digest").removePrefix("sha256:").lowercase(java.util.Locale.ROOT)
        if (!digest.matches(Regex("[a-f0-9]{64}"))) return ReleaseResult.NoChecksum
        return ReleaseResult.Available(StoreRelease(tag, selected.getString("name"), selected.getString("browser_download_url"), selected.getLong("size"), digest))
    }
}
