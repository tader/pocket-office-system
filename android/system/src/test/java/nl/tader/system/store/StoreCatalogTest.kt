package nl.tader.system.store

import org.json.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.*
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[27])
class StoreCatalogTest {
 private val app=StoreCatalog.apps[1]
 private fun asset(name:String="FreeCell.apk",digest:String="sha256:"+"a".repeat(64),repo:String=app.repository)=JSONObject().put("name",name).put("size",100).put("state","uploaded").put("digest",digest).put("browser_download_url","https://github.com/tader/$repo/releases/download/v0.1.0/$name")
 private fun release(vararg assets:JSONObject)=JSONObject().put("tag_name","v0.1.0").put("assets",JSONArray(assets.toList()))
 @Test fun signedUniversalApkIsSelectedWithItsIntegrityMetadata(){
  val parsed=StoreCatalog.parse(app,release(asset()),listOf("arm64-v8a")) as ReleaseResult.Available
  assertEquals("FreeCell.apk",parsed.release.asset);assertEquals("a".repeat(64),parsed.release.sha256)
 }
 @Test fun unsignedTestAndLibraryArtifactsAreNeverOffered(){
  assertEquals(ReleaseResult.NoApk,StoreCatalog.parse(app,release(asset("play-release-unsigned.apk"),asset("suite-debug-androidTest.apk"),asset("freecell-release.aar")),listOf("arm64-v8a")))
 }
 @Test fun absentOrMalformedChecksumPreventsInstall(){
  assertEquals(ReleaseResult.NoChecksum,StoreCatalog.parse(app,release(asset(digest="")),listOf("arm64-v8a")))
  assertEquals(ReleaseResult.NoChecksum,StoreCatalog.parse(app,release(asset(digest="sha256:bad")),listOf("arm64-v8a")))
 }
 @Test fun wrongPublisherAndAmbiguousApksAreNotOffered(){
  assertEquals(ReleaseResult.NoApk,StoreCatalog.parse(app,release(asset(repo="pocket-office-other")),listOf("arm64-v8a")))
  assertEquals(ReleaseResult.NoApk,StoreCatalog.parse(app,release(asset("one.apk"),asset("two.apk")),listOf("arm64-v8a")))
 }
 @Test fun assetMustBelongToExactReleaseTagAndFilename(){
  assertEquals(ReleaseResult.NoApk,StoreCatalog.parse(app,release(asset().put("browser_download_url","https://github.com/tader/${app.repository}/releases/download/v9/FreeCell.apk")),listOf("arm64-v8a")))
  assertEquals(ReleaseResult.NoApk,StoreCatalog.parse(app,release(asset().put("browser_download_url","https://github.com/tader/${app.repository}/releases/download/v0.1.0/other.apk")),listOf("arm64-v8a")))
 }
 @Test fun architectureMustMatchAndUniversalTakesPriority(){
  val parsed=StoreCatalog.parse(app,release(asset("app-arm64-v8a.apk"),asset("app-x86_64.apk")),listOf("arm64-v8a")) as ReleaseResult.Available
  assertEquals("app-arm64-v8a.apk",parsed.release.asset)
  assertEquals(ReleaseResult.NoApk,StoreCatalog.parse(app,release(asset("app-x86_64.apk")),listOf("arm64-v8a")))
  assertEquals("FreeCell.apk",(StoreCatalog.parse(app,release(asset(),asset("app-arm64-v8a.apk")),listOf("arm64-v8a")) as ReleaseResult.Available).release.asset)
 }
 @Test fun draftAndPrereleaseAreNotStableUpdates(){
  assertEquals(ReleaseResult.Missing,StoreCatalog.parse(app,release(asset()).put("draft",true),emptyList()))
  assertEquals(ReleaseResult.Missing,StoreCatalog.parse(app,release(asset()).put("prerelease",true),emptyList()))
 }
 @Test fun urlPolicyRejectsDowngradesOtherHostsCredentialsAndTraversal(){
  assertFalse(StoreCatalog.assetUrl(app,"https://github.com/tader/${app.repository}/releases/download/../bad.apk"))
  assertFalse(StoreCatalog.assetUrl(app,"https://evil.invalid/tader/${app.repository}/releases/download/v1/a.apk"))
  assertFalse(StoreCatalog.redirectUrl("http://release-assets.githubusercontent.com/file"))
  assertFalse(StoreCatalog.redirectUrl("https://user:pass@github.com/file"))
  assertFalse(StoreCatalog.redirectUrl("https://github.com.evil.invalid/file"))
  assertTrue(StoreCatalog.redirectUrl("https://release-assets.githubusercontent.com/file?signature=temporary"))
 }
 @Test fun installedVersionsAreNotDowngradedByTheCatalog(){
  assertEquals(false,StoreCatalog.newer("v0.2.0","0.2.0"));assertEquals(false,StoreCatalog.newer("v0.1.9","0.2.0"))
  assertEquals(true,StoreCatalog.newer("v0.2.0","0.1.0.900"));assertNull(StoreCatalog.newer("v0.2.0","development"))
 }
 @Test fun installerPolicyRequiresPackageVersionAndSignerContinuity(){
  assertTrue(StoreInstaller.compatible(app.packageName,null,emptySet(),app.packageName,1,setOf("publisher")))
  assertTrue(StoreInstaller.compatible(app.packageName,1,setOf("publisher"),app.packageName,2,setOf("publisher")))
  assertFalse(StoreInstaller.compatible(app.packageName,2,setOf("publisher"),app.packageName,2,setOf("publisher")))
  assertFalse(StoreInstaller.compatible(app.packageName,2,setOf("publisher"),app.packageName,3,setOf("other")))
  assertFalse(StoreInstaller.compatible(app.packageName,null,emptySet(),"other.package",1,setOf("publisher")))
  assertFalse(StoreInstaller.compatible(app.packageName,null,emptySet(),app.packageName,1,emptySet()))
 }
 @Test fun downloadIntegrityRejectsCorruptOversizedTruncatedAndCancelledTransfers(){
  val dir=java.nio.file.Files.createTempDirectory("store-download-test").toFile()
  try {
   val bytes="PK12fixture".toByteArray();val hash=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it.toInt()and 255)}
   val file=File(dir,"candidate.tmp.apk")
   StoreDownload.copy(ByteArrayInputStream(bytes),file,bytes.size.toLong(),hash,AtomicBoolean(false)){}
   assertArrayEquals(bytes,file.readBytes())
   for((size,sha,cancel)in listOf(Triple(bytes.size.toLong(),"0".repeat(64),false),Triple(bytes.size-1L,hash,false),Triple(bytes.size+1L,hash,false),Triple(bytes.size.toLong(),hash,true))){
    try{StoreDownload.copy(ByteArrayInputStream(bytes),file,size,sha,AtomicBoolean(cancel)){};fail("Transfer should fail")}catch(_:IllegalArgumentException){}catch(_:IllegalStateException){}
   }
  }finally{dir.deleteRecursively()}
 }
 @Test fun providerAcceptsOnlyVerifiedUuidApks(){
  assertTrue(StoreApkProvider.validName("12345678-1234-1234-1234-123456789abc.apk"))
  for(name in listOf("../app.apk","secret.xml","candidate.tmp.apk","app.apk","12345678-1234-1234-1234-123456789abc.apk/other"))assertFalse(name,StoreApkProvider.validName(name))
 }
}
