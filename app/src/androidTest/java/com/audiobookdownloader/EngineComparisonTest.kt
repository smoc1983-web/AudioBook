package com.audiobookdownloader

import android.content.Context
import android.os.Debug
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.net.URL

class EngineComparisonTest {
    @Test fun sameChapterThroughPlaybackService() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val engine = InstrumentationRegistry.getArguments().getString("qaEngine")
        assumeTrue("Requires paired engine QA fixture", engine in listOf("platform", "media3"))
        val context = ApplicationProvider.getApplicationContext<Context>()
        val online = "http://127.0.0.1:8765/chapter.wav"
        val file = File(context.cacheDir, "qa-engine-chapter.wav")
        URL(online).openStream().use { input -> file.outputStream().use { input.copyTo(it) } }
        val report = File(context.filesDir, "qa-engine.jsonl")
        report.writeText("")
        val prefs = context.getSharedPreferences("audiobook_downloader", 0)
        prefs.edit().putBoolean("sleep_sched_enabled", false).putFloat("playback_speed", 1f)
            .putInt("release_notes_seen_code", BuildConfig.VERSION_CODE).commit()
        context.getSharedPreferences("preview_updates", 0).edit().putBoolean("auto", false).commit()
        try {
            ActivityScenario.launch(MainActivity::class.java).use {
                try {
                    repeat(3) { round ->
                        val sources = listOf("local" to file.path, "online" to online)
                        for ((kind, source) in if (round % 2 == 0) sources else sources.reversed()) {
                            val title = "QA engine $kind $round"
                            val started = SystemClock.elapsedRealtime()
                            val cpuStart = Process.getElapsedCpuTime()
                            PlaybackService.play(context, title, kind, listOf(ServiceTrack("01", source, 40000)), 0)
                            var firstProgress = 0L
                            var startedState = 0L
                            var observedBuffering = 0L
                            var sampleAt = started
                            var buffering = false
                            while (true) {
                                val now = SystemClock.elapsedRealtime()
                                val state = PlaybackService.state.value
                                check(now - started < 30000) { "No decoder progress: $state" }
                                if (state.bookTitle == title) {
                                    assertTrue(state.error, state.error.isBlank())
                                    assertEquals(0, state.trackIndex)
                                    if (buffering) observedBuffering += now - sampleAt
                                    buffering = state.playbackNote.contains("Ожидание данных")
                                    if (state.isPlaying && startedState == 0L) startedState = now - started
                                    if (state.positionMs > 0 && firstProgress == 0L) firstProgress = now - started
                                    if (state.positionMs >= 3000) break
                                }
                                sampleAt = now
                                SystemClock.sleep(25)
                            }
                            val cpuMs = Process.getElapsedCpuTime() - cpuStart
                            val serviceClass = PlaybackService::class.java
                            var sessionId = 0
                            instrumentation.runOnMainSync {
                                val instance = serviceClass.getDeclaredField("instance").apply { isAccessible = true }.get(null)
                                val player = serviceClass.getDeclaredField("mediaPlayer").apply { isAccessible = true }.get(instance)
                                val expected = if (engine == "platform") "android.media.MediaPlayer"
                                               else "com.audiobookdownloader.QaExoPlayer"
                                assertEquals("Actual service backend", expected, player.javaClass.name)
                                val effects = serviceClass.getDeclaredField("audioFx").apply { isAccessible = true }
                                    .get(instance) as AudioFx
                                sessionId = effects.sessionId
                                assertEquals((player as ServicePlaybackEngine).audioSessionId, sessionId)
                                assertTrue("An audio session is required for effects", sessionId > 0)
                            }
                            val memory = Debug.MemoryInfo().also { Debug.getMemoryInfo(it) }
                            val eqAvailable = PlaybackService.state.value.eqAvailable
                            if (round == 2) {
                                checkScreenOffPlayback(context, title)
                            }
                            report.appendText(JSONObject().put("engine", engine).put("mode", kind).put("round", round)
                                .put("serviceStartedMs", startedState).put("firstPublishedPositionMs", firstProgress)
                                .put("observedBufferingMs", observedBuffering).put("processCpuMs", cpuMs)
                                .put("audioSession", sessionId).put("eqAvailable", eqAvailable)
                                .put("screenOffTested", round == 2).put("appPssKiB", memory.totalPss).toString() + "\n")
                            PlaybackService.stop(context, true)
                            val stopAt = SystemClock.elapsedRealtime()
                            while (PlaybackService.state.value.hasSelection) {
                                check(SystemClock.elapsedRealtime() - stopAt < 10000) { "Stop timed out" }
                                SystemClock.sleep(25)
                            }
                        }
                    }
                } finally { finishPlaybackFixture(context) }
            }
        } finally { file.delete() }
    }
    private fun checkScreenOffPlayback(context: Context, title: String) {
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        val power = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val before = PlaybackService.state.value.positionMs
        val attrs = context.getSharedPreferences("audiobook_downloader", 0)
        saveEqSettings(attrs, eqBookKey(title), EqSettings(1, 0))
        PlaybackService.refreshSettings(context)
        try {
            device.sleep()
            val until = SystemClock.elapsedRealtime() + 12000
            while (true) {
                val state = PlaybackService.state.value
                assertTrue(state.error, state.error.isBlank())
                if (!power.isInteractive && state.bookTitle == title && state.isPlaying &&
                    state.trackIndex == 0 && state.positionMs >= before + 2000) break
                check(SystemClock.elapsedRealtime() < until) { "No progress with screen off: $state" }
                SystemClock.sleep(75)
            }
        } finally {
            device.wakeUp()
            device.executeShellCommand("wm dismiss-keyguard")
            attrs.edit().remove(eqBookKey(title)).apply()
        }
    }

}
