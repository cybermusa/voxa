package com.kotha.voice

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.widget.ScrollView
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class ScreenshotTest {
    /** Renders every screen to PNG (used for the README). Output: app/build/screenshots */
    private val SHOTS = File(System.getProperty("voxa.shots") ?: "build/screenshots")


    /** Renders the whole screen, expanding every scroll view so the full page is visible. */
    private fun shoot(a: MainActivity, name: String) {
        ShadowLooper.idleMainLooper(2, java.util.concurrent.TimeUnit.SECONDS)
        val root = a.debugRoot()
        // Put the top-most child into a tall canvas: measure with unspecified height to get full content.
        val w = root.width.takeIf { it > 0 } ?: 1233
        val top = (root as android.view.ViewGroup).getChildAt(root.childCount - 1)
        val content = findScrollContent(top) ?: top
        content.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        content.layout(0, 0, content.measuredWidth, content.measuredHeight)
        val bmp = Bitmap.createBitmap(content.measuredWidth, content.measuredHeight, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp); c.drawColor(C.BG); content.draw(c)
        SHOTS.mkdirs()
        FileOutputStream(File(SHOTS, "$name.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        // also the visible screen (with bottom bar)
        val sb = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(sb))
        FileOutputStream(File(SHOTS, "${name}_screen.png")).use { sb.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun findScrollContent(v: View): View? {
        if (v is ScrollView) return v.getChildAt(0)
        if (v is android.view.ViewGroup) for (i in 0 until v.childCount) findScrollContent(v.getChildAt(i))?.let { return it }
        return null
    }

    @Test fun screens() {
        // First launch: language picker
        val w = Robolectric.buildActivity(MainActivity::class.java).setup().visible().get()
        shoot(w, "welcome")
        L.set(w, "en")
        val u = Robolectric.buildActivity(MainActivity::class.java).setup().visible().get()
        u.debugOpen("update"); shoot(u, "update")
        u.debugOpen("noupdate")

        val first = w
        val p = Prefs(first)
        p.apiKey = "AIzaSyDemoKey1234567890"
        p.autoModel = "gemini-3.6-flash"; p.autoModelCheckedAt = System.currentTimeMillis()
        p.addStats(1240, 300000)
        History.add(first, "আমার নিজের একটা Apple ID লাগবে, তাই আমি নিজেই খুলতে পারতেছি না।", 6000)
        History.add(first, "Can we move tomorrow's meeting to 4 pm? I will send the report tonight.", 5000)
        History.add(first, "আজকে meeting টা cancel হয়েছে, আমি tomorrow call দিব।", 4000)
        History.addPending(first, ByteArray(32000), 12000, "নেট দুর্বল")

        // Fully set up and running, for the screenshots
        Shadows.shadowOf(first.application).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        org.robolectric.shadows.ShadowSettings.setCanDrawOverlays(true)
        OverlayService.running = true
        for (lang in listOf("bn", "en")) {
            L.set(first, lang)
            val a = Robolectric.buildActivity(MainActivity::class.java).setup().visible().get()
            listOf("home", "history", "settings").forEach { a.debugOpen(it); shoot(a, "${lang}_$it") }
            listOf("appearance", "gemini", "setup", "applang", "language", "autohide").forEach {
                a.debugOpen("settings"); a.debugOpen(it); shoot(a, "${lang}_$it")
                a.onBackPressed()
                ShadowLooper.idleMainLooper(1, java.util.concurrent.TimeUnit.SECONDS)
            }
        }
    }

    @Test fun bubbles() {
        val ctx = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        L.set(ctx, "en")
        BubbleView.State.values().forEach { st ->
            val v = BubbleView(ctx)
            v.bubbleSizePx = (52 * ctx.resources.displayMetrics.density).toInt()
            v.doneMessage = "Copied · paste it"
            v.hiddenHandleAlpha = 0.5f
            v.state = st
            v.measure(0, 0); v.layout(0, 0, v.windowWidth(), v.windowHeight())
            val bmp = Bitmap.createBitmap(v.windowWidth(), v.windowHeight(), Bitmap.Config.ARGB_8888)
            v.draw(Canvas(bmp))
            SHOTS.mkdirs()
            FileOutputStream(File(SHOTS, "bubble_${st.name.lowercase()}.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
}
