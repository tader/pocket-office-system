package nl.tader.system.store

import android.app.Activity
import android.content.*
import android.content.pm.*
import android.database.*
import android.net.Uri
import android.os.*
import android.provider.*
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipFile

internal object StoreInstaller {
    @Suppress("DEPRECATION") fun version(info: PackageInfo): Long = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
    @Suppress("DEPRECATION") private fun flags() = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
    @Suppress("DEPRECATION") fun installed(context: Context, app: StoreApp): PackageInfo? = try { context.packageManager.getPackageInfo(app.packageName, flags()) } catch (_: PackageManager.NameNotFoundException) { null }
    @Suppress("DEPRECATION") fun signers(info: PackageInfo): Set<String> {
        val signatures = if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners else info.signatures
        return signatures?.map { s -> MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it.toInt() and 255) } }?.toSet().orEmpty()
    }
    fun compatible(expected: String, currentVersion: Long?, currentSigners: Set<String>, candidate: String, candidateVersion: Long, candidateSigners: Set<String>): Boolean =
        expected == candidate && candidateVersion > 0 && candidateSigners.isNotEmpty() && (currentVersion == null || candidateVersion > currentVersion && currentSigners.isNotEmpty() && currentSigners == candidateSigners)
    @Suppress("DEPRECATION") fun validate(context: Context, app: StoreApp, release: StoreRelease, file: File): PackageInfo {
        val candidate = context.packageManager.getPackageArchiveInfo(file.absolutePath, flags()) ?: throw IllegalArgumentException("invalid-apk")
        val current = installed(context, app)
        require(candidate.packageName == app.packageName) { "wrong-package" }
        require(candidate.applicationInfo?.let { it.minSdkVersion <= Build.VERSION.SDK_INT } == true) { "android-version" }
        require(candidate.versionName?.removePrefix("v") == release.tag.removePrefix("v")) { "version-name" }
        require(signers(candidate).isNotEmpty()) { "unsigned" }
        require(signers(candidate) == setOf(app.signerSha256)) { "signer" }
        if (current != null) {
            require(version(candidate) > version(current)) { "not-newer" }
            require(signers(current).isNotEmpty() && signers(current) == signers(candidate)) { "signer" }
        }
        require(compatible(app.packageName, current?.let(::version), current?.let(::signers).orEmpty(), candidate.packageName, version(candidate), signers(candidate))) { "invalid-apk" }
        ZipFile(file).use { zip ->
            val abis = zip.entries().asSequence().filter { it.name.startsWith("lib/") && it.name.endsWith(".so") }.map { it.name.split('/')[1] }.toSet()
            require(abis.isEmpty() || Build.SUPPORTED_ABIS.any { it in abis }) { "architecture" }
        }
        return candidate
    }
    fun permitted(host: Activity) = Build.VERSION.SDK_INT < 26 || host.packageManager.canRequestPackageInstalls()
    fun settings(host: Activity) { host.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + host.packageName))) }
    fun install(host: Activity, file: File) {
        require(StoreApkProvider.validName(file.name))
        val uri = Uri.Builder().scheme("content").authority(host.packageName + ".appstore").appendPath(file.name).build()
        host.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }
}

/** Only UUID-named, verified APKs are exposed, read-only and with explicit URI grants. */
class StoreApkProvider : ContentProvider() {
    companion object { fun validName(name: String) = name.matches(Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\.apk")) }
    override fun onCreate() = true
    private fun file(uri: Uri): File {
        require(uri.pathSegments.size == 1 && validName(uri.pathSegments.single()))
        val directory = File(requireNotNull(context).cacheDir, "appstore").canonicalFile
        return File(directory, uri.pathSegments.single()).canonicalFile.also { require(it.parentFile == directory && it.isFile) }
    }
    override fun getType(uri: Uri): String { file(uri); return "application/vnd.android.package-archive" }
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor { require(mode == "r"); return ParcelFileDescriptor.open(file(uri), ParcelFileDescriptor.MODE_READ_ONLY) }
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
        val f = file(uri); val columns = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        return MatrixCursor(columns).apply { addRow(columns.map { when (it) { OpenableColumns.DISPLAY_NAME -> "pocket-office-app.apk"; OpenableColumns.SIZE -> f.length(); else -> null } }) }
    }
    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException()
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()
}
