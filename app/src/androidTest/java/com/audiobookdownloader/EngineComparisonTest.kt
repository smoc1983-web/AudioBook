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
                            report.appendText(JSONObject().put("engine", engine).put("mode", kind).put("round", round)
                                .put("serviceStartedMs", startedState).put("firstPublishedPositionMs", firstProgress)
                                .put("observedBufferingMs", observedBuffering).put("processCpuMs", cpuMs)
                                .put("audioSession", sessionId).put("eqAvailable", eqAvailable)
                                .put("appPssKiB", memory.totalPss).toString() + "\n")
                        }
                    }
                } finally { finishPlaybackFixture(context) }
            }
        } finally { file.delete() }
    }

    @Test fun onlineProgressWithActivityClosedAndScreenOff() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        assumeTrue("Requires paired engine QA fixture", InstrumentationRegistry.getArguments().containsKey("qaEngine"))
        val context = ApplicationProvider.getApplicationContext<Context>()
        val device = UiDevice.getInstance(instrumentation)
        val power = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val title = "QA background"
        val prefs = context.getSharedPreferences("audiobook_downloader", 0)
        val source = "http://127.0.0.1:8765/chapter.wav"
        saveEqSettings(prefs, eqBookKey(title), EqSettings(1, 0))
        try {
            // Close the real Activity while the screen is still on. The audio service must continue.
            ActivityScenario.launch(MainActivity::class.java).use {
                PlaybackService.play(context, title, "online", listOf(ServiceTrack("01", source, 40000)), 0)
                val until = SystemClock.elapsedRealtime() + 30000
                while (PlaybackService.state.value.let { it.bookTitle != title || it.positionMs < 500 }) {
                    check(SystemClock.elapsedRealtime() < until) { "Chapter did not start" }
                    SystemClock.sleep(75)
                }
            }
            device.sleep()
            val before = PlaybackService.state.value.positionMs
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
            PlaybackService.stop(context, true)
            prefs.edit().remove(eqBookKey(title)).apply()
        }
    }
}
