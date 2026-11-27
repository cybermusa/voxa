package com.kotha.voice

import android.Manifest
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.service.quicksettings.TileService
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.Toast
import kotlin.math.hypot

/**
 * The floating mic. No Accessibility needed: it draws over other apps and records through a
 * microphone foreground service. Finished text is copied, so Gboard offers it as a one-tap paste.
 * After a few idle seconds it slides to the screen edge and becomes invisible; tap that edge to bring it back.
 */
class OverlayService : Service(), LiveTranscriber.Callback {

    private val main = Handler(Looper.getMainLooper())
    private lateinit var prefs: Prefs
    private lateinit var wm: WindowManager
    private lateinit var view: BubbleView
    private lateinit var params: WindowManager.LayoutParams
    private var attached = false
    private var dragging = false

    private var transcriber: LiveTranscriber? = null
    private var anim: ValueAnimator? = null

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        main.post {
            when (key) {
                "bubble_alpha", "bubble_size", "peek_alpha" -> applyAppearance()
                "auto_hide", "auto_hide_sec" -> {
                    if (!prefs.autoHide && view.state == BubbleView.State.HIDDEN) reveal() else scheduleHide()
                }
                "bubble_hidden" -> { updateVisibility(); updateNotification() }
                "pos_x", "pos_y" -> if (!dragging && view.state == BubbleView.State.IDLE && anim == null) applyLayout()
            }
        }
    }

    private val hideRunnable = Runnable { hideToEdge() }
    private val collapseRunnable = Runnable { setState(BubbleView.State.IDLE); scheduleHide() }
    private val limitWatch = object : Runnable {
        override fun run() {
            val t = transcriber ?: return
            if (view.state == BubbleView.State.RECORDING) {
                if (!t.isRunning) finishRecording() else main.postDelayed(this, 500)
            }
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        L.init(this)
        prefs = Prefs(this)
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        view = BubbleView(this)
        params = WindowManager.LayoutParams(
            1, 1,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) fitInsetsTypes = 0
        }
        attachTouch()
        prefs.sp.registerOnSharedPreferenceChangeListener(prefListener)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> { stopSelf(); return START_NOT_STICKY }
            ACTION_TOGGLE_HIDE, ACTION_REVEAL -> {
                if (running) {
                    prefs.bubbleHidden = false
                    if (view.state == BubbleView.State.HIDDEN) reveal() else { updateVisibility(); scheduleHide() }
                    return START_NOT_STICKY
                }
            }
        }
        if (!running) {
            if (!goForeground()) { stopSelf(); return START_NOT_STICKY }
            running = true
            prefs.bubbleHidden = false
            requestTileUpdate()
        }
        applyAppearance()
        if (view.state == BubbleView.State.HIDDEN) reveal() else { updateVisibility(); scheduleHide() }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        running = false
        transcriber?.cancel()
        transcriber = null
        anim?.cancel()
        main.removeCallbacksAndMessages(null)
        prefs.sp.unregisterOnSharedPreferenceChangeListener(prefListener)
        detach()
        requestTileUpdate()
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        main.postDelayed({ if (attached) applyLayout() }, 250)
    }

    // ---------------------------------------------------------------- foreground + notification

    private fun goForeground(): Boolean {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED ||
            !Settings.canDrawOverlays(this)
        ) {
            toast(L.t("আগে Voxa অ্যাপে অনুমতিগুলো দিন", "Give the permissions in the Voxa app first"))
            return false
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, L.t("ভাসমান মাইক", "Floating mic"), NotificationManager.IMPORTANCE_MIN).apply { setShowBadge(false) }
        )
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                startForeground(NOTIF_ID, buildNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            } else {
                startForeground(NOTIF_ID, buildNotification())
            }
            true
        } catch (e: Exception) {
            toast(L.t("ভাসমান মাইক চালু করা যায়নি। Voxa অ্যাপ খুলে চালু করুন", "Could not start the floating mic. Open Voxa and turn it on"))
            false
        }
    }

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val reveal = PendingIntent.getService(this, 1,
            Intent(this, OverlayService::class.java).setAction(ACTION_REVEAL), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 2,
            Intent(this, OverlayService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_mic)
            .setContentTitle(L.t("Voxa · ভাসমান মাইক চালু", "Voxa · floating mic is on"))
            .setContentText(L.t("কিনারার ছোট ট্যাবে চাপলেই সরাসরি শোনা শুরু হবে", "Tap the small edge tab to start listening"))
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, L.t("মাইক বের করুন", "Show mic"), reveal).build())
            .addAction(Notification.Action.Builder(null, L.t("বন্ধ করুন", "Turn off"), stop).build())
            .build()
    }

    private fun updateNotification() {
        if (running) getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification())
    }

    private fun requestTileUpdate() {
        try { TileService.requestListeningState(this, ComponentName(this, VoxaTileService::class.java)) } catch (_: Exception) {}
    }

    // ---------------------------------------------------------------- window

    private fun idleAlpha() = prefs.bubbleAlpha / 100f

    private fun applyAppearance() {
        view.bubbleSizePx = dp(prefs.bubbleSizeDp)
        view.hiddenHandleAlpha = prefs.hiddenAlpha / 100f
        view.alpha = if (view.state == BubbleView.State.IDLE) idleAlpha() else 1f
        view.invalidate()
        if (attached) applyLayout()
    }

    private fun updateVisibility() {
        val show = view.state != BubbleView.State.IDLE && view.state != BubbleView.State.HIDDEN || !prefs.bubbleHidden
        if (show) attach() else detach()
    }

    private fun attach() {
        if (!attached) {
            try { applyLayout(addNow = true); attached = true } catch (_: Exception) { attached = false }
        } else applyLayout()
    }

    private fun detach() {
        if (attached) {
            try { wm.removeView(view) } catch (_: Exception) {}
            attached = false
        }
    }

    private fun screenSize(): Pair<Int, Int> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val b = wm.currentWindowMetrics.bounds
            b.width() to b.height()
        } else {
            val dm = resources.displayMetrics
            dm.widthPixels to dm.heightPixels
        }
    }

    private fun idleSize() = view.bubbleSizePx + view.pad * 2

    private fun idlePosition(): Pair<Int, Int> {
        val (sw, sh) = screenSize()
        val size = idleSize()
        val x = (if (prefs.posX == Int.MIN_VALUE) sw - size - dp(2) else prefs.posX).coerceIn(0, (sw - size).coerceAtLeast(0))
        val y = (if (prefs.posY == Int.MIN_VALUE) (sh * 0.42f).toInt() else prefs.posY).coerceIn(dp(24), (sh - size).coerceAtLeast(dp(24)))
        return x to y
    }

    private fun onRightSide(): Boolean {
        val (sw, _) = screenSize()
        val (ix, _) = idlePosition()
        return ix + idleSize() / 2 > sw / 2
    }

    private fun applyLayout(addNow: Boolean = false) {
        val (sw, sh) = screenSize()
        val (ix, iy) = idlePosition()
        val w = view.windowWidth()
        val h = view.windowHeight()
        when (view.state) {
            BubbleView.State.IDLE -> { params.x = ix; params.y = iy }
            BubbleView.State.HIDDEN -> {
                params.x = if (view.hiddenOnRight) sw - w else 0
                params.y = (iy + idleSize() / 2 - h / 2).coerceIn(0, (sh - h).coerceAtLeast(0))
            }
            else -> {
                val right = ix + idleSize() / 2 > sw / 2
                params.x = (if (right) ix + idleSize() - w else ix).coerceIn(0, (sw - w).coerceAtLeast(0))
                params.y = (iy + idleSize() / 2 - h / 2).coerceIn(dp(24), (sh - h).coerceAtLeast(0))
            }
        }
        params.width = w
        params.height = h
        if (addNow) wm.addView(view, params) else if (attached) try { wm.updateViewLayout(view, params) } catch (_: Exception) {}
    }

    private fun setState(s: BubbleView.State) {
        main.removeCallbacks(collapseRunnable)
        anim?.cancel()
        view.state = s
        view.alpha = when (s) {
            BubbleView.State.IDLE -> idleAlpha()
            BubbleView.State.HIDDEN -> 1f
            else -> PILL_ALPHA
        }
        updateVisibility()
    }

    // ---------------------------------------------------------------- auto-hide

    private fun scheduleHide() {
        main.removeCallbacks(hideRunnable)
        if (prefs.autoHide && view.state == BubbleView.State.IDLE) {
            main.postDelayed(hideRunnable, prefs.autoHideSec * 1000L)
        }
    }

    /** Slide out to the nearest edge while fading to nothing, then leave an invisible tap strip there. */
    private fun hideToEdge() {
        if (view.state != BubbleView.State.IDLE || dragging || !attached) return
        val (sw, _) = screenSize()
        val right = onRightSide()
        val startX = params.x
        val endX = if (right) sw - idleSize() / 3 else -idleSize() * 2 / 3
        val startAlpha = view.alpha
        anim?.cancel()
        anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 320
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                val f = it.animatedValue as Float
                params.x = (startX + (endX - startX) * f).toInt()
                view.alpha = startAlpha * (1f - f)
                if (attached) try { wm.updateViewLayout(view, params) } catch (_: Exception) {}
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) { cancelled = true }
                override fun onAnimationEnd(animation: Animator) {
                    anim = null
                    if (cancelled) return
                    view.hiddenOnRight = right
                    view.state = BubbleView.State.HIDDEN
                    view.alpha = 1f
                    applyLayout()
                }
            })
            start()
        }
    }

    /** Bring the mic back out from the edge. */
    private fun reveal() {
        if (view.state != BubbleView.State.HIDDEN) { scheduleHide(); return }
        val (sw, _) = screenSize()
        val right = view.hiddenOnRight
        view.state = BubbleView.State.IDLE
        view.alpha = 0f
        applyLayout()
        attach()
        val endX = params.x
        val startX = if (right) sw - idleSize() / 3 else -idleSize() * 2 / 3
        val target = idleAlpha()
        anim?.cancel()
        anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 260
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                val f = it.animatedValue as Float
                params.x = (startX + (endX - startX) * f).toInt()
                view.alpha = target * f
                if (attached) try { wm.updateViewLayout(view, params) } catch (_: Exception) {}
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    anim = null
                    view.alpha = target
                    applyLayout()
                    scheduleHide()
                }
            })
            start()
        }
    }

    // ---------------------------------------------------------------- touch

    private fun attachTouch() {
        val slop = ViewConfiguration.get(this).scaledTouchSlop
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0

        view.setOnTouchListener { _, ev ->
            when (view.state) {
                BubbleView.State.HIDDEN -> {
                    if (ev.actionMasked == MotionEvent.ACTION_UP) {
                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        // Straight to ✕ ✓; if recording can't start (no permission/key), just show the mic.
                        if (!startRecording()) reveal()
                    }
                    return@setOnTouchListener true
                }
                BubbleView.State.IDLE -> {}
                else -> {
                    if (ev.actionMasked == MotionEvent.ACTION_UP) onPillTap(view.hit(ev.x))
                    return@setOnTouchListener true
                }
            }
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    main.removeCallbacks(hideRunnable)
                    anim?.cancel()
                    downX = ev.rawX; downY = ev.rawY
                    startX = params.x; startY = params.y
                    dragging = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - downX
                    val dy = ev.rawY - downY
                    if (!dragging && hypot(dx, dy) > slop) dragging = true
                    if (dragging) {
                        params.x = startX + dx.toInt()
                        params.y = startY + dy.toInt()
                        if (attached) wm.updateViewLayout(view, params)
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (dragging) snapToEdge()
                    else {
                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        startRecording()
                    }
                }
                MotionEvent.ACTION_CANCEL -> { dragging = false; scheduleHide() }
            }
            true
        }
    }

    private fun snapToEdge() {
        val (sw, _) = screenSize()
        val size = params.width
        val target = if (params.x + size / 2 > sw / 2) sw - size - dp(2) else dp(2)
        val y = params.y
        anim = ValueAnimator.ofInt(params.x, target).apply {
            duration = 220
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                params.x = it.animatedValue as Int
                if (attached) try { wm.updateViewLayout(view, params) } catch (_: Exception) {}
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    anim = null
                    dragging = false
                    prefs.posY = y
                    prefs.posX = target
                    scheduleHide()
                }
            })
            start()
        }
    }

    // ---------------------------------------------------------------- recording

    private fun onPillTap(hit: BubbleView.Hit) {
        when (view.state) {
            BubbleView.State.RECORDING -> when (hit) {
                BubbleView.Hit.LEFT -> cancelAll()
                BubbleView.Hit.RIGHT -> finishRecording()
                else -> {}
            }
            BubbleView.State.PROCESSING -> if (hit == BubbleView.Hit.LEFT) cancelAll()
            BubbleView.State.DONE -> { setState(BubbleView.State.IDLE); scheduleHide() }
            else -> {}
        }
    }

    private fun startRecording(): Boolean {
        main.removeCallbacks(hideRunnable)
        if (Updater.pending(this) != null) {
            toast(L.t("Voxa-র নতুন সংস্করণ এসেছে। ব্যবহার করতে আগে আপডেট করুন", "A new Voxa version is out. Update to keep using it"))
            openApp(); scheduleHide(); return false
        }
        if (Updater.shouldCheck(this, 6 * 60 * 60 * 1000L)) Thread { Updater.check(this) }.start()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            toast(L.t("Voxa অ্যাপে মাইকের অনুমতি দিন", "Allow the microphone in the Voxa app")); openApp(); return false
        }
        if (prefs.apiKey.isBlank()) {
            toast(L.t("Voxa অ্যাপে Gemini API key বসান", "Add your Gemini API key in the Voxa app")); openApp(); return false
        }
        val t = LiveTranscriber(prefs, this)
        if (!t.start()) {
            toast(L.t("মাইক চালু করা যায়নি। অন্য কোনো অ্যাপ মাইক ব্যবহার করছে কি?", "Could not start the mic. Is another app using it?"))
            scheduleHide()
            return false
        }
        transcriber = t
        view.levelProvider = { t.level }
        setState(BubbleView.State.RECORDING)
        main.postDelayed(limitWatch, 500)
        return true
    }

    private fun cancelAll() {
        main.removeCallbacks(limitWatch)
        transcriber?.cancel()
        transcriber = null
        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        setState(BubbleView.State.IDLE)
        scheduleHide()
    }

    private fun finishRecording() {
        val t = transcriber ?: return
        main.removeCallbacks(limitWatch)
        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        setState(BubbleView.State.PROCESSING)
        t.finish()
    }

    override fun onFinal(text: String, speakMs: Long) {
        transcriber = null
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("Voxa", text))
        showDone(L.t("কপি হয়েছে · পেস্ট করুন", "Copied · paste it"), true)
        val words = LiveTranscriber.wordCount(text)
        Thread {
            History.add(this, text, speakMs)
            prefs.addStats(words, speakMs)
        }.start()
    }

    override fun onFailed(message: String, audio: ByteArray?, speakMs: Long) {
        transcriber = null
        toast(message)
        showDone(if (audio != null) L.t("নেট দুর্বল · ইতিহাসে রাখা হলো", "Weak internet · saved in History") else message, false)
        if (audio != null) Thread { History.addPending(this, audio, speakMs, message) }.start()
    }

    private fun showDone(msg: String, success: Boolean) {
        view.doneMessage = msg
        view.doneSuccess = success
        setState(BubbleView.State.DONE)
        main.postDelayed(collapseRunnable, if (success) 2000 else 3000)
    }

    private fun openApp() {
        try { startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
    }

    private fun toast(msg: String) = Toast.makeText(applicationContext, msg, Toast.LENGTH_LONG).show()

    companion object {
        @Volatile var running = false
        const val ACTION_STOP = "com.kotha.voice.STOP"
        const val ACTION_TOGGLE_HIDE = "com.kotha.voice.TOGGLE_HIDE"
        const val ACTION_REVEAL = "com.kotha.voice.REVEAL"
        private const val CHANNEL = "bubble"
        private const val NOTIF_ID = 7
        private const val PILL_ALPHA = 0.88f

        fun start(ctx: Context) = ctx.startForegroundService(Intent(ctx, OverlayService::class.java))
        fun stop(ctx: Context) = ctx.stopService(Intent(ctx, OverlayService::class.java))
    }
}
