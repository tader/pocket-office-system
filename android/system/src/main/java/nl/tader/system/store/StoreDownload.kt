package nl.tader.system.store

import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

internal object StoreDownload {
    fun copy(input: InputStream, file: File, expectedSize: Long, expectedHash: String, cancel: AtomicBoolean, progress: (Long) -> Unit) {
        require(expectedSize in 4..StoreCatalog.MAX_APK && expectedHash.matches(Regex("[a-f0-9]{64}")))
        val digest = MessageDigest.getInstance("SHA-256"); var received = 0L
        file.outputStream().use { output ->
            val bytes = ByteArray(32768)
            while (true) {
                check(!cancel.get()) { "cancelled" }
                val n = input.read(bytes); if (n < 0) break
                received += n; require(received <= expectedSize) { "size" }
                digest.update(bytes, 0, n); output.write(bytes, 0, n); progress(received)
            }
        }
        require(received == expectedSize) { "size" }
        val actual = digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
        require(actual == expectedHash) { "checksum" }
    }
}
