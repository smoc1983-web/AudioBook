package com.audiobookdownloader
import android.app.DownloadManager
import org.junit.Assert.*
import org.junit.Test
class DownloadObservationTest {
 private val row=QueuedChapter("key","Book","Chapter","https://cdn.example/1.mp3",job=42,state="active",bytes=512,total=1024)
 @Test fun unavailableProviderRetainsActiveJobAndProgress(){assertEquals(row,abDownloadObservation(row,null,-1,-1,false))}
 @Test fun pausedNetworkPreservesKnownTotalAndProgress(){
  val paused=abDownloadObservation(row,DownloadManager.STATUS_PAUSED,-1,-1)
  assertEquals("active",paused.state);assertEquals(42L,paused.job);assertEquals(512L,paused.bytes);assertEquals(1024L,paused.total)
  assertTrue(paused.error.contains("сети"));assertEquals("",abDownloadObservation(paused,DownloadManager.STATUS_RUNNING,600,-1).error)
 }
 @Test fun genuineTerminalStatesRemainVisible(){
  for(status in listOf(null,DownloadManager.STATUS_FAILED)){val result=abDownloadObservation(row,status,-1,-1);assertEquals("error",result.state);assertEquals(row.job,result.job);assertEquals(row.bytes,result.bytes)}
  assertEquals("verifying",abDownloadObservation(row,DownloadManager.STATUS_SUCCESSFUL,1024,1024).state)
 }

 @Test fun validationRetainsKnownTransferSizeWhenAndroidOmitsIt(){
  val verifying=abDownloadObservation(row,DownloadManager.STATUS_SUCCESSFUL,-1,-1)
  assertEquals("verifying",verifying.state);assertEquals(row.bytes,verifying.bytes);assertEquals(row.total,verifying.total)
 }
 @Test fun transferRateUsesElapsedBytesAndResetsOnPauseStallAndJobChange() {
  fun sample(item:QueuedChapter, bytes:Long, at:Long) =
      abDownloadObservation(item, DownloadManager.STATUS_RUNNING, bytes, 4096, nowMs=at)
  val first=sample(row,512,1000)
  val next=sample(first,1536,2000)
  assertEquals(1024L,next.rate!!.bytesPerSecond)
  assertEquals(3L,next.rate!!.remainingSeconds(next.total))
  assertEquals(null,next.rate!!.remainingSeconds(-1))
  assertEquals(0L,sample(next,1536,18000).rate!!.bytesPerSecond)
  assertEquals(0L,sample(next.copy(job=43),2048,3000).rate!!.bytesPerSecond)
  assertNull(abDownloadObservation(next,DownloadManager.STATUS_PAUSED,1536,-1).rate)
 }
 @Test fun lowStorageIsActionableAndNeverAutomaticallyRetried(){
  val result=abDownloadObservation(row,DownloadManager.STATUS_FAILED,512,1024,reason=DownloadManager.ERROR_INSUFFICIENT_SPACE)
  assertTrue(result.error.contains("места"))
  assertEquals(-1L,QueueRecoveryRules.retryDelay(DownloadManager.ERROR_INSUFFICIENT_SPACE,0))
 }

}
