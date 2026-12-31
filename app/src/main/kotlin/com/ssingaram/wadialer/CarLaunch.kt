package com.ssingaram.wadialer

import android.app.ActivityOptions
import android.app.KeyguardManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.view.Display
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Opens the WhatsApp call on the phone after a tap on the car screen.
 *
 * Android allows this with "Appear on top", but ColorOS (Oppo, OnePlus, realme) can still block an app that shows
 * nothing on the phone. So a banner goes up first, which makes the app visible, and there is a second route and
 * finally a tap target in case the first is refused.
 */
object CarLaunch {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    private var banner: TextView? = null

    /** Tests pretend that the phone refuses the first n routes. */
    internal var refuse = 0

    fun locked(c: Context) = c.getSystemService(KeyguardManager::class.java).isDeviceLocked

    private suspend fun answered(ms: Long) = withTimeoutOrNull(ms) { WaLink.step.first { it != WaLink.Step.ASKED } } != null

    fun start(c: Context, e: WaEntry, name: String, number: String) {
        val app = c.applicationContext
        // One request number for every route, so the call can never be placed twice.
        val i = WaLink.intent(app, e, name, number).putExtra("request", System.nanoTime()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        WaLink.set(app, WaLink.Step.ASKED)
        job?.cancel()
        hide(app)
        job = scope.launch {
            if (!app.getSystemService(PowerManager::class.java).isInteractive) wake(app)
            if (locked(app)) {
                // Only the system may open a screen over the lock; this asks it to, and then for the PIN or fingerprint.
                WaLink.prompt(app, i, name)
                if (!answered(45_000)) WaLink.set(app, WaLink.Step.BLOCKED, "phone stayed locked")
                return@launch
            }
            show(app, "Calling $name on WhatsApp", i)
            delay(350) // the banner must really be on screen first
            val routes = listOf<() -> Unit>({ direct(app, i) }, { pending(app, i) })
            for ((n, go) in routes.withIndex()) {
                if (n >= refuse) runCatching(go)
                if (answered(1800)) { WaLink.route = n + 1; delay(600); hide(app); return@launch }
            }
            WaLink.set(app, WaLink.Step.BLOCKED)
            WaLink.prompt(app, i, name)
            banner?.text = "Tap here to call $name on WhatsApp"
            withTimeoutOrNull(45_000) { WaLink.step.first { it != WaLink.Step.BLOCKED } }
            hide(app)
        }
    }

    private fun onPhone() = ActivityOptions.makeBasic().setLaunchDisplayId(Display.DEFAULT_DISPLAY)

    private fun direct(c: Context, i: Intent) = c.startActivity(i, onPhone().toBundle())

    @Suppress("DEPRECATION")
    private fun pending(c: Context, i: Intent) {
        val creator = ActivityOptions.makeBasic()
        if (Build.VERSION.SDK_INT >= 35) creator.setPendingIntentCreatorBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
        val p = PendingIntent.getActivity(c, 10, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT, if (Build.VERSION.SDK_INT >= 35) creator.toBundle() else null)
        val sender = onPhone()
        if (Build.VERSION.SDK_INT >= 34) sender.setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
        p.send(c, 0, null, null, null, null, sender.toBundle())
    }

    @Suppress("DEPRECATION")
    private fun wake(c: Context) {
        runCatching {
            c.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "wadialer:car").acquire(10_000)
        }
    }

    private fun show(c: Context, text: String, i: Intent) {
        if (!Settings.canDrawOverlays(c)) return
        val d = c.resources.displayMetrics.density
        val v = TextView(c).apply {
            this.text = text
            setTextColor(Color.WHITE); textSize = 17f
            setPadding((22 * d).toInt(), (16 * d).toInt(), (22 * d).toInt(), (16 * d).toInt())
            background = GradientDrawable().apply { setColor(0xFF0B7A4B.toInt()); cornerRadius = 28 * d }
            setOnClickListener { runCatching { direct(c, i) } }
        }
        val at = WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON, PixelFormat.TRANSLUCENT)
        at.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        at.y = (56 * d).toInt()
        if (runCatching { c.getSystemService(WindowManager::class.java).addView(v, at) }.isSuccess) banner = v
    }

    private fun hide(c: Context) {
        banner?.let { v -> runCatching { c.getSystemService(WindowManager::class.java).removeView(v) } }
        banner = null
    }
}
