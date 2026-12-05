package nl.tader.system.store

import android.app.Activity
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
 @Test fun noReleaseStatesRemainUsableAndRefreshEnds(){
  val workspace=show(object:StoreNetwork(){override fun latest(app:StoreApp)=ReleaseResult.Missing})
  await{workspace.menuCommands().first().enabledNow!!.invoke()}
  assertTrue(workspace.statusText().contains("GitHub Releases"));assertTrue(all(workspace).filterIsInstance<Button>().any{it.text=="Unavailable"})
  workspace.dispose()
 }
 @Test fun networkFailuresAreShownWithoutCrashingOrDroppingBundledApps(){
  val workspace=show(object:StoreNetwork(){override fun latest(app:StoreApp):ReleaseResult{throw java.io.IOException("offline")}})
  await{workspace.menuCommands().first().enabledNow!!.invoke()}
  assertTrue(all(workspace).filterIsInstance<TextView>().any{it.text.contains("Offline")})
  assertTrue(all(workspace).filterIsInstance<Button>().any{it.text=="Open"})
  workspace.dispose()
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
 @Test fun verifiedDownloadSurvivesReopeningAndIsRemovedAfterInstall(){
  val app=StoreCatalog.apps[1]
  val file=java.io.File(activity.cacheDir,"appstore/12345678-1234-1234-1234-123456789abc.apk");file.parentFile!!.mkdirs()
  java.util.zip.ZipOutputStream(file.outputStream()).use{it.putNextEntry(java.util.zip.ZipEntry("AndroidManifest.xml"));it.write(byteArrayOf(1,2,3));it.closeEntry()}
  val hash=java.security.MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString(""){"%02x".format(it.toInt()and 255)}
  val candidate=android.content.pm.PackageInfo().apply{packageName=app.packageName;versionName="0.1.0";versionCode=1;signatures=arrayOf(android.content.pm.Signature("aa11"));applicationInfo=android.content.pm.ApplicationInfo().apply{minSdkVersion=27}}
  Shadows.shadowOf(activity.applicationContext.packageManager).setPackageArchiveInfo(file.canonicalPath,candidate)
  val saved=org.json.JSONObject().put("file",file.name).put("tag","v0.1.0").put("asset","app.apk").put("url","https://github.com/tader/${app.repository}/releases/download/v0.1.0/app.apk").put("size",file.length()).put("sha256",hash).put("code",1)
  activity.getSharedPreferences("appstore-ready",0).edit().putString(app.repository,saved.toString()).commit()
  StoreInstaller.validate(activity.applicationContext,app,StoreRelease("v0.1.0","app.apk",saved.getString("url"),file.length(),hash),file.canonicalFile)
  val workspace=show(object:StoreNetwork(){override fun latest(app:StoreApp)=ReleaseResult.Missing})
  all(workspace).filterIsInstance<EditText>().single().setText("freecell")
  val list=all(workspace).filterIsInstance<ListView>().single()
  await{all(list.adapter.getView(0,null,list)).filterIsInstance<Button>().any{it.contentDescription=="Install FreeCell"}}
  Shadows.shadowOf(activity.applicationContext.packageManager).installPackage(candidate)
  workspace.refreshInstalled()
  await{!file.exists()}
  assertNull(activity.getSharedPreferences("appstore-ready",0).getString(app.repository,null))
  workspace.dispose()
 }

}
