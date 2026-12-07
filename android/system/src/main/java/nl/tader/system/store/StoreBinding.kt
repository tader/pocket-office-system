package nl.tader.system.store

import android.content.Context
import android.util.Base64
import java.net.URI
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Reads the same encrypted device binding as the Office suite's other server clients. */
internal class StoreBinding private constructor(
    val url: String,
    private val encryptedToken: String?,
    private val iv: String?
) {
    // Scope compatibility probes to the endpoint and binding without storing a credential.
    val cacheKey: String
        get() = Base64.encodeToString(
            MessageDigest.getInstance("SHA-256").digest("$url\n$iv\n$encryptedToken".toByteArray()),
            Base64.NO_WRAP
        )

    fun token(): String = try {
        require(encryptedToken != null && iv != null)
        val key = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            .getKey("pocket-server", null) as SecretKey
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)))
        String(cipher.doFinal(Base64.decode(encryptedToken, Base64.NO_WRAP)), Charsets.UTF_8)
    } catch (_: Exception) {
        throw StoreFailure("server-auth")
    }

    companion object {
        fun read(context: Context): StoreBinding? {
            val settings = context.getSharedPreferences("chat-server", 0).all
            val url = (settings["url"] as? String).orEmpty().trimEnd('/')
            if (url.isEmpty()) return null
            return StoreBinding(url, settings["token"] as? String, settings["iv"] as? String)
        }
    }

    fun catalogUrl(): String {
        val uri = runCatching { URI(url) }.getOrNull() ?: throw StoreFailure("server-auth")
        val local = uri.host in setOf("localhost", "127.0.0.1", "[::1]")
        if (uri.host == null || uri.userInfo != null || uri.query != null || uri.fragment != null ||
            !(uri.scheme == "https" || uri.scheme == "http" && local)
        ) throw StoreFailure("server-auth")
        return url + "/v1/store/catalog"
    }
}
