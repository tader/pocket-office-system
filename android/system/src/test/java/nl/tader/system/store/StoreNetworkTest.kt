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
