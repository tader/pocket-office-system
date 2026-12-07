package nl.tader.system.store

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.os.Looper
import android.view.*
import android.widget.*
import nl.tader.toolkit.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[27])
class StoreWorkspaceTest {
 private lateinit var activity:EpocActivity
 @Before fun setup(){activity=Robolectric.buildActivity(EpocActivity::class.java).setup().visible().get();Ui.setLanguage(activity,"en")}
 @After fun finish(){activity.finish()}
 private fun all(view:View):List<View> = listOf(view)+(if(view is ViewGroup)(0 until view.childCount).flatMap{all(view.getChildAt(it))}else emptyList())
 private fun show(network:StoreNetwork):StoreWorkspace{
  val workspace=StoreWorkspace(activity,network);activity.setContentView(workspace)
  workspace.measure(View.MeasureSpec.makeMeasureSpec(720,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(300,View.MeasureSpec.EXACTLY));workspace.layout(0,0,720,300)
  return workspace
 }
 private fun await(condition:()->Boolean){val until=System.currentTimeMillis()+5000;while(!condition()&&System.currentTimeMillis()<until){Thread.sleep(10);Shadows.shadowOf(Looper.getMainLooper()).idle()};assertTrue(condition())}
 @Test fun refreshDuringBackoffShowsWhenCheckingCanResume() {
  val appContext = activity.applicationContext
  appContext.getSharedPreferences("appstore-catalog", 0).edit().clear().commit()
  var requests = 0
  val network = object : StoreNetwork(appContext) {
   override fun latest(app: StoreApp): ReleaseResult {
    requests++
    return ReleaseResult.Failed("offline")
   }
  }
  val workspace = show(network)
  val refresh = workspace.menuCommands().first()
  await { refresh.enabledNow!!.invoke() }
  assertTrue(workspace.statusText().contains("Check again at"))
  val attempted = requests
  refresh.action()
  await { refresh.enabledNow!!.invoke() }
  assertTrue(workspace.statusText().contains("Check again at"))
  assertEquals(attempted, requests)
  workspace.dispose()
 }

 @Test fun reopenedDirectCatalogShowsSavedStatusDuringTheCacheWindow() {
  val appContext = activity.applicationContext
  appContext.getSharedPreferences("appstore-catalog", 0).edit().clear().commit()
  val apps = StoreCatalog.apps.filterNot { it.bundled }
  val online = object : StoreNetwork(appContext) {
   override fun latest(app: StoreApp) = ReleaseResult.Available(StoreRelease(
    "v1.2.3", "app.apk", "https://github.com/tader/${app.repository}/releases/download/v1.2.3/app.apk", 42, "a".repeat(64)
   ))
  }
  assertTrue(online.refresh(apps).values.all { !it.saved })
  val attempts = java.util.concurrent.atomic.AtomicInteger()
  val offline = object : StoreNetwork(appContext) {
   override fun latest(app: StoreApp): ReleaseResult {
    attempts.incrementAndGet()
    throw java.io.IOException("offline")
   }
  }
  val workspace = show(offline)
  await { workspace.menuCommands().first().enabledNow!!.invoke() }
  assertTrue(workspace.statusText().contains("Saved releases"))
  assertTrue(workspace.statusText().contains("Check again at"))
  assertTrue(all(appRow(workspace)).filterIsInstance<TextView>().any { it.text.contains("v1.2.3 · Saved") })
  assertEquals(0, attempts.get())
  workspace.dispose()
 }

 @Test fun noReleaseStatesRemainUsableAndRefreshEnds(){
  val workspace=show(object:StoreNetwork(){override fun latest(app:StoreApp)=ReleaseResult.Missing})
  await{workspace.menuCommands().first().enabledNow!!.invoke()}
  assertTrue(workspace.statusText().contains("GitHub Releases"));assertTrue(all(workspace).filterIsInstance<Button>().any{it.text=="Unavailable"})
  workspace.dispose()
 }
 @Test fun chatShowsDeniedAccessWithNoInstallActionAfterCachedMissingRelease() {
  val appContext = activity.applicationContext
  appContext.getSharedPreferences("appstore-catalog", 0).edit().clear().commit()
  val chat = StoreCatalog.apps.single { it.packageName == "nl.tader.pocketoffice.chat" }
  val initial = object : StoreNetwork(appContext) {
   override fun latest(app: StoreApp) = ReleaseResult.Missing
  }
  initial.refresh(listOf(chat))
  appContext.getSharedPreferences("appstore-catalog", 0).edit().remove("next").commit()

  val workspace = show(object : StoreNetwork(appContext) {
   override fun latest(app: StoreApp) = ReleaseResult.Failed("permission")
  })
  all(workspace).filterIsInstance<EditText>().single().setText("chat")
  val list = all(workspace).filterIsInstance<ListView>().single()
  assertEquals(1, list.adapter.count)
  await {
   all(appRow(workspace)).filterIsInstance<TextView>().any { it.text == "GitHub access denied" }
  }
  val action = all(appRow(workspace)).filterIsInstance<Button>().single()
  assertFalse(action.isEnabled)
  assertEquals("Unavailable Chat", action.contentDescription)
  workspace.dispose()
 }
 @Test fun networkFailuresAreShownWithoutCrashingOrDroppingBundledApps() {
  val suiteLauncher = ComponentName("nl.tader.pocketoffice", "nl.tader.pocketoffice.TestLauncher")
  val packageManager = Shadows.shadowOf(activity.packageManager)
  packageManager.addActivityIfNotPresent(suiteLauncher).exported = true
  packageManager.addIntentFilterForActivity(suiteLauncher, IntentFilter(Intent.ACTION_MAIN).apply {
   addCategory(Intent.CATEGORY_LAUNCHER)
  })

  val workspace = show(object : StoreNetwork() {
   override fun latest(app: StoreApp): ReleaseResult = throw java.io.IOException("offline")
  })
  try {
   await { workspace.menuCommands().first().enabledNow!!.invoke() }
   assertTrue(all(workspace).filterIsInstance<TextView>().any { it.text.contains("Offline") })

   val list = all(workspace).filterIsInstance<ListView>().single()
   assertTrue(list.adapter.count > list.childCount)
   val scrollStep = list.height / 2
   assertTrue(scrollStep > 0)
   var openAgenda: Button? = null
   for (attempt in 0 until list.adapter.count) {
    openAgenda = all(list).filterIsInstance<Button>().firstOrNull {
     it.contentDescription == "Open Agenda" && it.isEnabled
    }
    if (openAgenda != null) break
    list.scrollListBy(scrollStep)
   }
   assertNotNull("Agenda must have an enabled Open button reachable by scrolling", openAgenda)
   assertTrue(openAgenda!!.performClick())
   val launched = Shadows.shadowOf(activity).nextStartedActivity
   assertEquals(suiteLauncher, launched.component)
   assertEquals("Agenda", launched.getStringExtra("app"))
  } finally {
   workspace.dispose()
  }
 }
 @Test fun searchWorksWhileReleaseChecksComplete(){
  val workspace=show(object:StoreNetwork(){override fun latest(app:StoreApp)=ReleaseResult.NoApk})
  all(workspace).filterIsInstance<EditText>().single().setText("freecell")
  Shadows.shadowOf(Looper.getMainLooper()).idle()
  assertEquals(1,all(workspace).filterIsInstance<ListView>().single().adapter.count)
  workspace.dispose()
 }
 @Test fun disposingDuringRefreshDoesNotUpdateClosedWorkspace(){
  val workspace=show(object:StoreNetwork(){override fun latest(app:StoreApp):ReleaseResult{Thread.sleep(50);return ReleaseResult.Missing}})
  workspace.dispose();Thread.sleep(100);Shadows.shadowOf(Looper.getMainLooper()).idle()
  assertNotNull(workspace.statusText())
 }

 private fun stagedDownload(): Pair<java.io.File,org.json.JSONObject> {
  val app=StoreCatalog.apps[1]
  val file=java.io.File(activity.cacheDir,"appstore/12345678-1234-1234-1234-123456789abc.apk");file.parentFile!!.mkdirs()
  java.util.zip.ZipOutputStream(file.outputStream()).use{it.putNextEntry(java.util.zip.ZipEntry("AndroidManifest.xml"));it.write(byteArrayOf(1,2,3));it.closeEntry()}
  val hash=java.security.MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString(""){"%02x".format(it.toInt()and 255)}
  val certificate=StoreWorkspaceTest::class.java.getResourceAsStream("/store-publisher.der")!!.readBytes()
  val candidate=android.content.pm.PackageInfo().apply{packageName=app.packageName;versionName="0.1.0";versionCode=1;signatures=arrayOf(android.content.pm.Signature(certificate));applicationInfo=android.content.pm.ApplicationInfo().apply{minSdkVersion=27}}
  Shadows.shadowOf(activity.applicationContext.packageManager).setPackageArchiveInfo(file.canonicalPath,candidate)
  val saved=org.json.JSONObject().put("file",file.name).put("tag","v0.1.0").put("asset","app.apk").put("url","https://github.com/tader/${app.repository}/releases/download/v0.1.0/app.apk").put("size",file.length()).put("sha256",hash).put("code",1)
  activity.getSharedPreferences("appstore-ready",0).edit().putString(app.repository,saved.toString()).commit()
  return file to saved
 }
 private fun appRow(workspace:StoreWorkspace):View{val list=all(workspace).filterIsInstance<ListView>().single();return list.adapter.getView(0,null,list)}
 @Test fun verifiedDownloadSurvivesReopeningAndIsRemovedAfterInstall(){
  val (file,_)=stagedDownload();val app=StoreCatalog.apps[1]
  val workspace=show(object:StoreNetwork(){override fun latest(app:StoreApp)=ReleaseResult.Missing})
  all(workspace).filterIsInstance<EditText>().single().setText("freecell")
  await{all(appRow(workspace)).filterIsInstance<Button>().any{it.contentDescription=="Install FreeCell"}}
  val candidate=activity.applicationContext.packageManager.getPackageArchiveInfo(file.canonicalPath,android.content.pm.PackageManager.GET_SIGNATURES)!!
  Shadows.shadowOf(activity.applicationContext.packageManager).installPackage(candidate)
  workspace.refreshInstalled();await{!file.exists()}
  assertNull(activity.getSharedPreferences("appstore-ready",0).getString(app.repository,null));workspace.dispose()
 }
 @Test fun evictedReadyApkReturnsToFreshDownloadState(){
  val (file,saved)=stagedDownload();val app=StoreCatalog.apps[1]
  val release=StoreRelease("v0.1.0","app.apk",saved.getString("url"),saved.getLong("size"),saved.getString("sha256"))
  val workspace=show(object:StoreNetwork(){override fun latest(app:StoreApp)=ReleaseResult.Available(release)})
  all(workspace).filterIsInstance<EditText>().single().setText("freecell")
  await{all(appRow(workspace)).filterIsInstance<TextView>().any{it.text.contains("Verified and ready")}}
  assertTrue(file.delete());all(appRow(workspace)).filterIsInstance<Button>().single().performClick()
  assertNull(activity.getSharedPreferences("appstore-ready",0).getString(app.repository,null))
  assertTrue(all(appRow(workspace)).filterIsInstance<TextView>().none{it.text.contains("Verified and ready")})
  assertEquals("Install",all(appRow(workspace)).filterIsInstance<Button>().single().text.toString());workspace.dispose()
 }
 @Test fun firstInstallRejectsAnotherPublisherCertificate(){
  val (file,saved)=stagedDownload();val app=StoreCatalog.apps[1]
  val candidate=activity.applicationContext.packageManager.getPackageArchiveInfo(file.canonicalPath,android.content.pm.PackageManager.GET_SIGNATURES)!!
  candidate.signatures=arrayOf(android.content.pm.Signature("aa11"))
  Shadows.shadowOf(activity.applicationContext.packageManager).setPackageArchiveInfo(file.canonicalPath,candidate)
  try{StoreInstaller.validate(activity.applicationContext,app,StoreRelease("v0.1.0","app.apk",saved.getString("url"),saved.getLong("size"),saved.getString("sha256")),file.canonicalFile);fail("Wrong publisher should be rejected")}catch(e:IllegalArgumentException){assertEquals("signer",e.message)}
 }
 @Test fun trimmedSearchProvidesEmptyStateAndClearAction(){
  val workspace=show(object:StoreNetwork(){override fun latest(app:StoreApp)=ReleaseResult.Missing})
  val search=all(workspace).filterIsInstance<EditText>().single();search.setText("  freecell  ")
  val list=all(workspace).filterIsInstance<ListView>().single();assertEquals(1,list.adapter.count)
  search.setText("nothing-matches");assertEquals(0,list.adapter.count)
  assertTrue(all(workspace).filterIsInstance<TextView>().any{it.text=="No apps match"})
  all(workspace).filterIsInstance<Button>().single{it.text=="Clear search"}.performClick();assertEquals(StoreCatalog.apps.size,list.adapter.count);workspace.dispose()
 }
}
