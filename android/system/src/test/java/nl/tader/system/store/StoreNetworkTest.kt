package nl.tader.system.store

import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.*
import java.net.*
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[27])
class StoreNetworkTest {
 private val context get() = org.robolectric.RuntimeEnvironment.getApplication()
 private val apps = StoreCatalog.apps.filterNot { it.bundled }
 private data class Reply(val code: Int, val json: String = "", val headers: Map<String, String> = emptyMap())
 private data class Request(val url: String, val authorization: String?, val followsRedirects: Boolean)

 @Before fun clearCatalog() {
  context.getSharedPreferences("appstore-catalog", 0).edit().clear().commit()
  context.getSharedPreferences("chat-server", 0).edit().clear().commit()
 }

 private fun network(requests: MutableList<Request>, reply: (String) -> Reply) =
  StoreNetwork(context, deviceToken = { "test-device" }) { url ->
   object : HttpURLConnection(URL(url)) {
    val result = reply(url)
    var observed = false
    override fun connect() {}
    override fun usingProxy() = false
    override fun disconnect() {}
    override fun getResponseCode(): Int {
     if (!observed) requests.add(Request(url, getRequestProperty("Authorization"), instanceFollowRedirects))
     observed = true
     return result.code
    }
    override fun getHeaderField(name: String) = result.headers[name]
    override fun getInputStream() = result.json.byteInputStream()
    override fun getErrorStream() = result.json.byteInputStream()
   }
  }

 private fun bind() {
  context.getSharedPreferences("chat-server", 0).edit().putString("url", "https://office.example").commit()
 }

 private fun release(app: StoreApp): String = """
  {"tag_name":"v1.2.3","assets":[{"name":"app.apk","state":"uploaded","size":42,
   "browser_download_url":"https://github.com/tader/${app.repository}/releases/download/v1.2.3/app.apk",
   "digest":"sha256:${"a".repeat(64)}"}]}
 """.trimIndent()

 @Test fun boundServerUsesDeviceAuthAndKeepsAUsableCatalogAfterRestartOffline() {
  bind()
  val requests = mutableListOf<Request>()
  val catalog = apps.joinToString(",") { app -> "\"${app.repository}\":{\"release\":${release(app)},\"issue\":null}" }
  val online = network(requests) { Reply(200, """{"releases":{$catalog},"retryAfter":null}""") }
  val result = online.refresh(apps)
  assertTrue(result.values.all { it.result is ReleaseResult.Available && !it.saved })
  assertEquals(listOf(Request("https://office.example/v1/store/catalog", "Bearer test-device", false)), requests)

  context.getSharedPreferences("appstore-catalog", 0).edit().remove("next").commit()
  val offline = network(requests) { throw IOException("offline") }
  assertTrue(apps.all { offline.cached(it)?.result is ReleaseResult.Available })
  assertTrue(offline.refresh(apps).values.all { it.result is ReleaseResult.Available && it.issue == "offline" && it.saved })
 }

 @Test fun chatDistinguishesAnOmittedEntryFromNoReleaseAndPermissionDenied() {
  bind()
  val chat = apps.single { it.packageName == "nl.tader.pocketoffice.chat" }
  assertEquals("pocket-office-chat", chat.repository)
  assertEquals(1, StoreCatalog.apps.count { it.repository == chat.repository })

  fun listing(entries: String): StoreListing {
   context.getSharedPreferences("appstore-catalog", 0).edit().remove("next").commit()
   return network(mutableListOf()) { Reply(200, """{"releases":{$entries}}""") }
    .refresh(listOf(chat)).getValue(chat.repository)
  }

  assertEquals(ReleaseResult.Failed("unavailable"), listing("").result)
  assertEquals(ReleaseResult.Missing, listing(""""pocket-office-chat":{"release":null}""").result)
  val denied = listing(""""pocket-office-chat":{"release":null,"issue":"permission"}""")
  assertEquals("permission", denied.issue)
  assertFalse(denied.result is ReleaseResult.Available)
 }

 @Test fun oldServerProbesOnceAndDirectRateLimitStopsTheCatalogScan() {
  bind()
  val requests = mutableListOf<Request>()
  val oldServer = network(requests) { url ->
   if (url.startsWith("https://office.example/")) Reply(404)
   else Reply(429, headers = mapOf("Retry-After" to "120"))
  }
  assertTrue(oldServer.refresh(apps).values.all { it.issue == "rate-limit" })
  assertEquals(2, requests.size)
  assertEquals("Bearer test-device", requests[0].authorization)
  assertNull(requests[1].authorization)
  assertFalse(requests[1].followsRedirects)
  oldServer.refresh(apps)
  assertEquals(2, requests.size)
  context.getSharedPreferences("appstore-catalog", 0).edit().remove("next").commit()
  assertTrue(oldServer.refresh(apps).values.all { it.issue == "rate-limit" })
  assertEquals(3, requests.size)
  assertEquals(1, requests.count { it.authorization != null })
 }

 @Test fun brokeredStaleReleaseSurvivesClientCooldownAndServerRedirectIsRefused() {
  bind()
  val requests = mutableListOf<Request>()
  val catalog = apps.joinToString(",") { app -> "\"${app.repository}\":{\"release\":${release(app)},\"issue\":\"rate-limit\"}" }
  val online = network(requests) { Reply(200, """{"releases":{$catalog},"retryAfter":120}""") }
  val stale = online.refresh(apps)
  assertTrue(stale.values.all { it.result is ReleaseResult.Available && it.issue == "rate-limit" && it.saved })
  assertEquals(stale, online.refresh(apps))
  assertEquals(1, requests.size)

  context.getSharedPreferences("appstore-catalog", 0).edit().remove("next").commit()
  val redirected = network(requests) { Reply(302, headers = mapOf("Location" to "https://another.example/")) }
  assertTrue(redirected.refresh(apps).values.all { it.result is ReleaseResult.Available && it.issue == "unavailable" })
  assertEquals(2, requests.size)
  assertTrue(requests.all { it.url == "https://office.example/v1/store/catalog" && !it.followsRedirects })
 }

 @Test fun direct404KeepsTheSavedReleaseAfterAValidFetch() {
  val requests = mutableListOf<Request>()
  var missing = false
  val client = network(requests) { url ->
   val app = apps.single { url.contains("/${it.repository}/") }
   if (missing) Reply(404) else Reply(200, release(app))
  }
  assertTrue(client.refresh(apps).values.all { it.result is ReleaseResult.Available })
  context.getSharedPreferences("appstore-catalog", 0).edit().remove("next").commit()
  missing = true
  val stale = client.refresh(apps)
  assertTrue(stale.values.all { it.result is ReleaseResult.Available && it.saved && it.issue == "unavailable" })
 }

 @Test fun permissionFailureDoesNotTriggerDirectFallbackOrSharedRateLimit() {
  bind()
  val serverRequests = mutableListOf<Request>()
  val bound = network(serverRequests) { Reply(403) }
  assertTrue(bound.refresh(apps).values.all { it.issue == "server-auth" })
  assertEquals(1, serverRequests.size)

  context.getSharedPreferences("chat-server", 0).edit().clear().commit()
  val directRequests = mutableListOf<Request>()
  val direct = network(directRequests) { Reply(403, """{"message":"Resource not accessible"}""") }
  assertTrue(direct.refresh(apps).values.all { it.issue == "permission" })
  assertEquals(apps.size, directRequests.size)
 }
 @Test fun cancellationInterruptsBlockedConnection(){
  val entered=CountDownLatch(1);val disconnected=CountDownLatch(1)
  val connection=object:HttpURLConnection(URL("https://github.com/")){
   override fun connect(){};override fun usingProxy()=false
   override fun disconnect(){disconnected.countDown()}
   override fun getResponseCode():Int{entered.countDown();disconnected.await(5,TimeUnit.SECONDS);throw IOException("closed")}
  }
  val network=StoreNetwork{connection};val flag=AtomicBoolean(false)
  val app=StoreCatalog.apps[1];val release=StoreRelease("v0.1.0","app.apk","https://github.com/tader/${app.repository}/releases/download/v0.1.0/app.apk",4,"a".repeat(64))
  val file=File.createTempFile("store-transfer",".apk")
  val thread=Thread{try{network.download(app,release,file,flag){}}catch(_:IOException){}}
  try{thread.start();assertTrue(entered.await(2,TimeUnit.SECONDS));network.cancel(flag);thread.join(1000);assertFalse(thread.isAlive);assertTrue(flag.get())}finally{disconnected.countDown();thread.join(2000);file.delete()}
 }
}
