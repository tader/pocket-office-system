package nl.tader.system.store

import android.app.Activity
import android.content.*
import android.os.*
import android.text.*
import android.view.*
import android.widget.*
import nl.tader.toolkit.*
import org.json.*
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class AppStoreActivity : EpocActivity() {
    private lateinit var catalog: StoreWorkspace
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val app = object : EpocApp {
            override val name get() = UiStyle.label("App store", "Appwinkel")
            override fun create(host: EpocHost): View {
                catalog = StoreWorkspace(this@AppStoreActivity)
                host.commands(emptyList())
                return host.shell(name, catalog, catalog.menuCommands(), catalog)
            }
        }
        apps.add(app); open(app)
    }
    override fun onResume() { super.onResume(); if (::catalog.isInitialized) catalog.refreshInstalled() }
    override fun onDestroy() { if (::catalog.isInitialized) catalog.dispose(); super.onDestroy() }
}

internal class StoreWorkspace(private val host: Activity, private val network: StoreNetwork = StoreNetwork(host.applicationContext)) : LinearLayout(host), EpocCommandProvider, EpocStatusProvider {
    private data class Row(var release: StoreRelease? = null, var result: ReleaseResult? = null, var checking: Boolean = false, var issue: String? = null, var saved: Boolean = false)
    private data class Installed(val version: String, val code: Long)
    private data class Download(val app: StoreApp, val cancel: AtomicBoolean, var done: Long = 0, val size: Long)
    private data class Ready(val app: StoreApp, val release: StoreRelease, val file: File, val code: Long)
    companion object { private val worker = Executors.newFixedThreadPool(4) }
    private val main = Handler(Looper.getMainLooper())
    private val downloads = context.getSharedPreferences("appstore-ready", 0)
    private val rows = StoreCatalog.apps.map { Row() }
    private var installed = mapOf<String, Installed>()
    private var filtered = StoreCatalog.apps.indices.toList()
    private var download: Download? = null
    private val ready = mutableMapOf<String, Ready>()
    private var disposed = false
    private var generation = 0
    private var installedGeneration = 0
    private var pending = 0
    private var retryAt = 0L
    private val status = TextView(context)
    private val list = ListView(context)
    private val search = EditText(context)
    private val empty = LinearLayout(context)
    private val emptyText = TextView(context)
    private val clearSearch = Button(context)
    private fun dp(value: Int) = (value * resources.displayMetrics.density + .5f).toInt()
    private fun t(nl: String, en: String) = UiStyle.label(en, nl)
    private val adapter = object : BaseAdapter() {
        override fun getCount() = filtered.size
        override fun getItem(position: Int) = StoreCatalog.apps[filtered[position]]
        override fun getItemId(position: Int) = filtered[position].toLong()
        override fun getView(position: Int, recycled: View?, parent: ViewGroup): View = ((recycled as? AppRow) ?: AppRow()).apply { index = filtered[position]; bind() }
    }
    init {
        orientation = VERTICAL; UiStyle.bindSurface(this)
        addView(TextView(context).apply { text = t("Pocket Office-apps", "Pocket Office apps"); textSize = 19f; setPadding(dp(12), dp(8), dp(12), dp(4)); UiStyle.bindText(this) }, LayoutParams(-1, -2))
        addView(search.apply { hint = t("Apps zoeken", "Search apps"); contentDescription = hint; setSingleLine(true); textSize = 14f; setPadding(dp(12), 0, dp(12), 0); UiStyle.bindText(this) }, LayoutParams(-1, dp(44)))
        addView(status.apply { textSize = 12f; setPadding(dp(12), 0, dp(12), 0); gravity = Gravity.CENTER_VERTICAL; minHeight = dp(38); UiStyle.bindText(this); accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }, LayoutParams(-1, -2))
        addView(list.apply { dividerHeight = dp(1); adapter = this@StoreWorkspace.adapter; itemsCanFocus = true; choiceMode = AbsListView.CHOICE_MODE_SINGLE }, LayoutParams(-1, 0, 1f))
        addView(empty.apply {
            orientation = VERTICAL; gravity = Gravity.CENTER
            addView(emptyText.apply { textSize = 16f; UiStyle.bindText(this) })
            addView(clearSearch.apply { isAllCaps = false; UiStyle.bindText(this); setOnClickListener { search.setText("") } }, LayoutParams(-2, dp(48)))
        }, LayoutParams(-1, 0, 1f))
        list.emptyView = empty
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { val query = s?.toString().orEmpty().trim(); filtered = StoreCatalog.apps.indices.filter { Ui.text(StoreCatalog.apps[it].name).contains(query, true) || StoreCatalog.apps[it].name.contains(query, true) }; adapter.notifyDataSetChanged() }
            override fun afterTextChanged(s: Editable?) {}
        })
        UiStyle.watch(this, "store-surface") { setBackgroundColor(UiStyle.current().paper); list.setBackgroundColor(UiStyle.current().paper); search.background = UiStyle.background(context, UiStyle.current().surface); updateVisible() }
        Ui.watch(this, "store-language") { search.hint = t("Apps zoeken", "Search apps"); search.contentDescription = search.hint; updateVisible() }
        refreshInstalled(); restoreReady(); refresh()
    }
    private inner class AppRow : LinearLayout(this@StoreWorkspace.context) {
        var index = 0
        private val icon = FrameLayout(context)
        private val title = TextView(context)
        private val details = TextView(context)
        private val action = Button(context)
        private val bar = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal)
        private var iconName = ""
        init {
            orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(10), dp(6), dp(10), dp(6)); minimumHeight = dp(84)
            addView(icon, LayoutParams(dp(54), dp(48)))
            val labels = LinearLayout(context).apply { orientation = VERTICAL; setPadding(dp(10), 0, dp(10), 0) }
            labels.addView(title.apply { textSize = 16f; setTypeface(null, android.graphics.Typeface.BOLD); maxLines = 1; ellipsize = TextUtils.TruncateAt.END }, LayoutParams(-1, -2))
            labels.addView(details.apply { textSize = 12f; maxLines = 3; ellipsize = TextUtils.TruncateAt.END }, LayoutParams(-1, -2)); labels.addView(bar, LayoutParams(-1, dp(5)))
            addView(labels, LayoutParams(0, -2, 1f)); addView(action.apply { isAllCaps = false; textSize = 13f; setPadding(dp(6), 0, dp(6), 0); setOnClickListener { act(index) } }, LayoutParams(dp(115), dp(48)))
        }
        fun bind() {
            val app = StoreCatalog.apps[index]; val row = rows[index]; val s = UiStyle.current(); val local = installed[app.packageName]
            setBackgroundColor(s.paper); title.setTextColor(s.ink); details.setTextColor(s.muted); action.setTextColor(android.content.res.ColorStateList(arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf(android.R.attr.state_focused), intArrayOf(android.R.attr.state_pressed), intArrayOf()), intArrayOf(s.disabled, s.selectionInk, s.selectionInk, s.ink)))
            action.background = android.graphics.drawable.StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused), UiStyle.background(context, s.selection))
                addState(intArrayOf(android.R.attr.state_pressed), UiStyle.background(context, s.selection))
                addState(intArrayOf(), UiStyle.background(context, s.surface))
            }
            title.text = if (app.name == "FreeCell" && !app.bundled) t("FreeCell (losse app)", "FreeCell (standalone)") else Ui.text(app.name)
            if (iconName != app.name) { icon.removeAllViews(); icon.addView(EpocAppIcon(context, if (app.name == "Pocket Office") "System" else app.name), FrameLayout.LayoutParams(-1, -1)); iconName = app.name }
            val downloading = download?.takeIf { it.app == app }
            bar.visibility = if (downloading != null) VISIBLE else GONE
            if (downloading != null) { bar.max = 100; bar.progress = (downloading.done * 100 / downloading.size).toInt().coerceIn(0, 100) }
            val savedText = if (row.saved) t("Bewaard", "Saved") else null
            val installedText = local?.let { t("Geïnstalleerd", "Installed") + " ${it.version}" }
            details.text = when {
                app.bundled -> t("Inbegrepen in Pocket Office", "Included in Pocket Office")
                downloading != null -> t("Downloaden", "Downloading") + " · ${downloading.done * 100 / downloading.size}%"
                ready[app.repository] != null -> t("Gecontroleerd en klaar voor installatie", "Verified and ready to install") + " " + ready[app.repository]!!.release.tag
                row.checking && row.result == null -> listOfNotNull(installedText, t("Release controleren…", "Checking release…")).joinToString(" · ")
                row.result is ReleaseResult.Available -> listOfNotNull(installedText, t("Beschikbaar", "Available") + " ${row.release!!.tag}", savedText).joinToString(" · ")
                row.issue != null || row.result is ReleaseResult.Failed -> listOfNotNull(installedText, issueText(row.issue)).joinToString(" · ")
                row.result == ReleaseResult.NoApk -> listOfNotNull(installedText, t("Nog geen installeerbare release", "No installable release yet"), savedText).joinToString(" · ")
                row.result == ReleaseResult.NoChecksum -> listOfNotNull(t("Release heeft geen controleerbare checksum", "Release has no verifiable checksum"), savedText).joinToString(" · ")
                else -> listOfNotNull(installedText, t("Geen stabiele release gevonden", "No stable release found"), savedText).joinToString(" · ")
            }
            val available = row.result is ReleaseResult.Available
            val same = local != null && row.release?.let { StoreCatalog.newer(it.tag, local.version) == false } == true
            action.text = when {
                downloading != null -> if (downloading.cancel.get()) t("Annuleren…", "Cancelling…") else t("Annuleren", "Cancel")
                ready[app.repository] != null -> t("Installeren", "Install")
                app.bundled || local != null && (same || !available) -> t("Openen", "Open")
                available && local != null -> t("Bijwerken", "Update")
                available -> t("Installeren", "Install")
                row.checking -> t("Controleren…", "Checking…")
                else -> t("Niet beschikbaar", "Unavailable")
            }
            action.isEnabled = when { downloading != null -> !downloading.cancel.get(); ready[app.repository] != null -> true; app.bundled || local != null && (same || !available) -> true; available -> download == null; else -> false }
            action.contentDescription = action.text.toString() + " " + app.name
        }
    }
    private fun issueText(issue: String?) = when (issue) {
        "rate-limit" -> t("GitHub-limiet bereikt", "GitHub limit reached")
        "server-auth" -> t("Controleer Eigen server", "Check your server settings")
        "permission" -> t("GitHub-toegang geweigerd", "GitHub access denied")
        else -> t("Offline of releases onbereikbaar", "Offline or releases unavailable")
    }

    private fun updateVisible() {
        if (disposed) return
        (getChildAt(0) as? TextView)?.text = t("Pocket Office-apps", "Pocket Office apps")
        emptyText.text = t("Geen apps gevonden", "No apps match"); clearSearch.text = t("Zoekveld wissen", "Clear search")
        val issue = rows.firstNotNullOfOrNull { it.issue }
        val whenToRefresh = if (retryAt > System.currentTimeMillis()) {
            val minute = ((retryAt + 59_999) / 60_000) * 60_000
            val time = android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date(minute))
            t("Opnieuw vanaf $time", "Check again at $time")
        } else t("Kies Vernieuwen", "Choose Refresh")
        status.text = when {
            pending > 0 -> t("Releases controleren…", "Checking releases…")
            issue != null -> issueText(issue) + " · " + whenToRefresh
            rows.any { it.saved } -> t("Bewaarde releases", "Saved releases") + " · " + whenToRefresh
            else -> t("Van GitHub Releases · uitgever tader · Android bevestigt elke installatie", "From GitHub Releases · publisher tader · Android confirms every installation")
        }
        for (i in 0 until list.childCount) (list.getChildAt(i) as? AppRow)?.bind()
    }
    private fun notifyState() { updateVisible(); NativeToolbar.refresh(rootView) }
    fun refreshInstalled() {
        val request = ++installedGeneration
        worker.execute {
            val result = StoreCatalog.apps.filter { !it.bundled }.mapNotNull { app -> StoreInstaller.installed(host.applicationContext, app)?.let { app.packageName to Installed(it.versionName.orEmpty(), StoreInstaller.version(it)) } }.toMap()
            main.post { if (!disposed && installedGeneration == request) { installed = result
                ready.values.filter { value -> result[value.app.packageName]?.code?.let { it >= value.code } == true }.toList().forEach { value -> ready.remove(value.app.repository); downloads.edit().remove(value.app.repository).apply(); value.file.delete() }
                notifyState() } }
        }
    }
    fun refresh() {
        if (pending > 0 || disposed) return
        val epoch = ++generation
        val apps = StoreCatalog.apps.withIndex().filter { !it.value.bundled }; pending = apps.size
        for ((index, app) in apps) {
            val row = rows[index]
            if (row.result == null) network.cached(app)?.let { applyListing(row, it) }
            row.checking = true
        }
        worker.execute {
            val listings = try { network.refresh(apps.map { it.value }) } catch (_: Exception) { emptyMap() }
            main.post {
                if (disposed || generation != epoch) return@post
                retryAt = listings.values.maxOfOrNull { it.retryAt } ?: 0
                for ((index, app) in apps) {
                    val listing = listings[app.repository] ?: network.cached(app, "offline")
                        ?: StoreListing(ReleaseResult.Failed("offline"), "offline")
                    applyListing(rows[index], listing)
                    rows[index].checking = false
                }
                pending = 0
                notifyState()
            }
        }
        notifyState()
    }

    private fun applyListing(row: Row, listing: StoreListing) {
        row.result = listing.result
        row.release = (listing.result as? ReleaseResult.Available)?.release
        row.issue = listing.issue
        row.saved = listing.saved
    }
    private fun open(app: StoreApp) {
        val target = host.packageManager.getLaunchIntentForPackage(app.packageName)
        if (target == null) { inform(t("App kon niet worden geopend.", "Could not open this app.")); return }
        if (app.bundled || app.name == "Pocket Office") target.putExtra("app", if (app.bundled) app.name else "System")
        host.startActivity(target.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
    }
    private fun act(index: Int) {
        val app = StoreCatalog.apps[index]; val row = rows[index]
        download?.takeIf { it.app == app }?.let { task -> task.cancel.set(true); download = null; worker.execute { network.cancel(task.cancel) }; updateVisible(); return }
        ready[app.repository]?.let { install(it); return }
        val local = installed[app.packageName]
        if (app.bundled || local != null && (row.result !is ReleaseResult.Available || row.release?.let { StoreCatalog.newer(it.tag, local.version) == false } == true)) { open(app); return }
        if (download != null) return
        val release = row.release ?: return
        val task = Download(app, AtomicBoolean(), size = release.size); download = task; updateVisible()
        worker.execute {
            var temporary: File? = null
            try {
                val directory = File(host.cacheDir, "appstore"); check(directory.mkdirs() || directory.isDirectory)
                directory.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 86400000L }?.forEach { it.delete() }
                val id = UUID.randomUUID().toString(); temporary = File(directory, "$id.tmp.apk")
                var last = 0L
                network.download(app, release, temporary, task.cancel) { done ->
                    val now = SystemClock.elapsedRealtime()
                    if (now - last > 200) { last = now; main.post { if (!disposed && download === task) { task.done = done; updateVisible() } } }
                }
                if (task.cancel.get()) throw IllegalStateException("cancelled")
                val candidate = StoreInstaller.validate(host.applicationContext, app, release, temporary)
                val verified = File(directory, "$id.apk"); check(temporary.renameTo(verified)); temporary = null
                main.post {
                    if (disposed || task.cancel.get()) { verified.delete(); if (!disposed && download === task) { download = null; updateVisible() }; return@post }
                    download = null; val result = Ready(app, release, verified, StoreInstaller.version(candidate)); ready[app.repository] = result;
                    downloads.edit().putString(app.repository, JSONObject().put("file", verified.name).put("tag", release.tag).put("asset", release.asset).put("url", release.url).put("size", release.size).put("sha256", release.sha256).put("code", result.code).toString()).apply(); updateVisible()
                    if (host.hasWindowFocus()) install(result)
                }
            } catch (e: Exception) {
                temporary?.delete()
                main.post { if (!disposed && download === task) { download = null; updateVisible(); if (!task.cancel.get()) inform(failure(e.message)) } }
            }
        }
    }
    private fun restoreReady() {
        worker.execute {
            for (app in StoreCatalog.apps.filter { !it.bundled }) {
                val saved = downloads.getString(app.repository, null) ?: continue
                var file: File? = null
                try {
                    val json = JSONObject(saved); val name = json.getString("file"); require(StoreApkProvider.validName(name))
                    val directory = File(host.cacheDir, "appstore").canonicalFile
                    val candidateFile = File(directory, name).canonicalFile; require(candidateFile.parentFile == directory && candidateFile.isFile); file = candidateFile
                    val release = StoreRelease(json.getString("tag"), json.getString("asset"), json.getString("url"), json.getLong("size"), json.getString("sha256"))
                    require(StoreCatalog.releaseUrl(app, release) && file.length() == release.size && release.size in 4..StoreCatalog.MAX_APK)
                    val hash = java.security.MessageDigest.getInstance("SHA-256"); file.inputStream().use { input -> val buffer = ByteArray(32768); while (true) { val n = input.read(buffer); if (n < 0) break; hash.update(buffer, 0, n) } }
                    require(hash.digest().joinToString("") { "%02x".format(it.toInt() and 255) } == release.sha256)
                    val candidate = StoreInstaller.validate(host.applicationContext, app, release, file)
                    val value = Ready(app, release, file, StoreInstaller.version(candidate))
                    main.post { if (!disposed && !ready.containsKey(app.repository) && download?.app != app) {
                        if (installed[app.packageName]?.code?.let { it >= value.code } == true) { downloads.edit().remove(app.repository).apply(); value.file.delete() }
                        else ready[app.repository] = value
                        updateVisible()
                    } }
                } catch (_: Exception) { downloads.edit().remove(app.repository).apply(); file?.delete() }
            }
        }
    }
    private fun install(ready: Ready) {
        if (!ready.file.isFile || ready.file.length() != ready.release.size) {
            this.ready.remove(ready.app.repository); downloads.edit().remove(ready.app.repository).apply(); ready.file.delete(); updateVisible()
            inform(t("Het downloadbestand is niet meer beschikbaar. Tik opnieuw op Installeren om het opnieuw te downloaden.", "The downloaded file is no longer available. Tap Install again to download it again.")); return
        }
        if (!StoreInstaller.permitted(host)) {
            EpocDialogBuilder(host).titleUi { t("Installatie toestaan", "Allow installation") }.messageUi { t("Sta Pocket Office in Android toe om apps te installeren. Keer daarna terug en tik op Installeren; opnieuw downloaden is niet nodig.", "Allow Pocket Office to install apps in Android settings. Return here and tap Install; no new download is needed.") }.negativeUi("Annuleren", null).positiveUi("Instellingen") { _, _ -> StoreInstaller.settings(host) }.showUi(); return
        }
        try { StoreInstaller.install(host, ready.file) } catch (_: Exception) { inform(t("Android-installatieprogramma niet beschikbaar.", "Android installer unavailable.")) }
    }
    private fun failure(reason: String?): String = when (reason) {
        "checksum", "size" -> t("Het downloadbestand kwam niet overeen met de release. Probeer opnieuw.", "The download did not match the release. Please retry.")
        "signer" -> t("Deze update gebruikt een andere ondertekening. De bestaande app en gegevens zijn behouden.", "This update uses a different signing key. Your existing app and data are unchanged.")
        "not-newer" -> t("Er staat al eenzelfde of nieuwere versie op dit apparaat.", "This device already has the same or a newer version.")
        "android-version", "architecture" -> t("Deze release is niet geschikt voor dit apparaat.", "This release is not compatible with this device.")
        "wrong-package", "unsigned", "version-name", "invalid-apk" -> t("De app kon niet worden gecontroleerd. Er is niets geïnstalleerd.", "The app could not be verified. Nothing was installed.")
        else -> t("Downloaden mislukt. Controleer de verbinding en probeer opnieuw.", "Download failed. Check the connection and retry.")
    }
    private fun inform(message: String) { if (!disposed && !host.isFinishing && !host.isDestroyed) EpocDialogBuilder(host).titleUi { t("Appwinkel", "App store") }.messageUi(message).positiveUi("Sluiten", null).showUi() }
    fun dispose() { disposed = true; download?.let { task -> task.cancel.set(true); worker.execute { network.cancel(task.cancel) } } }
    override fun menuCommands() = listOf(
        EpocCommand(UiStyle.label("Refresh", "Vernieuwen"), id = "store.refresh", shortcutKey = KeyEvent.KEYCODE_R, shortcutLabel = "Ctrl+R", enabledNow = { pending == 0 }) { refresh() },
        EpocCommand(UiStyle.label("Back to System", "Terug naar System"), id = "store.close", group = "Bestand") { host.finish() })
    override fun statusText(): CharSequence = status.text
}
