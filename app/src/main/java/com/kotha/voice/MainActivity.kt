package com.kotha.voice

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.StatusBarManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.text.format.DateUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.Calendar

/**
 * Voxa's app: three tabs (Home, History, Settings) and pages that slide in from the right.
 * Built in code with a small design system (see Ui.kt) so it stays light and fast.
 */
class MainActivity : Activity() {

    private lateinit var prefs: Prefs
    private lateinit var ui: Ui
    private val main = Handler(Looper.getMainLooper())

    private lateinit var root: FrameLayout
    private lateinit var tabContainer: FrameLayout
    private val navItems = mutableListOf<Triple<View, IconView, TextView>>()
    private var currentTab = 0

    private class Page(val view: View, val refresh: (() -> Unit)?)
    private val pages = ArrayList<Page>()

    private fun dp(v: Int) = ui.dp(v)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        L.init(this)
        prefs = Prefs(this)
        ui = Ui(this)
        window.statusBarColor = C.BG
        window.navigationBarColor = C.SURFACE
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        window.decorView.setBackgroundColor(C.BG)

        root = FrameLayout(this).apply { fitsSystemWindows = true; setBackgroundColor(C.BG) }
        val base = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        tabContainer = FrameLayout(this)
        base.addView(tabContainer, LinearLayout.LayoutParams(-1, 0, 1f))
        base.addView(bottomNav())
        root.addView(base, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        showTab(savedInstanceState?.getInt("tab") ?: 0)
        if (prefs.uiLang.isBlank()) root.addView(welcomeView(), FrameLayout.LayoutParams(-1, -1))
    }

    // ================================================================ forced update

    private var updateView: View? = null
    private var lastBack = 0L

    private fun checkForUpdate() {
        Updater.pending(this)?.let { showUpdate(it) }
        if (!Updater.shouldCheck(this, 60_000L)) return
        Thread {
            val info = Updater.check(this)
            main.post { if (info != null) showUpdate(info) else hideUpdate() }
        }.start()
    }

    private fun hideUpdate() {
        updateView?.let { root.removeView(it) }
        updateView = null
    }

    private fun showUpdate(info: Updater.Info) {
        if (OverlayService.running) OverlayService.stop(this)
        hideUpdate()
        val screen = FrameLayout(this).apply {
            background = ui.gradient(0, intArrayOf(Color.parseColor("#F3EEFF"), C.BG), GradientDrawable.Orientation.TOP_BOTTOM)
            isClickable = true
            isFocusable = true
        }
        val col = ui.col().apply {
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(26), dp(64), dp(26), dp(28))
        }
        val scroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(col) }
        screen.addView(scroll, FrameLayout.LayoutParams(-1, -1).apply { bottomMargin = dp(150) })

        // Logo with a soft halo
        val logoBox = FrameLayout(this).apply { background = ui.round(Color.argb(40, 109, 76, 255), 100) }
        logoBox.addView(ImageView(this).apply { setImageResource(R.drawable.ic_logo) }, FrameLayout.LayoutParams(dp(92), dp(92), Gravity.CENTER))
        col.addView(logoBox, LinearLayout.LayoutParams(dp(132), dp(132)))
        col.addView(ui.tv("Voxa", 34f, C.TEXT, serif = true).apply { gravity = Gravity.CENTER; setPadding(0, dp(16), 0, 0) })

        val ver = ui.rowLayout().apply { gravity = Gravity.CENTER; setPadding(0, dp(12), 0, 0) }
        ver.addView(ui.tv(Updater.currentVersion(this), 13.5f, C.SUB, bold = true).apply {
            setPadding(dp(12), dp(5), dp(12), dp(5)); background = ui.round(C.SURFACE2, 100)
        })
        ver.addView(ui.tv("  →  ", 14f, C.MUTED))
        ver.addView(ui.tv(info.version.trimStart('v', 'V'), 13.5f, Color.WHITE, bold = true).apply {
            setPadding(dp(12), dp(5), dp(12), dp(5)); background = ui.gradient(100, o = GradientDrawable.Orientation.LEFT_RIGHT)
        })
        col.addView(ver, LinearLayout.LayoutParams(-1, -2))

        col.addView(ui.tv(L.t("নতুন সংস্করণ এসেছে", "A new version is here"), 24f, C.TEXT, bold = true).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(26), 0, dp(8))
        })
        col.addView(ui.tv(L.t("Voxa ব্যবহার চালিয়ে যেতে নতুন সংস্করণটা ইনস্টল করুন। আপনার key, সেটিংস আর ইতিহাস যেমন আছে তেমনই থাকবে।",
            "Install the new version to keep using Voxa. Your key, settings and history stay as they are."), 14.5f, C.SUB).apply { gravity = Gravity.CENTER })

        val notes = Updater.noteLines(info.notes)
        if (notes.isNotEmpty()) {
            val card = ui.card(18, top = 24)
            card.addView(ui.tv(L.t("কী কী নতুন", "What's new"), 15f, C.TEXT, bold = true))
            notes.forEach { line ->
                val r = ui.rowLayout().apply { gravity = Gravity.TOP; setPadding(0, dp(10), 0, 0) }
                r.addView(View(this).apply { background = ui.gradient(100) }, LinearLayout.LayoutParams(dp(7), dp(7)).apply { topMargin = dp(8); marginEnd = dp(12) })
                r.addView(ui.tv(line, 14f, C.TEXT).apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f) })
                card.addView(r)
            }
            col.addView(card)
        }

        // Bottom: the only action
        val bottom = ui.col().apply {
            setPadding(dp(24), dp(16), dp(24), dp(22))
            setBackgroundColor(C.BG)
        }
        bottom.addView(ui.primary(L.t("ডাউনলোড নিন", "Download")) { open(info.url) }.apply {
            (layoutParams as LinearLayout.LayoutParams).topMargin = 0
            textSize = 17f
        })
        bottom.addView(ui.tv(L.t("ডাউনলোড শেষ হলে ফাইলটা খুলে \"Update\" বা \"Install\" চাপুন।", "When the download finishes, open the file and tap \"Update\" or \"Install\"."), 12.5f, C.MUTED).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(12), 0, 0)
        })
        screen.addView(bottom, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))

        root.addView(screen, FrameLayout.LayoutParams(-1, -1))
        updateView = screen
    }

    // ================================================================ first launch: choose app language

    private fun welcomeView(): View {
        var choice = "bn"
        val screen = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(C.BG)
            isClickable = true
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(56), dp(24), dp(28))
        }
        screen.addView(ImageView(this).apply { setImageResource(R.drawable.ic_logo) }, LinearLayout.LayoutParams(dp(92), dp(92)))
        screen.addView(ui.tv("Voxa", 36f, C.TEXT, serif = true).apply { gravity = Gravity.CENTER; setPadding(0, dp(18), 0, 0) })
        screen.addView(ui.tv("বাংলায় বলুন, লেখা হয়ে যাক\nSpeak, and it is written", 14.5f, C.SUB).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(8), 0, 0)
        })
        screen.addView(ui.tv("অ্যাপের ভাষা বেছে নিন\nChoose the app language", 15f, C.TEXT, bold = true).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(44), 0, dp(6))
        })

        val cards = mutableListOf<Pair<String, LinearLayout>>()
        lateinit var go: TextView
        fun paint() {
            cards.forEach { (code, card) ->
                val sel = code == choice
                card.background = if (sel) ui.round(C.SURFACE, 20).apply { setStroke(dp(2), C.ACC1) } else ui.round(C.SURFACE, 20, C.STROKE)
                (card.getChildAt(1) as FrameLayout).apply {
                    removeAllViews()
                    background = if (sel) ui.round(C.ACC1, 100) else ui.round(C.SURFACE, 100).apply { setStroke(dp(2), Color.parseColor("#D3CCC0")) }
                    if (sel) addView(IconView(this@MainActivity, IconView.Kind.CHECK, Color.WHITE), FrameLayout.LayoutParams(dp(15), dp(15), Gravity.CENTER))
                }
            }
            go.text = if (choice == "en") "Get started" else "শুরু করুন"
        }
        listOf(Triple("bn", "বাংলা", "অ্যাপ বাংলায় দেখাবে"), Triple("en", "English", "Show the app in English")).forEach { (code, title, sub) ->
            val card = ui.rowLayout().apply {
                setPadding(dp(20), dp(18), dp(18), dp(18))
                layoutParams = ui.lp(top = 12)
                setOnClickListener { choice = code; paint() }
            }
            val t = ui.col().apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f) }
            t.addView(ui.tv(title, 19f, C.TEXT, bold = true))
            t.addView(ui.tv(sub, 13.5f, C.SUB).apply { setPadding(0, dp(2), 0, 0) })
            card.addView(t)
            card.addView(FrameLayout(this), LinearLayout.LayoutParams(dp(26), dp(26)))
            cards += code to card
            screen.addView(card)
        }
        screen.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))
        go = ui.primary("") {
            L.set(this, choice)
            recreate()
        }
        screen.addView(go)
        screen.addView(ui.tv("পরে সেটিংস থেকে বদলানো যাবে · You can change this later in Settings", 12f, C.MUTED).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(12), 0, 0)
        })
        paint()
        return screen
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("tab", currentTab)
    }

    override fun onResume() {
        super.onResume()
        refreshVisible()
        checkForUpdate()
        if (ModelPicker.needsCheck(prefs)) checkModel(force = false)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) refreshVisible()
    }

    private fun refreshVisible() {
        if (currentFocus is EditText) { modelStatusUpdater?.invoke(); return } // don't rebuild while typing
        if (pages.isNotEmpty()) pages.last().refresh?.invoke() else showTab(currentTab, keepScroll = true)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (updateView != null) {
            // The update page cannot be dismissed: one press does nothing, a second quick press closes the app.
            val now = System.currentTimeMillis()
            if (now - lastBack < 2000) { finishAffinity(); return }
            lastBack = now
            toast(L.t("বের হতে আবার Back চাপুন", "Press Back again to exit"))
            return
        }
        if (pages.isNotEmpty()) popPage() else if (currentTab != 0) showTab(0) else super.onBackPressed()
    }

    // ================================================================ navigation

    private fun bottomNav(): View {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(C.SURFACE)
            setPadding(dp(8), dp(8), dp(8), dp(10))
            elevation = dp(6).toFloat()
        }
        listOf(
            Triple(L.t("হোম", "Home"), IconView.Kind.HOME, 0),
            Triple(L.t("ইতিহাস", "History"), IconView.Kind.HISTORY, 1),
            Triple(L.t("সেটিংস", "Settings"), IconView.Kind.SETTINGS, 2)
        ).forEach { (label, kind, index) ->
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setOnClickListener { if (pages.isNotEmpty()) closeAllPages(); showTab(index) }
            }
            val pill = FrameLayout(this)
            val icon = IconView(this, kind, C.SUB)
            pill.addView(icon, FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
            item.addView(pill, LinearLayout.LayoutParams(dp(60), dp(32)))
            val text = ui.tv(label, 12f, C.SUB, bold = true).apply { setPadding(0, dp(4), 0, 0); gravity = Gravity.CENTER }
            item.addView(text)
            bar.addView(item, LinearLayout.LayoutParams(0, -2, 1f))
            navItems += Triple(pill, icon, text)
        }
        return bar
    }

    private fun paintNav() {
        navItems.forEachIndexed { i, (pill, icon, text) ->
            val sel = i == currentTab
            pill.background = if (sel) ui.round(C.ACC_SOFT, 100) else null
            icon.color = if (sel) C.ACC1 else C.SUB
            icon.invalidate()
            text.setTextColor(if (sel) C.TEXT else C.SUB)
        }
    }

    private fun showTab(index: Int, keepScroll: Boolean = false) {
        val oldScroll = (tabContainer.getChildAt(0) as? ScrollView)?.scrollY ?: 0
        currentTab = index
        tabContainer.removeAllViews()
        val content = when (index) {
            1 -> historyTab()
            2 -> settingsTab()
            else -> homeTab()
        }
        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(content)
        }
        tabContainer.addView(scroll, FrameLayout.LayoutParams(-1, -1))
        if (keepScroll) scroll.post { scroll.scrollTo(0, oldScroll) }
        paintNav()
    }

    /** Opens a full-screen page with a back button. [build] fills the page; it is re-run on refresh. */
    private fun pushPage(title: String, subtitle: String? = null, build: (LinearLayout) -> Unit) {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(C.BG)
            isClickable = true
        }
        val header = ui.rowLayout().apply { setPadding(dp(12), dp(10), dp(16), dp(4)) }
        val back = FrameLayout(this).apply {
            background = ui.ripple(ui.round(C.SURFACE, 100, C.STROKE))
            setOnClickListener { popPage() }
        }
        back.addView(IconView(this, IconView.Kind.BACK, C.TEXT), FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
        header.addView(back, LinearLayout.LayoutParams(dp(42), dp(42)))
        page.addView(header)

        val content = ui.col(18, 0).apply { setPadding(dp(20), dp(8), dp(20), dp(40)) }
        val scroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(content) }
        page.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        fun fill() {
            content.removeAllViews()
            content.addView(ui.tv(title, 28f, C.TEXT, bold = true).apply { setPadding(0, dp(4), 0, 0) })
            if (subtitle != null) content.addView(ui.tv(subtitle, 14.5f, C.SUB).apply { setPadding(0, dp(6), 0, dp(4)) })
            build(content)
        }
        fill()

        root.addView(page, FrameLayout.LayoutParams(-1, -1))
        pages += Page(page) { val y = scroll.scrollY; fill(); scroll.post { scroll.scrollTo(0, y) } }
        page.translationX = resources.displayMetrics.widthPixels.toFloat()
        page.animate().translationX(0f).setDuration(260).setInterpolator(DecelerateInterpolator()).start()
    }

    private fun popPage() {
        val p = pages.removeLastOrNull() ?: return
        modelStatusUpdater = null
        p.view.animate().translationX(resources.displayMetrics.widthPixels.toFloat()).setDuration(220)
            .withEndAction { root.removeView(p.view) }.start()
        refreshVisible()
    }

    private fun closeAllPages() {
        modelStatusUpdater = null
        pages.forEach { root.removeView(it.view) }
        pages.clear()
    }

    // ================================================================ HOME

    private fun greeting(): String = when (Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) {
        in 5..11 -> L.t("শুভ সকাল", "Good morning")
        in 12..15 -> L.t("শুভ দুপুর", "Good afternoon")
        in 16..17 -> L.t("শুভ বিকেল", "Good afternoon")
        in 18..20 -> L.t("শুভ সন্ধ্যা", "Good evening")
        else -> L.t("শুভ রাত্রি", "Good night")
    }

    private fun homeTab(): View {
        val c = ui.col().apply { setPadding(dp(20), dp(14), dp(20), dp(28)) }

        // Header
        val head = ui.rowLayout()
        head.addView(ImageView(this).apply { setImageResource(R.drawable.ic_logo) }, LinearLayout.LayoutParams(dp(46), dp(46)))
        val ht = ui.col().apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(12) } }
        ht.addView(ui.tv(greeting(), 13.5f, C.SUB))
        ht.addView(ui.tv("Voxa", 26f, C.TEXT, serif = true))
        head.addView(ht)
        c.addView(head)

        // Hero
        val on = OverlayService.running
        val ready = setupMissing().isEmpty()
        val hero = ui.col().apply {
            setPadding(dp(22), dp(22), dp(22), dp(22))
            background = ui.gradient(28)
            layoutParams = ui.lp(top = 20)
        }
        val chip = ui.tv(if (on) L.t("●  চালু আছে", "●  On") else if (ready) L.t("●  বন্ধ আছে", "●  Off") else L.t("●  সেটআপ বাকি", "●  Setup needed"), 12.5f, Color.WHITE, bold = true).apply {
            setPadding(dp(12), dp(5), dp(12), dp(5))
            background = ui.round(Color.argb(50, 255, 255, 255), 100)
        }
        hero.addView(chip, LinearLayout.LayoutParams(-2, -2))
        hero.addView(ui.tv(L.t("ভাসমান মাইক", "Floating mic"), 26f, Color.WHITE, bold = true).apply { setPadding(0, dp(14), 0, dp(4)) })
        hero.addView(ui.tv(L.t("যেকোনো অ্যাপে মাইক চাপুন, কথা বলুন, ✓ দিন। লেখা কপি হয়ে যাবে।", "Tap the mic in any app, speak, press ✓. The text is copied for you."), 14.5f, Color.argb(225, 255, 255, 255)))
        hero.addView(ui.tv(if (on) L.t("বন্ধ করুন", "Turn off") else L.t("চালু করুন", "Turn on"), 16f, if (on) Color.WHITE else C.ACC1, bold = true).apply {
            gravity = Gravity.CENTER
            background = ui.ripple(ui.round(if (on) Color.argb(55, 0, 0, 0) else Color.WHITE, 16), dark = on.not())
            layoutParams = ui.lp(h = dp(52), top = 20)
            setOnClickListener { toggleMaster() }
        })
        c.addView(hero)

        // Setup reminder
        val missing = setupMissing()
        if (missing.isNotEmpty()) {
            val warn = ui.rowLayout().apply {
                setPadding(dp(16), dp(14), dp(14), dp(14))
                background = ui.ripple(ui.round(C.WARN_SOFT, 20))
                layoutParams = ui.lp(top = 14)
                setOnClickListener { openSetup() }
            }
            warn.addView(ui.iconBadge(IconView.Kind.SHIELD, C.WARN, Color.argb(40, 180, 83, 9), 38))
            val wt = ui.col().apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(12) } }
            wt.addView(ui.tv(L.t("সেটআপ বাকি · ${Ui.bn(missing.size)}টি ধাপ", "Setup needed · ${Ui.bn(missing.size)} steps"), 15f, C.TEXT, bold = true))
            wt.addView(ui.tv(missing.joinToString(", "), 13f, C.SUB).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
            warn.addView(wt)
            warn.addView(ui.icon(IconView.Kind.CHEVRON, C.WARN, 18))
            c.addView(warn)
        }

        // Stats
        prefs.refreshStatsPeriod()
        c.addView(ui.section(L.t("আপনার হিসাব · ৩০ দিনের", "Your stats · 30 days")))
        val words = prefs.statWords
        val savedMin = ((words / 38.0) - prefs.statSpeakMs / 60000.0).coerceAtLeast(0.0).toLong()
        val stats = ui.rowLayout()
        stats.addView(statCard(IconView.Kind.WORDS, Ui.bn(words), L.t("মোট শব্দ", "Words")), LinearLayout.LayoutParams(0, -2, 1f))
        stats.addView(statCard(IconView.Kind.MIC, Ui.bn(prefs.statSessions), L.t("বার বলেছেন", "Dictations")), LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(10) })
        stats.addView(statCard(IconView.Kind.CLOCK, Ui.bn(savedMin), L.t("মিনিট বাঁচল", "Minutes saved")), LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(10) })
        c.addView(stats)
        c.addView(ui.tv(L.t("${Ui.bn(prefs.statsDaysLeft)} দিন পর হিসাব শূন্য থেকে নতুন করে শুরু হবে", "Stats start again from zero in ${Ui.bn(prefs.statsDaysLeft)} days"), 12.5f, C.MUTED).apply {
            setPadding(dp(4), dp(10), dp(4), 0)
        })

        // Language quick switch
        c.addView(ui.section(L.t("লেখা কোন ভাষায় উঠবে", "Write the text in")))
        val langCard = ui.card(16)
        val hint = ui.tv(langHint(), 13.5f, C.SUB).apply { setPadding(dp(4), dp(12), dp(4), 0) }
        langCard.addView(ui.segmented(listOf(L.t("বাংলা + English", "Bangla + English"), L.t("বাংলা", "Bangla"), "English"), prefs.languageMode) {
            prefs.languageMode = it; hint.text = langHint()
        })
        langCard.addView(hint)
        c.addView(langCard)

        // Recent
        val recent = History.all(this).take(3)
        c.addView(ui.section(L.t("সাম্প্রতিক", "Recent"), if (recent.isNotEmpty()) L.t("সব দেখুন", "See all") else null) { showTab(1) })
        if (recent.isEmpty()) {
            val empty = ui.card(18)
            empty.addView(ui.tv(L.t("এখনো কিছু বলেননি", "Nothing yet"), 15f, C.TEXT, bold = true))
            empty.addView(ui.tv(L.t("ভাসমান মাইকে কথা বললে লেখাগুলো এখানে দেখা যাবে।", "What you dictate with the floating mic shows up here."), 13.5f, C.SUB).apply { setPadding(0, dp(4), 0, 0) })
            c.addView(empty)
        } else {
            val g = ui.col().apply { background = ui.round(C.SURFACE, 22, C.STROKE); layoutParams = ui.lp() }
            recent.forEachIndexed { i, e ->
                if (i > 0) g.addView(ui.divider(16))
                g.addView(recentRow(e))
            }
            c.addView(g)
        }

        // Try box
        c.addView(ui.section(L.t("এখানে চেষ্টা করুন", "Try it here")))
        val tryCard = ui.card(16)
        tryCard.addView(ui.field(L.t("ট্যাপ করুন, তারপর মাইকে বলে পেস্ট করুন…", "Tap here, dictate with the mic, then paste…")).apply {
            minLines = 3
            gravity = Gravity.TOP or Gravity.START
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            isSingleLine = false
        })
        c.addView(tryCard)
        return c
    }

    private fun statCard(kind: IconView.Kind, value: String, label: String): View {
        val card = ui.col().apply {
            setPadding(dp(14), dp(14), dp(14), dp(14))
            background = ui.round(C.SURFACE, 20, C.STROKE)
        }
        card.addView(ui.icon(kind, C.ACC1, 20))
        card.addView(ui.tv(value, 22f, C.TEXT, bold = true).apply {
            setPadding(0, dp(10), 0, 0); maxLines = 1
            setAutoSizeTextTypeUniformWithConfiguration(12, 22, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
        })
        card.addView(ui.tv(label, 12.5f, C.SUB).apply { maxLines = 2 })
        return card
    }

    private fun recentRow(e: History.Entry): View {
        val r = ui.col().apply {
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = ui.ripple(ui.round(Color.TRANSPARENT, 22))
            setOnClickListener { if (!e.pending) copy(e.text) else showTab(1) }
        }
        if (e.pending) {
            r.addView(ui.tv(L.t("পাঠানো যায়নি · ইতিহাস থেকে আবার পাঠান", "Not sent · send again from History"), 14.5f, C.WARN, bold = true))
        } else {
            r.addView(ui.tv(e.text, 14.5f, C.TEXT).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END })
        }
        r.addView(ui.tv(timeLabel(e.time), 12f, C.MUTED).apply { setPadding(0, dp(4), 0, 0) })
        return r
    }

    private fun langHint() = when (prefs.languageMode) {
        1 -> L.t("সব বাংলায় উঠবে। ইংরেজিতে বললেও বাংলায় অনুবাদ হবে।", "Everything in Bangla. English speech is translated into Bangla.")
        2 -> L.t("সব ইংরেজিতে উঠবে। বাংলায় বললেও ইংরেজিতে অনুবাদ হবে।", "Everything in English. Bangla speech is translated into English.")
        else -> L.t("যেভাবে বলবেন সেভাবে: বাংলা বাংলায়, ইংরেজি শব্দ ইংরেজিতে।", "Just as you speak: Bangla in Bangla, English words in English.")
    }

    // ================================================================ HISTORY

    private fun historyTab(): View {
        val c = ui.col().apply { setPadding(dp(20), dp(18), dp(20), dp(28)) }
        val list = History.all(this)
        val head = ui.rowLayout()
        head.addView(ui.tv(L.t("ইতিহাস", "History"), 28f, C.TEXT, bold = true).apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f) })
        if (list.isNotEmpty()) head.addView(ui.smallButton(L.t("সব মুছুন", "Clear all"), false) {
            AlertDialog.Builder(this, android.R.style.Theme_Material_Light_Dialog_Alert)
                .setTitle(L.t("সব ইতিহাস মুছবেন?", "Clear all history?"))
                .setMessage(L.t("আপনার হিসাব (মোট শব্দ ইত্যাদি) থেকে যাবে।", "Your stats (words etc.) will be kept."))
                .setPositiveButton(L.t("মুছুন", "Clear")) { _, _ -> History.clear(this); showTab(1) }
                .setNegativeButton(L.t("বাতিল", "Cancel"), null).show()
        })
        c.addView(head)
        c.addView(ui.tv(L.t("আপনার বলা লেখা, শুধু এই ফোনে রাখা। চাপলেই কপি হবে।", "Your dictations, kept only on this phone. Tap one to copy it."), 14f, C.SUB).apply { setPadding(0, dp(6), 0, dp(8)) })

        if (list.isEmpty()) {
            val empty = ui.col().apply { gravity = Gravity.CENTER_HORIZONTAL; setPadding(0, dp(70), 0, 0) }
            empty.addView(ImageView(this).apply { setImageResource(R.drawable.ic_logo); alpha = 0.9f }, LinearLayout.LayoutParams(dp(72), dp(72)))
            empty.addView(ui.tv(L.t("এখনো কিছু নেই", "Nothing here yet"), 18f, C.TEXT, bold = true).apply { setPadding(0, dp(18), 0, dp(6)); gravity = Gravity.CENTER })
            empty.addView(ui.tv(L.t("ভাসমান মাইকে কথা বললে লেখাগুলো\nএখানে জমা হবে।", "What you dictate with the floating mic\nwill be saved here."), 14f, C.SUB).apply { gravity = Gravity.CENTER })
            c.addView(empty)
            return c
        }

        var lastDay = ""
        list.forEach { e ->
            val day = dayLabel(e.time)
            if (day != lastDay) {
                c.addView(ui.tv(day, 13f, C.SUB, bold = true).apply { setPadding(dp(4), dp(18), 0, dp(8)) })
                lastDay = day
            }
            c.addView(if (e.pending) pendingCard(e) else historyCard(e))
        }
        return c
    }

    private fun historyCard(e: History.Entry): View {
        val card = ui.col().apply {
            setPadding(dp(18), dp(16), dp(12), dp(10))
            background = ui.ripple(ui.round(C.SURFACE, 20, C.STROKE))
            layoutParams = ui.lp(top = 10)
            setOnClickListener { copy(e.text) }
        }
        card.addView(ui.tv(e.text, 15.5f, C.TEXT).apply {
            setPadding(0, 0, dp(6), 0); maxLines = 8; ellipsize = android.text.TextUtils.TruncateAt.END
        })
        val foot = ui.rowLayout().apply { setPadding(0, dp(8), 0, 0) }
        val words = LiveTranscriber.wordCount(e.text)
        foot.addView(ui.tv(L.t("${timeOfDay(e.time)}  ·  ${Ui.bn(words)} শব্দ", "${timeOfDay(e.time)}  ·  ${Ui.bn(words)} words"), 12.5f, C.MUTED).apply {
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        })
        foot.addView(iconButton(IconView.Kind.COPY) { copy(e.text) })
        foot.addView(iconButton(IconView.Kind.TRASH) { History.delete(this, e.id); showTab(1, keepScroll = true) })
        card.addView(foot)
        return card
    }

    private fun pendingCard(e: History.Entry): View {
        val card = ui.col().apply {
            setPadding(dp(18), dp(16), dp(12), dp(12))
            background = ui.round(C.WARN_SOFT, 20)
            layoutParams = ui.lp(top = 10)
        }
        card.addView(ui.tv(L.t("পাঠানো যায়নি", "Not sent"), 15.5f, C.WARN, bold = true))
        card.addView(ui.tv(L.t("${Ui.bn(e.speakMs / 1000)} সেকেন্ডের রেকর্ডিং জমা আছে। নেট ঠিক হলে আবার পাঠান।", "A ${Ui.bn(e.speakMs / 1000)} second recording is saved. Send it again when the internet is back."), 13.5f, C.SUB).apply { setPadding(0, dp(4), dp(6), 0) })
        val foot = ui.rowLayout().apply { setPadding(0, dp(12), 0, 0) }
        lateinit var btn: TextView
        btn = ui.smallButton(L.t("আবার পাঠান", "Send again"), true) {
            btn.text = L.t("পাঠানো হচ্ছে…", "Sending…")
            btn.isEnabled = false
            retryPending(e) { ok ->
                if (!ok) { btn.text = L.t("আবার পাঠান", "Send again"); btn.isEnabled = true }
            }
        }
        foot.addView(btn)
        foot.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        foot.addView(iconButton(IconView.Kind.TRASH) { History.delete(this, e.id); showTab(1, keepScroll = true) })
        card.addView(foot)
        return card
    }

    private fun iconButton(kind: IconView.Kind, onClick: () -> Unit) = FrameLayout(this).apply {
        background = ui.ripple(ui.round(Color.TRANSPARENT, 100))
        setOnClickListener { onClick() }
        addView(IconView(this@MainActivity, kind, C.SUB), FrameLayout.LayoutParams(dp(19), dp(19), Gravity.CENTER))
        layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
    }

    private fun retryPending(e: History.Entry, done: (Boolean) -> Unit) {
        Thread {
            val audio = History.pendingAudio(this, e.id)
            val result = runCatching {
                if (audio == null) throw IllegalStateException(L.t("রেকর্ডিং পাওয়া যায়নি", "Recording not found"))
                val client = GeminiClient(prefs)
                val t = client.transcribePcm(audio)
                if (t.isBlank()) throw IllegalStateException(L.t("কোনো কথা বোঝা যায়নি", "Could not understand any speech"))
                client.polish(t)
            }
            main.post {
                result.onSuccess { text ->
                    History.resolve(this, e.id, text)
                    prefs.addStats(LiveTranscriber.wordCount(text), e.speakMs)
                    copy(text)
                    showTab(1, keepScroll = true)
                    done(true)
                }.onFailure {
                    toast((it as? GeminiClient.GeminiException)?.userMessage ?: it.message ?: L.t("পাঠানো যায়নি", "Not sent"))
                    done(false)
                }
            }
        }.start()
    }

    private fun dayLabel(t: Long) = when {
        DateUtils.isToday(t) -> L.t("আজ", "Today")
        DateUtils.isToday(t + DateUtils.DAY_IN_MILLIS) -> L.t("গতকাল", "Yesterday")
        else -> DateUtils.formatDateTime(this, t, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH)
    }

    private fun timeOfDay(t: Long) = DateUtils.formatDateTime(this, t, DateUtils.FORMAT_SHOW_TIME)

    private fun timeLabel(t: Long) = "${dayLabel(t)}, ${timeOfDay(t)}"

    // ================================================================ SETTINGS

    private fun settingsTab(): View {
        val c = ui.col().apply { setPadding(dp(20), dp(18), dp(20), dp(28)) }
        c.addView(ui.tv(L.t("সেটিংস", "Settings"), 28f, C.TEXT, bold = true))

        c.addView(ui.section(L.t("ভাসমান মাইক", "Floating mic")))
        val rows = mutableListOf(
            ui.navRow(IconView.Kind.PALETTE, L.t("চেহারা", "Appearance"), L.t("স্বচ্ছতা ${Ui.bn(prefs.bubbleAlpha)}% · ${sizeName(prefs.bubbleSizeDp)}", "Opacity ${Ui.bn(prefs.bubbleAlpha)}% · ${sizeName(prefs.bubbleSizeDp)}")) { openAppearance() },
            ui.navRow(IconView.Kind.EYE_OFF, L.t("নিজে থেকে লুকানো", "Auto-hide"),
                if (prefs.autoHide) L.t("${Ui.bn(prefs.autoHideSec)} সেকেন্ড পর কিনারায়", "To the edge after ${Ui.bn(prefs.autoHideSec)} seconds") else L.t("বন্ধ", "Off")) { openAutoHide() }
        )
        if (Build.VERSION.SDK_INT >= 33) rows += ui.navRow(IconView.Kind.TILE, L.t("নোটিফিকেশন বারে টাইল", "Quick Settings tile"), L.t("এক চাপে মাইক চালু বা বন্ধ", "Turn the mic on or off in one tap")) { addTile() }
        c.addView(ui.group(*rows.toTypedArray()))

        c.addView(ui.section(L.t("লেখা", "Writing")))
        c.addView(ui.group(
            ui.navRow(IconView.Kind.GLOBE, L.t("ভাষা", "Language"), listOf(L.t("বাংলা + English", "Bangla + English"), L.t("বাংলা", "Bangla"), "English")[prefs.languageMode]) { openLanguage() },
            ui.navRow(IconView.Kind.SPARKLE, L.t("লেখার ধরন", "Writing style"),
                listOf(if (prefs.cleanMode) L.t("গুছিয়ে", "Tidy") else L.t("হুবহু", "Word for word"), if (prefs.liveMode) L.t("দ্রুত মোড চালু", "Fast mode on") else L.t("দ্রুত মোড বন্ধ", "Fast mode off")).joinToString(" · ")) { openStyle() }
        ))

        c.addView(ui.section("Gemini"))
        c.addView(ui.group(
            ui.navRow(IconView.Kind.KEY, L.t("API key ও মডেল", "API key & model"),
                if (prefs.apiKey.isBlank()) L.t("key বসানো হয়নি", "No key added")
                else if (prefs.autoModelEnabled) L.t("স্বয়ংক্রিয় · ${prefs.effectiveModel}", "Automatic · ${prefs.effectiveModel}") else prefs.model) { openGemini() }
        ))

        c.addView(ui.section(L.t("অ্যাপ", "App")))
        val missing = setupMissing()
        c.addView(ui.group(
            ui.navRow(IconView.Kind.GLOBE, L.t("অ্যাপের ভাষা", "App language"), if (L.english) "English" else "বাংলা") { openAppLanguage() },
            ui.navRow(IconView.Kind.SHIELD, L.t("অনুমতি ও সেটআপ", "Permissions & setup"), if (missing.isEmpty()) L.t("সব ঠিক আছে", "All set") else L.t("${Ui.bn(missing.size)}টি ধাপ বাকি", "${Ui.bn(missing.size)} steps left")) { openSetup() },
            ui.navRow(IconView.Kind.HELP, L.t("কীভাবে ব্যবহার করবেন", "How to use"), L.t("ছোট্ট গাইড", "Quick guide")) { openGuide() },
            ui.navRow(IconView.Kind.INFO, L.t("Voxa সম্পর্কে", "About Voxa"), L.t("সংস্করণ ${versionName()}", "Version ${versionName()}")) { openAbout() }
        ))
        c.addView(ui.tv(L.t("Voxa  ·  আপনার key, আপনার ফোন", "Voxa  ·  your key, your phone"), 12.5f, C.MUTED).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(26), 0, 0)
        })
        return c
    }

    private fun sizeName(v: Int) = when { v < 48 -> L.t("ছোট", "Small"); v < 58 -> L.t("মাঝারি", "Medium"); else -> L.t("বড়", "Large") }

    private fun versionName() = try { packageManager.getPackageInfo(packageName, 0).versionName ?: "" } catch (_: Exception) { "" }

    // ---------------------------------------------------------------- pages

    private fun openAppearance() = pushPage(L.t("চেহারা", "Appearance"), L.t("ভাসমান মাইক কতটা স্বচ্ছ আর কত বড় হবে।", "How see-through and how big the floating mic is.")) { c ->
        val preview = FrameLayout(this).apply {
            background = ui.gradient(22, intArrayOf(Color.parseColor("#ECE6DC"), Color.parseColor("#DDD5C8")), GradientDrawable.Orientation.TOP_BOTTOM)
            layoutParams = ui.lp(h = dp(150), top = 18)
        }
        preview.addView(chat(L.t("আজকে কখন আসবে?", "When are you coming today?"), true), FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply { setMargins(dp(16), dp(18), 0, 0) })
        preview.addView(chat(L.t("সন্ধ্যা ৭টার মধ্যে চলে আসব।", "I will be there by 7 pm."), false), FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START).apply { setMargins(dp(16), 0, 0, dp(20)) })
        val bubble = BubbleView(this).apply { bubbleSizePx = dp(prefs.bubbleSizeDp); alpha = prefs.bubbleAlpha / 100f }
        preview.addView(bubble, FrameLayout.LayoutParams(-2, -2, Gravity.END or Gravity.CENTER_VERTICAL).apply { marginEnd = dp(8) })
        c.addView(preview)

        val card = ui.card(18, top = 16)
        card.addView(ui.slider(L.t("স্বচ্ছতা", "Opacity"), 20, 100, prefs.bubbleAlpha, { "${Ui.bn(it)}%" }, top = 0) {
            prefs.bubbleAlpha = it; bubble.alpha = it / 100f
        })
        card.addView(ui.slider(L.t("আকার", "Size"), 40, 68, prefs.bubbleSizeDp, { sizeName(it) }) {
            prefs.bubbleSizeDp = it; bubble.bubbleSizePx = dp(it)
        })
        c.addView(card)
        c.addView(ui.tv(L.t("কথা বলার সময় ✕ ✓ পিলটা মাইকের চেয়ে একটু ছোট আর হালকা স্বচ্ছ থাকে।", "While you speak, the ✕ ✓ pill is a little smaller than the mic and slightly see-through."), 13f, C.SUB).apply { setPadding(dp(4), dp(12), dp(4), 0) })
        c.addView(ui.secondary(L.t("মাইককে আগের জায়গায় ফেরান", "Reset mic position")) {
            prefs.resetBubblePosition(); toast(L.t("মাইক ডানদিকে মাঝামাঝি জায়গায় ফিরে গেছে", "The mic is back on the right, in the middle"))
        })
    }

    private fun openAutoHide() = pushPage(L.t("নিজে থেকে লুকানো", "Auto-hide"), L.t("ব্যবহার না করলে মাইক কিনারায় ঢুকে যায়, শুধু একটা ছোট ট্যাব থাকে।", "When unused, the mic tucks into the screen edge and leaves only a small tab.")) { c ->
        val card = ui.card(18, top = 18)
        val deps = mutableListOf<View>()
        card.addView(ui.switchRow(L.t("লুকিয়ে যাবে", "Hide automatically"), L.t("ট্যাবে চাপলেই সরাসরি শোনা শুরু হবে", "Tapping the tab starts listening right away"), prefs.autoHide, first = true) {
            prefs.autoHide = it; deps.forEach { v -> v.alpha = if (it) 1f else 0.4f }
        })
        val secs = ui.slider(L.t("কতক্ষণ পর লুকাবে", "Hide after"), 3, 30, prefs.autoHideSec, { L.t("${Ui.bn(it)} সেকেন্ড", "${Ui.bn(it)} seconds") }) { prefs.autoHideSec = it }
        val vis = ui.slider(L.t("কিনারার ট্যাব কতটা দেখা যাবে", "Edge tab visibility"), 15, 80, prefs.hiddenAlpha, {
            when { it < 30 -> L.t("হালকা", "Faint"); it < 55 -> L.t("মাঝারি", "Medium"); else -> L.t("স্পষ্ট", "Clear") }
        }) { prefs.hiddenAlpha = it }
        deps += secs; deps += vis
        deps.forEach { it.alpha = if (prefs.autoHide) 1f else 0.4f }
        card.addView(secs); card.addView(vis)
        c.addView(card)
        c.addView(tipRow(IconView.Kind.INFO, L.t("শুধু মাইকটা বের করতে চাইলে, রেকর্ডিং ছাড়া, নোটিফিকেশনের \"মাইক বের করুন\" বাটন চাপুন।", "To bring the mic out without recording, use the \"Show mic\" button in the notification.")))
    }

    private fun openLanguage() = pushPage(L.t("ভাষা", "Language"), L.t("আপনি যেভাবেই বলুন, লেখা কোন ভাষায় উঠবে।", "However you speak, which language the text is written in.")) { c ->
        val options = listOf(
            Triple(L.t("বাংলা + English", "Bangla + English"), L.t("যেভাবে বলবেন সেভাবে। বাংলা বাংলায়, ইংরেজি শব্দ ইংরেজিতে।", "Just as you speak. Bangla in Bangla, English words in English."), "আজকে meeting টা cancel হয়েছে।"),
            Triple(L.t("বাংলা", "Bangla"), L.t("সব বাংলায়। ইংরেজিতে বললেও বাংলায় অনুবাদ হবে।", "Everything in Bangla. English speech is translated into Bangla."), "আমি তোমাকে কাল ফোন করব।"),
            Triple("English", L.t("সব ইংরেজিতে। বাংলায় বললেও ইংরেজিতে অনুবাদ হবে।", "Everything in English. Bangla speech is translated into English."), "I will call you tomorrow.")
        )
        options.forEachIndexed { i, (title, desc, example) ->
            val sel = prefs.languageMode == i
            val card = ui.rowLayout().apply {
                gravity = Gravity.TOP
                setPadding(dp(18), dp(16), dp(16), dp(16))
                background = ui.ripple(if (sel) ui.round(C.SURFACE, 20, C.ACC1).apply { setStroke(dp(2), C.ACC1) } else ui.round(C.SURFACE, 20, C.STROKE))
                layoutParams = ui.lp(top = if (i == 0) 18 else 10)
                setOnClickListener { prefs.languageMode = i; pages.lastOrNull()?.refresh?.invoke() }
            }
            val t = ui.col().apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f) }
            t.addView(ui.tv(title, 16.5f, C.TEXT, bold = true))
            t.addView(ui.tv(desc, 13.5f, C.SUB).apply { setPadding(0, dp(4), 0, dp(10)) })
            t.addView(ui.tv(L.t("উদাহরণ:  $example", "Example:  $example"), 13f, C.TEXT).apply {
                setPadding(dp(12), dp(8), dp(12), dp(8)); background = ui.round(C.SURFACE2, 12)
            })
            card.addView(t)
            val radio = FrameLayout(this).apply {
                background = if (sel) ui.round(C.ACC1, 100) else ui.round(C.SURFACE, 100, C.STROKE).apply { setStroke(dp(2), Color.parseColor("#D3CCC0")) }
                layoutParams = LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginStart = dp(12) }
            }
            if (sel) radio.addView(IconView(this, IconView.Kind.CHECK, Color.WHITE), FrameLayout.LayoutParams(dp(15), dp(15), Gravity.CENTER))
            card.addView(radio)
            c.addView(card)
        }
    }

    private fun openStyle() = pushPage(L.t("লেখার ধরন", "Writing style"), L.t("লেখা কীভাবে সাজানো হবে আর কত দ্রুত আসবে।", "How the text is tidied up and how fast it arrives.")) { c ->
        val card = ui.card(18, top = 18)
        card.addView(ui.switchRow(L.t("তাৎক্ষণিক স্ট্রিমিং", "Instant streaming"), L.t("কথা বলার সঙ্গে সঙ্গেই সার্ভারে যায় আর লেখা পেছনে তৈরি হতে থাকে। ✓ দিলে প্রায় সঙ্গে সঙ্গে লেখা চলে আসে। কোনো কারণে না চললে নিজে থেকে আগের পদ্ধতিতে চলবে।", "Your voice goes to Gemini while you speak and the text builds up in the background, so it is ready almost the moment you press ✓. If it ever fails, Voxa switches to the normal way by itself."), prefs.streamEnabled, first = true) { prefs.streamEnabled = it; if (it) prefs.streamBlockedUntil = 0L })
        card.addView(ui.divider().apply { (layoutParams as LinearLayout.LayoutParams).topMargin = dp(18) })
        card.addView(ui.switchRow(L.t("গুছিয়ে লিখবে", "Tidy up"), L.t("উম, আ বাদ দেবে। বলতে বলতে নিজেকে শুধরে নিলে শুধু শেষেরটা রাখবে। বন্ধ করলে হুবহু লিখবে।", "Removes um and uh. If you correct yourself, only the correction is kept. Turn off for word-for-word text."), prefs.cleanMode) { prefs.cleanMode = it })
        card.addView(ui.divider().apply { (layoutParams as LinearLayout.LayoutParams).topMargin = dp(18) })
        card.addView(ui.switchRow(L.t("দ্রুত মোড", "Fast mode"), L.t("বলার সময়ই পেছনে লেখা তৈরি হতে থাকে। ✓ দিলে শুধু শেষটুকু বাকি থাকে, তারপর দাড়ি-কমা এক নজরে ঠিক করে দেয়।", "Text is written in the background while you speak. After ✓ only the last bit is left, then punctuation is fixed in one quick pass."), prefs.liveMode) { prefs.liveMode = it })
        c.addView(card)
        c.addView(ui.section(L.t("বলার সময় যা বলা যায়", "Things you can say")))
        val cmds = ui.card(18)
        listOf(L.t("\"নতুন লাইন\"", "\"New line\"") to L.t("পরের লাইনে যাবে", "Starts a new line"), L.t("\"দাঁড়ি\"", "\"Full stop\"") to L.t("।  বসবে", "Adds  ।  or  ."), L.t("\"কমা\"", "\"Comma\"") to L.t(",  বসবে", "Adds  ,"), L.t("\"প্রশ্নবোধক চিহ্ন\"", "\"Question mark\"") to L.t("?  বসবে", "Adds  ?")).forEachIndexed { i, (say, does) ->
            val r = ui.rowLayout().apply { setPadding(0, if (i == 0) 0 else dp(12), 0, 0) }
            r.addView(ui.tv(say, 14.5f, C.TEXT, bold = true).apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f) })
            r.addView(ui.tv(does, 14f, C.SUB))
            cmds.addView(r)
        }
        c.addView(cmds)
    }

    private fun openGemini() = pushPage(L.t("API key ও মডেল", "API key & model"), L.t("Voxa আপনার নিজের Gemini key দিয়ে চলে। কোনো মাঝের সার্ভার নেই।", "Voxa runs on your own Gemini key. There is no server in between.")) { c ->
        val card = ui.card(18, top = 18)
        card.addView(ui.tv("Gemini API key", 15.5f, C.TEXT, bold = true))
        card.addView(ui.tv(L.t("Google AI Studio থেকে ফ্রিতে বানিয়ে এখানে পেস্ট করুন।", "Create one for free in Google AI Studio and paste it here."), 13f, C.SUB).apply { setPadding(0, dp(3), 0, dp(12)) })
        val status = ui.tv("", 13f, C.SUB).apply { setPadding(dp(2), dp(10), 0, 0) }
        fun setStatus() {
            status.text = if (prefs.apiKey.isBlank()) L.t("key বসানো হয়নি", "No key added") else L.t("✓ key সেভ করা আছে", "✓ Key saved")
            status.setTextColor(if (prefs.apiKey.isBlank()) C.WARN else C.OK)
        }
        setStatus()
        card.addView(ui.field(L.t("AIza… দিয়ে শুরু", "Starts with AIza…")).apply {
            setText(prefs.apiKey)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            typeface = android.graphics.Typeface.MONOSPACE
            addTextChangedListener(ui.watcher {
                val changed = it.trim() != prefs.apiKey
                prefs.apiKey = it
                setStatus()
                if (changed && it.isNotBlank()) {
                    main.removeCallbacks(keyCheck)
                    main.postDelayed(keyCheck, 1500)
                }
            })
        })
        card.addView(status)
        card.addView(ui.twoButtons(
            ui.secondary(L.t("Key বানান", "Get a key")) { open("https://aistudio.google.com/apikey") },
            ui.primary(L.t("পরীক্ষা করুন", "Test")) { testKey() }
        ))
        c.addView(card)

        c.addView(ui.section(L.t("মডেল", "Model")))
        val m = ui.card(18)
        m.addView(ui.switchRow(L.t("সবসময় ফ্রি মডেল নিজে বেছে নাও", "Always pick a free model automatically"), L.t("প্রস্তাবিত। এখন কোন Gemini মডেল ফ্রিতে চলছে Voxa নিজে খুঁজে নেয়, প্রতিদিন যাচাই করে, আর কোনোটা বন্ধ হলে সাথে সাথে অন্যটায় চলে যায়।", "Recommended. Voxa finds which Gemini model is free right now, checks daily, and switches at once if one stops working."),
            prefs.autoModelEnabled, first = true) {
            prefs.autoModelEnabled = it
            if (it) checkModel(force = true)
            pages.lastOrNull()?.refresh?.invoke()
        })
        if (prefs.autoModelEnabled) {
            val box = ui.rowLayout().apply {
                setPadding(dp(14), dp(12), dp(14), dp(12))
                background = ui.round(C.SURFACE2, 14)
                layoutParams = ui.lp(top = 16)
            }
            box.addView(ui.icon(IconView.Kind.BOLT, C.ACC1, 20))
            val bt = ui.col().apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(12) } }
            bt.addView(ui.tv(L.t("এখন ব্যবহার হচ্ছে", "In use now"), 12.5f, C.SUB))
            val modelText = ui.tv("", 15f, C.TEXT, bold = true)
            bt.addView(modelText)
            box.addView(bt)
            m.addView(box)
            val again = ui.secondary("") { if (!modelChecking) checkModel(force = true) }
            m.addView(again)
            modelStatusUpdater = {
                modelText.text = when {
                    prefs.apiKey.isBlank() -> L.t("আগে key বসান", "Add a key first")
                    modelChecking -> L.t("${prefs.effectiveModel}  ·  নতুন ফ্রি মডেল যাচাই হচ্ছে…", "${prefs.effectiveModel}  ·  checking for a newer free model…")
                    else -> prefs.effectiveModel
                }
                again.text = if (modelChecking) L.t("খোঁজা হচ্ছে…", "Checking…") else L.t("এখনই আবার খুঁজুন", "Check again now")
            }
            modelStatusUpdater?.invoke()
        } else {
            val field = ui.field("gemini-…").apply {
                setText(prefs.model)
                typeface = android.graphics.Typeface.MONOSPACE
                addTextChangedListener(ui.watcher { prefs.model = it })
                (layoutParams as LinearLayout.LayoutParams).topMargin = dp(16)
            }
            m.addView(field)
            m.addView(ui.secondary(L.t("তালিকা থেকে বেছে নিন", "Choose from list")) { pickModel(field) })
        }
        c.addView(m)
        c.addView(tipRow(IconView.Kind.SHIELD, L.t("ফ্রি key-তে Google আপনার পাঠানো অডিও তাদের সার্ভিস উন্নত করতে ব্যবহার করতে পারে। খুব গোপন কিছু বলার সময় খেয়াল রাখবেন।", "With a free key, Google may use the audio you send to improve its services. Take care when saying something very private.")))
    }

    private fun openSetup() = pushPage(L.t("অনুমতি ও সেটআপ", "Permissions & setup"), L.t("এই ধাপগুলো একবার শেষ করলেই হবে।", "You only need to do these once.")) { c ->
        val card = ui.col().apply {
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = ui.round(C.SURFACE, 22, C.STROKE)
            layoutParams = ui.lp(top = 18)
        }
        setupSteps().forEachIndexed { i, s ->
            if (i > 0) card.addView(ui.divider(64))
            val done = s.done()
            val r = ui.rowLayout().apply { setPadding(dp(14), dp(14), dp(12), dp(14)) }
            r.addView(FrameLayout(this).apply {
                background = ui.round(if (done) C.OK_SOFT else C.SURFACE2, 100)
                if (done) addView(IconView(this@MainActivity, IconView.Kind.CHECK, C.OK), FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
                else addView(ui.tv(Ui.bn(i + 1), 14f, C.SUB, bold = true).apply { gravity = Gravity.CENTER }, FrameLayout.LayoutParams(-1, -1))
            }, LinearLayout.LayoutParams(dp(36), dp(36)))
            val t = ui.col().apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(14); marginEnd = dp(8) } }
            t.addView(ui.tv(s.title + if (s.optional) L.t("  (ঐচ্ছিক)", "  (optional)") else "", 15f, C.TEXT, bold = true))
            t.addView(ui.tv(if (done) s.doneText else s.todoText, 13f, if (done) C.OK else C.SUB).apply { setPadding(0, dp(2), 0, 0) })
            r.addView(t)
            if (!done) r.addView(ui.smallButton(s.button, true) { s.action() })
            card.addView(r)
        }
        c.addView(card)
        if (!Settings.canDrawOverlays(this)) {
            val help = ui.col().apply {
                setPadding(dp(16), dp(16), dp(16), dp(16))
                background = ui.round(C.WARN_SOFT, 20)
                layoutParams = ui.lp(top = 16)
            }
            help.addView(ui.tv(L.t("\"App was denied access\" দেখালে", "If you see \"App was denied access\""), 15f, C.WARN, bold = true))
            help.addView(ui.tv(L.t("Play Store-এর বাইরে থেকে ইনস্টল করা অ্যাপে Android এই অনুমতি আটকে রাখে। একবার খুলে দিন:\n১. নিচের বাটনে App info খুলুন\n২. উপরের ডান কোণের ⋮ চাপুন\n৩. \"Allow restricted settings\" চাপুন\n৪. ফিরে এসে আবার \"চালু\" চাপুন", "Android blocks this permission for apps installed outside the Play Store. Unlock it once:\n1. Open App info with the button below\n2. Tap ⋮ in the top-right corner\n3. Tap \"Allow restricted settings\"\n4. Come back and tap \"Allow\" again"), 13.5f, C.TEXT).apply {
                setPadding(0, dp(6), 0, 0)
            })
            help.addView(ui.secondary(L.t("App info খুলুন", "Open App info")) {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            })
            c.addView(help)
        }
        c.addView(tipRow(IconView.Kind.INFO, L.t("Oppo, Realme, Xiaomi, Vivo ফোনে ব্যাটারি সেটিংসে Voxa-র জন্য \"Allow background activity\" চালু রাখলে মাইক বন্ধ হবে না।", "On Oppo, Realme, Xiaomi and Vivo phones, turn on \"Allow background activity\" for Voxa in battery settings so the mic is not stopped.")))
    }

    private fun openGuide() = pushPage(L.t("কীভাবে ব্যবহার করবেন", "How to use"), L.t("তিন ধাপে কাজ শেষ।", "Done in three steps.")) { c ->
        val steps = listOf(
            Triple(IconView.Kind.MIC, L.t("মাইক চাপুন", "Tap the mic"), L.t("ভাসমান মাইক বা কিনারার ছোট ট্যাবে চাপলেই শোনা শুরু হয়।", "Tap the floating mic or the small edge tab to start listening.")),
            Triple(IconView.Kind.CHECK, L.t("বলে ✓ দিন", "Speak, then ✓"), L.t("বলা শেষ হলে ✓ চাপুন। ভুল হলে ✕ চাপুন, কিছুই পাঠানো হবে না।", "Press ✓ when you are done. Press ✕ to cancel; nothing is sent.")),
            Triple(IconView.Kind.COPY, L.t("পেস্ট করুন", "Paste"), L.t("লেখা কপি হয়ে যায়। Gboard-এর উপরের সাজেশন বারে চাপলেই বসে যাবে।", "The text is copied. Tap it in Gboard's suggestion bar to paste.")),
            Triple(IconView.Kind.EYE_OFF, L.t("নিজে থেকে লুকায়", "Hides by itself"), L.t("কিছুক্ষণ ব্যবহার না করলে মাইক কিনারায় ঢুকে যায়, শুধু ছোট ট্যাব থাকে।", "When unused for a while, the mic tucks into the edge and leaves a small tab.")),
            Triple(IconView.Kind.HISTORY, L.t("সব থাকে ইতিহাসে", "Everything is in History"), L.t("আগের সব লেখা ইতিহাসে থাকে। নেট না থাকলে রেকর্ডিংও সেখানে জমা থাকে, পরে পাঠানো যায়।", "All your past text is in History. Without internet, the recording is saved there to send later."))
        )
        steps.forEachIndexed { i, (kind, title, body) ->
            val r = ui.rowLayout().apply {
                gravity = Gravity.TOP
                setPadding(dp(16), dp(16), dp(16), dp(16))
                background = ui.round(C.SURFACE, 20, C.STROKE)
                layoutParams = ui.lp(top = if (i == 0) 18 else 10)
            }
            r.addView(ui.iconBadge(kind, sizeDp = 40))
            val t = ui.col().apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(14) } }
            t.addView(ui.tv(title, 15.5f, C.TEXT, bold = true))
            t.addView(ui.tv(body, 13.5f, C.SUB).apply { setPadding(0, dp(3), 0, 0) })
            r.addView(t)
            c.addView(r)
        }
        c.addView(tipRow(IconView.Kind.INFO, L.t("Gboard-এ সাজেশন না দেখালে Gboard সেটিংস থেকে Clipboard চালু করুন।", "If Gboard shows no suggestion, turn on Clipboard in Gboard settings.")))
    }

    private fun openAppLanguage() = pushPage(L.t("অ্যাপের ভাষা", "App language"),
        L.t("অ্যাপের লেখা কোন ভাষায় দেখাবে। আপনার বলা কথা কোন ভাষায় লেখা হবে, সেটা আলাদা সেটিং।",
            "The language of the app itself. Which language your speech is written in is a separate setting.")) { c ->
        listOf(Triple("bn", "বাংলা", "অ্যাপ বাংলায় দেখাবে"), Triple("en", "English", "Show the app in English")).forEachIndexed { i, (code, title, sub) ->
            val sel = (code == "en") == L.english
            val card = ui.rowLayout().apply {
                setPadding(dp(20), dp(18), dp(18), dp(18))
                background = ui.ripple(if (sel) ui.round(C.SURFACE, 20).apply { setStroke(dp(2), C.ACC1) } else ui.round(C.SURFACE, 20, C.STROKE))
                layoutParams = ui.lp(top = if (i == 0) 18 else 10)
                setOnClickListener { if (!sel) { L.set(this@MainActivity, code); recreate() } }
            }
            val t = ui.col().apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f) }
            t.addView(ui.tv(title, 18f, C.TEXT, bold = true))
            t.addView(ui.tv(sub, 13.5f, C.SUB).apply { setPadding(0, dp(2), 0, 0) })
            card.addView(t)
            val radio = FrameLayout(this).apply {
                background = if (sel) ui.round(C.ACC1, 100) else ui.round(C.SURFACE, 100).apply { setStroke(dp(2), Color.parseColor("#D3CCC0")) }
                if (sel) addView(IconView(this@MainActivity, IconView.Kind.CHECK, Color.WHITE), FrameLayout.LayoutParams(dp(15), dp(15), Gravity.CENTER))
            }
            card.addView(radio, LinearLayout.LayoutParams(dp(26), dp(26)))
            c.addView(card)
        }
    }

    private fun openAbout() = pushPage(L.t("Voxa সম্পর্কে", "About Voxa")) { c ->
        val box = ui.col().apply { gravity = Gravity.CENTER_HORIZONTAL; setPadding(0, dp(30), 0, dp(10)) }
        box.addView(ImageView(this).apply { setImageResource(R.drawable.ic_logo) }, LinearLayout.LayoutParams(dp(84), dp(84)))
        box.addView(ui.tv("Voxa", 30f, C.TEXT, serif = true).apply { setPadding(0, dp(14), 0, 0); gravity = Gravity.CENTER })
        box.addView(ui.tv(L.t("সংস্করণ ${versionName()}", "Version ${versionName()}"), 13.5f, C.SUB).apply { gravity = Gravity.CENTER })
        c.addView(box)
        val card = ui.card(18, top = 16)
        card.addView(ui.tv(L.t("বাংলায় বলুন, লেখা হয়ে যাক। Voxa আপনার কথা Google Gemini দিয়ে লেখায় রূপান্তর করে। আপনার key আর ইতিহাস শুধু এই ফোনেই থাকে, কোনো মাঝের সার্ভার নেই।", "Speak, and it is written. Voxa turns your speech into text with Google Gemini. Your key and history stay only on this phone; there is no server in between."), 14.5f, C.TEXT))
        c.addView(card)
        if (prefs.streamLog.isNotBlank()) {
            val dbg = ui.secondary(L.t("স্ট্রিমিং লগ কপি করুন", "Copy streaming log")) {
                val cm = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("Voxa log", "Voxa ${versionName()}\n" + prefs.streamLog))
                Toast.makeText(this, L.t("কপি হয়েছে", "Copied"), Toast.LENGTH_SHORT).show()
            }
            c.addView(dbg)
        }
    }

    private fun chat(s: String, left: Boolean) = ui.tv(s, 13f, if (left) C.TEXT else Color.WHITE).apply {
        setPadding(dp(12), dp(8), dp(12), dp(8))
        background = if (left) ui.round(Color.WHITE, 14) else ui.gradient(14, o = GradientDrawable.Orientation.LEFT_RIGHT)
    }

    private fun tipRow(kind: IconView.Kind, text: String): View {
        val r = ui.rowLayout().apply {
            gravity = Gravity.TOP
            setPadding(dp(14), dp(14), dp(14), dp(14))
            background = ui.round(C.SURFACE2, 16)
            layoutParams = ui.lp(top = 16)
        }
        r.addView(ui.icon(kind, C.SUB, 18))
        r.addView(ui.tv(text, 13f, C.SUB).apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(10) } })
        return r
    }

    // ================================================================ setup state

    private class Step(val title: String, val doneText: String, val todoText: String, val button: String,
                       val optional: Boolean, val done: () -> Boolean, val action: () -> Unit)

    private fun setupSteps(): List<Step> {
        val list = mutableListOf(
            Step(L.t("মাইকের অনুমতি", "Microphone"), L.t("দেওয়া আছে", "Allowed"), L.t("কথা শোনার জন্য দরকার", "Needed to hear you"), L.t("দিন", "Allow"), false,
                { checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED },
                { requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC) }),
            Step("Gemini API key", L.t("সেভ করা আছে", "Saved"), L.t("ফ্রি key বসান", "Add a free key"), L.t("বসান", "Add"), false,
                { prefs.apiKey.isNotBlank() }, { openGemini() }),
            Step(L.t("অন্য অ্যাপের উপরে দেখানো", "Display over other apps"), L.t("চালু আছে", "On"), L.t("ভাসমান মাইক দেখানোর জন্য দরকার", "Needed to show the floating mic"), L.t("চালু", "Allow"), false,
                { Settings.canDrawOverlays(this) },
                { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))) }),
            Step(L.t("ব্যাকগ্রাউন্ডে চালু রাখা", "Keep running in background"), L.t("ব্যাটারি সীমা বন্ধ", "Battery limit off"), L.t("যেন ফোন মাইক বন্ধ না করে দেয়", "So the phone does not stop the mic"), L.t("দিন", "Allow"), true,
                { (getSystemService(POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(packageName) },
                {
                    try {
                        startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
                    } catch (_: Exception) {
                        startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                    }
                })
        )
        if (Build.VERSION.SDK_INT >= 33) list += Step(L.t("নোটিফিকেশন", "Notifications"), L.t("চালু আছে", "On"), L.t("মাইক বের করা বা বন্ধ করার শর্টকাট", "Shortcuts to show or stop the mic"), L.t("দিন", "Allow"), true,
            { checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED },
            { requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIF) })
        return list
    }

    /** Names of required steps that are not done yet. */
    private fun setupMissing() = setupSteps().filter { !it.optional && !it.done() }.map { it.title }

    // ================================================================ actions

    private fun toggleMaster() {
        if (OverlayService.running) {
            OverlayService.stop(this)
            main.postDelayed({ refreshVisible() }, 300)
            return
        }
        if (setupMissing().isNotEmpty()) {
            toast(L.t("আগে সেটআপ শেষ করুন", "Finish setup first"))
            openSetup()
            return
        }
        try {
            OverlayService.start(this)
            toast(L.t("ভাসমান মাইক চালু হয়েছে", "Floating mic is on"))
        } catch (e: Exception) {
            toast(L.t("চালু করা যায়নি: ${e.message}", "Could not turn on: ${e.message}"))
        }
        main.postDelayed({ refreshVisible() }, 400)
    }

    private fun addTile() {
        if (Build.VERSION.SDK_INT < 33) return
        getSystemService(StatusBarManager::class.java).requestAddTileService(
            ComponentName(this, VoxaTileService::class.java), "Voxa",
            Icon.createWithResource(this, R.drawable.ic_stat_mic), mainExecutor
        ) { result ->
            if (result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED ||
                result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED
            ) toast(L.t("নোটিফিকেশন বার নামালেই Voxa টাইল পাবেন", "Pull down Quick Settings to find the Voxa tile"))
        }
    }

    @Volatile private var modelChecking = false
    private var modelStatusUpdater: (() -> Unit)? = null
    private val keyCheck = Runnable { checkModel(force = true) }

    /** Finds the free model in the background and refreshes whatever is on screen. */
    private fun checkModel(force: Boolean) {
        if (!prefs.autoModelEnabled || prefs.apiKey.isBlank() || modelChecking) return
        modelChecking = true
        modelStatusUpdater?.invoke()
        Thread {
            ModelPicker.pick(prefs, force = force)
            main.post { modelChecking = false; modelStatusUpdater?.invoke(); refreshVisible() }
        }.start()
    }

    private fun testKey() {
        toast(L.t("পরীক্ষা করা হচ্ছে…", "Testing…"))
        Thread {
            var r = runCatching { GeminiClient(prefs).testKey() }
            // Only if the default model fails, find another free one and test again.
            val e = r.exceptionOrNull() as? GeminiClient.GeminiException
            if (e != null && prefs.autoModelEnabled && (e.modelUnusable || e.code == 400)) {
                ModelPicker.pick(prefs, force = true, exclude = setOf(prefs.effectiveModel))
                r = runCatching { GeminiClient(prefs).testKey() }
            } else if (r.isSuccess && ModelPicker.needsCheck(prefs)) {
                main.post { checkModel(force = false) }
            }
            main.post {
                r.onSuccess { toast(L.t("✓ key কাজ করছে · ${prefs.effectiveModel}", "✓ Key works · ${prefs.effectiveModel}")) }
                    .onFailure { toast((it as? GeminiClient.GeminiException)?.userMessage ?: L.t("সমস্যা: ${it.message}", "Problem: ${it.message}")) }
                refreshVisible()
            }
        }.start()
    }

    private fun pickModel(field: EditText) {
        toast(L.t("মডেলের তালিকা আনা হচ্ছে…", "Loading models…"))
        Thread {
            val r = runCatching { GeminiClient(prefs).listModels() }
            main.post {
                r.onSuccess { models ->
                    if (models.isEmpty()) { toast(L.t("কোনো মডেল পাওয়া যায়নি", "No models found")); return@onSuccess }
                    AlertDialog.Builder(this, android.R.style.Theme_Material_Light_Dialog_Alert)
                        .setTitle(L.t("মডেল বেছে নিন", "Choose a model"))
                        .setItems(models.toTypedArray()) { _, i -> field.setText(models[i]) }
                        .setNegativeButton(L.t("বাতিল", "Cancel"), null).show()
                }.onFailure { toast((it as? GeminiClient.GeminiException)?.userMessage ?: L.t("সমস্যা: ${it.message}", "Problem: ${it.message}")) }
            }
        }.start()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refreshVisible()
        if (requestCode == REQ_MIC && grantResults.firstOrNull() != PackageManager.PERMISSION_GRANTED &&
            !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)
        ) {
            toast(L.t("App info > Permissions > Microphone থেকে অনুমতি দিন", "Allow it in App info > Permissions > Microphone"))
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }
    }

    private fun copy(text: String) {
        (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Voxa", text))
        toast(L.t("কপি হয়েছে", "Copied"))
    }

    private fun open(url: String) {
        try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (_: Exception) {}
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    // ---------------------------------------------------------------- for screenshots in tests
    internal fun debugOpen(name: String) {
        when (name) {
            "home" -> showTab(0); "history" -> showTab(1); "settings" -> showTab(2)
            "appearance" -> openAppearance(); "autohide" -> openAutoHide(); "language" -> openLanguage()
            "update" -> showUpdate(Updater.Info("v5.6", "## What is new\n- Text arrives almost instantly after ✓\n- Smarter punctuation\n- Small fixes and polish", Updater.FALLBACK_DOWNLOAD))
            "style" -> openStyle(); "applang" -> openAppLanguage(); "gemini" -> openGemini(); "setup" -> openSetup(); "guide" -> openGuide(); "about" -> openAbout()
        }
    }
    internal fun debugRoot(): View = root

    companion object {
        private const val REQ_MIC = 1
        private const val REQ_NOTIF = 2
    }
}
