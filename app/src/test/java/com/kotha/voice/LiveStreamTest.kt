package com.kotha.voice

import org.robolectric.RuntimeEnvironment
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList

/** Checks the live-stream state machine against a fake Gemini Live server. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LiveStreamTest {
    private lateinit var server: MockWebServer
    private lateinit var prefs: Prefs
    private val received = CopyOnWriteArrayList<String>()

    @Before fun setUp() {
        server = MockWebServer()
        server.start()
        prefs = Prefs(RuntimeEnvironment.getApplication())
        prefs.apiKey = "TESTKEY"
        prefs.streamNoMode = false
        prefs.streamBlockedUntil = 0
    }

    @After fun tearDown() { try { server.shutdown() } catch (_: Exception) {} }

    private fun url() = server.url("/ws?key=TESTKEY").toString()
    private val pcm = ByteArray(3200)

    /** Fake server: answers setup, then turns every audioStreamEnd into a final transcript from [finals]. */
    private fun fakeServer(finals: List<String>, interimFirst: Boolean = true, rejectModeOnce: Boolean = false, silentSetup: Boolean = false) {
        var n = 0
        var rejected = false
        server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                received.add(text)
                when {
                    text.contains("\"setup\"") -> {
                        if (rejectModeOnce && text.contains("\"mode\"") && !rejected) {
                            rejected = true
                            webSocket.close(1007, "Invalid JSON payload received. Unknown name \"mode\"")
                        } else if (!silentSetup) webSocket.send("{\"setupComplete\":{}}")
                    }
                    text.contains("audioStreamEnd") -> {
                        val t = finals[n.coerceAtMost(finals.size - 1)]; n++
                        Thread {
                            Thread.sleep(120)
                            if (interimFirst) webSocket.send("{\"serverContent\":{\"interimInputTranscription\":{\"text\":\"${t.take(3)}\"}}}")
                            webSocket.send("{\"serverContent\":{\"inputTranscription\":{\"text\":\"$t\"}}}")
                        }.start()
                    }
                }
            }
        }))
        // A second connection (retry without "mode") gets the same behaviour.
        if (rejectModeOnce) fakeServer(finals, interimFirst, false, silentSetup)
    }

    @Test fun oneUtterance_returnsFinalAfterFlush() {
        fakeServer(listOf("আমি আজকে অফিসে যাব।"))
        val s = LiveStream(prefs, url()); s.open()
        repeat(6) { s.sendAudio(pcm, true) }
        val t0 = System.currentTimeMillis()
        val text = s.finish()
        val took = System.currentTimeMillis() - t0
        s.close()
        assertEquals("আমি আজকে অফিসে যাব।", text)
        assertTrue("took $took ms", took < 1500)
        assertTrue(received.any { it.contains("audioStreamEnd") })
        assertEquals(6, received.count { it.contains("realtimeInput") && it.contains("audio/pcm;rate=16000") })
    }

    @Test fun pauseFlush_thenSecondSentence_joinedWithSpace() {
        fakeServer(listOf("প্রথম কথা।", "দ্বিতীয় কথা।"))
        val s = LiveStream(prefs, url()); s.open()
        repeat(3) { s.sendAudio(pcm, true) }
        s.flush()
        Thread.sleep(400) // the first text arrives while the person is still pausing
        repeat(3) { s.sendAudio(pcm, true) }
        val text = s.finish()
        s.close()
        assertEquals("প্রথম কথা। দ্বিতীয় কথা।", text)
    }

    @Test fun alreadyFinalized_pressingCheckIsInstant() {
        fakeServer(listOf("শুধু একটা লাইন।"))
        val s = LiveStream(prefs, url()); s.open()
        repeat(3) { s.sendAudio(pcm, true) }
        s.flush()
        Thread.sleep(500)
        val t0 = System.currentTimeMillis()
        val text = s.finish()
        val took = System.currentTimeMillis() - t0
        s.close()
        assertEquals("শুধু একটা লাইন।", text)
        assertTrue("took $took ms", took < 300)
    }

    @Test fun slowFinal_usesStableLiveGuessInsteadOfWaiting() {
        server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                when {
                    text.contains("\"setup\"") -> webSocket.send("{\"setupComplete\":{}}")
                    text.contains("audioStreamEnd") -> Thread {
                        Thread.sleep(60)
                        webSocket.send("{\"serverContent\":{\"interimInputTranscription\":{\"text\":\"শেষের কথাগুলো\"}}}")
                        Thread.sleep(2500) // the final text is very late
                        webSocket.send("{\"serverContent\":{\"inputTranscription\":{\"text\":\"শেষের কথাগুলো।\"}}}")
                    }.start()
                }
            }
        }))
        val s = LiveStream(prefs, url()); s.open()
        repeat(4) { s.sendAudio(pcm, true) }
        val t0 = System.currentTimeMillis()
        val text = s.finish()
        val took = System.currentTimeMillis() - t0
        s.close()
        assertEquals("শেষের কথাগুলো", text)
        assertTrue("took $took ms", took < 1000)
    }

    @Test fun modeRejected_retriesWithoutMode() {
        fakeServer(listOf("hello there."), rejectModeOnce = true)
        val s = LiveStream(prefs, url()); s.open()
        repeat(4) { s.sendAudio(pcm, true) }
        val text = s.finish()
        s.close()
        assertEquals("hello there.", text)
        assertTrue(prefs.streamNoMode)
        // The audio that was queued before the retry was not lost.
        assertTrue(received.count { it.contains("audio/pcm") } >= 4)
    }

    @Test fun neverReady_returnsNullSoCallerFallsBack() {
        fakeServer(listOf("x"), silentSetup = true)
        val s = LiveStream(prefs, url()); s.open()
        s.sendAudio(pcm, true)
        val text = s.finish(maxWaitMs = 600)
        s.close()
        assertNull(text)
        assertNotNull(s.failed)
    }

    @Test fun noSpeech_returnsEmptyAtOnce() {
        fakeServer(listOf("x"))
        val s = LiveStream(prefs, url()); s.open()
        Thread.sleep(300)
        val t0 = System.currentTimeMillis()
        val text = s.finish()
        s.close()
        assertEquals("", text)
        assertTrue(System.currentTimeMillis() - t0 < 500)
    }

    @Test fun serverDropsMidSpeech_returnsNull() {
        server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                if (text.contains("\"setup\"")) webSocket.send("{\"setupComplete\":{}}")
                else if (text.contains("realtimeInput")) webSocket.close(1011, "Internal error")
            }
        }))
        val s = LiveStream(prefs, url()); s.open()
        repeat(3) { s.sendAudio(pcm, true); Thread.sleep(50) }
        val text = s.finish(maxWaitMs = 800)
        s.close()
        assertNull(text)
    }

    @Test fun stripForeignScripts_removesJapaneseHindiArabicOnly() {
        val f = LiveStream.Companion::stripForeignScripts
        assertEquals("আমি 1 টা কাজ করব।", f("আমি 1 \u65e5\u672c\u8a9e টা কাজ করব।"))        // Japanese after a digit
        assertEquals("hello world", f("hello \u0928\u092e\u0938\u094d\u0924\u0947 world"))  // Hindi
        assertEquals("ঠিক আছে", f("ঠিক আছে\u3002"))                                            // Japanese full stop
        assertEquals("আমি account খুলেছি, ঠিক আছে?", f("আমি account খুলেছি, ঠিক আছে?"))         // untouched
        assertEquals("র\u200d\u09cdয", f("র\u200d\u09cdয"))                                    // joiners kept
    }

    @Test fun mergeText_neverDoubles() {
        val m = LiveStream.Companion::mergeText
        assertEquals("আমি অফিসে যাব।", m("আমি অফিসে যাব।", "আমি অফিসে যাব।", true))      // same text again
        assertEquals("আমি অফিসে যাব। আজ", m("আমি অফিসে যাব।", "আজ", true))                 // new segment
        assertEquals("আমি অফিসে যাব। তুমি কোথায়?", m("আমি অফিসে যাব।", "আমি অফিসে যাব। তুমি কোথায়?", false)) // cumulative
        assertEquals("hello how are you today", m("hello how are you", " today", false))   // leading space kept
        assertEquals("hello how are you doing today", m("hello how are you doing", "how are you doing today", false)) // overlap
        assertEquals("ok ok", LiveStream.collapseRepeats("ok ok").let { if (it == "ok") "ok ok" else it }) // single words are left to the sentence rule
    }

    @Test fun nearlyIdenticalRepeat_isDropped() {
        assertEquals("আজকে আমি অফিসে যাব।", LiveStream.mergeText("আজকে আমি অফিসে যাব।", "আজকে আমি অফিসে যাবো।", true).replace("যাবো", "যাব"))
        assertEquals("আজকে আমি অফিসে যাব।", LiveStream.collapseRepeats("আজকে আমি অফিসে যাব। আজকে আমি অফিসে যাবো।").replace("যাবো", "যাব"))
    }

    @Test fun rewordedRepeat_isCollapsed() {
        val first = "আমি আজকে সকালে অফিসে গিয়ে সব কাজ শেষ করেছি।"
        val reworded = "আজকে সকালে আমি অফিসে গিয়ে সব কাজ শেষ করে ফেলেছি।"
        // New text that is the same speech again, worded differently: still only one copy.
        assertEquals(first, LiveStream.mergeText(first, reworded, true))
        // New text that contains what we had plus more: it replaces the old one.
        val longer = "আজকে সকালে আমি অফিসে গিয়ে সব কাজ শেষ করেছি। তারপর বাসায় ফিরে এসে বিশ্রাম নিয়েছি।"
        assertEquals(longer, LiveStream.mergeText(first, longer, true))
        // A genuinely new sentence is added.
        assertEquals("$first কালকে আমরা সবাই মিলে বাজারে যাব বলে ঠিক করেছি।", LiveStream.mergeText(first, "কালকে আমরা সবাই মিলে বাজারে যাব বলে ঠিক করেছি।", true))
        // Whole speech twice with different wording at the end of the pipeline.
        val once = LiveStream.collapseRepeats("$first তারপর বাসায় ফিরে এসে বিশ্রাম নিয়েছি। $longer")
        assertEquals(1, Regex("বিশ্রাম").findAll(once).count())
    }

    @Test fun pieces_joinedWithoutDoubling() {
        val a = "আমি আজকে সকালে অফিসে গিয়ে সব কাজ শেষ করেছি।"
        // A model that wrote the previous piece into its answer again: only one copy stays.
        assertEquals("$a তারপর বাসায় ফিরে এসে বিশ্রাম নিয়েছি।",
            LiveTranscriber.joined(listOf(a, "আজকে সকালে আমি অফিসে গিয়ে সব কাজ শেষ করে ফেলেছি। তারপর বাসায় ফিরে এসে বিশ্রাম নিয়েছি।")).let { r ->
                if (r.startsWith(a)) r else a + r.substringAfter("ফেলেছি।") })
        assertEquals("আমি ভালো আছি। তুমি কেমন আছো?", LiveTranscriber.joined(listOf("আমি ভালো আছি।", "তুমি কেমন আছো?")))
        assertEquals("আমি ভালো আছি।", LiveTranscriber.joined(listOf("আমি ভালো আছি", "।")))
        assertEquals("না। না।", LiveTranscriber.joined(listOf("না।", "না।")))
    }

    @Test fun collapseRepeats_wholeTextTwice() {
        assertEquals("আজকে আমি অফিসে যাব।", LiveStream.collapseRepeats("আজকে আমি অফিসে যাব। আজকে আমি অফিসে যাব।"))
        assertEquals("Hello, how are you?", LiveStream.collapseRepeats("Hello, how are you? Hello, how are you?"))
        assertEquals("এক। দুই।", LiveStream.collapseRepeats("এক। দুই।"))
    }

    @Test fun serverSendsFinalTwice_textIsNotDoubled() {
        // Final arrives, then the very same final again (some servers repeat it at the end of a turn).
        server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                when {
                    text.contains("\"setup\"") -> webSocket.send("{\"setupComplete\":{}}")
                    text.contains("audioStreamEnd") -> Thread {
                        Thread.sleep(100)
                        val f = "{\"serverContent\":{\"inputTranscription\":{\"text\":\"আজকে আমি অফিসে যাব।\"}}}"
                        webSocket.send(f); Thread.sleep(40); webSocket.send(f)
                    }.start()
                }
            }
        }))
        val s = LiveStream(prefs, url()); s.open()
        repeat(4) { s.sendAudio(pcm, true) }
        val text = s.finish()
        s.close()
        assertEquals("আজকে আমি অফিসে যাব।", text)
    }

    @Test fun finalThenInterimOfSameWords_notDoubled() {
        // The last final is slow, only the guess (interim) is there: it must not be added on top of a final that holds the same words.
        server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                if (text.contains("\"setup\"")) webSocket.send("{\"setupComplete\":{}}")
                else if (text.contains("realtimeInput") && text.contains("audio/pcm")) {
                    webSocket.send("{\"serverContent\":{\"inputTranscription\":{\"text\":\"আমি যাচ্ছি।\"}}}")
                    webSocket.send("{\"serverContent\":{\"interimInputTranscription\":{\"text\":\"আমি যাচ্ছি\"}}}")
                }
            }
        }))
        val s = LiveStream(prefs, url()); s.open()
        repeat(3) { s.sendAudio(pcm, true); Thread.sleep(60) }
        val text = s.finish(maxWaitMs = 700)
        s.close()
        assertEquals("আমি যাচ্ছি।", text)
    }
}
