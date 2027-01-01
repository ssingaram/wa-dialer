package com.ssingaram.wadialer

import android.app.Activity
import android.app.KeyguardManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.widget.Toast
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.flow.MutableStateFlow

/** Follows one WhatsApp call request, so a failure can be explained instead of nothing happening. */
object WaLink {
    enum class Step(val text: String) {
        NONE(""),
        ASKED("Asked the phone to open WhatsApp"),
        BLOCKED("The phone stopped WA Dialer from opening WhatsApp in the background"),
        OPENED("WhatsApp opened and may be waiting for you to confirm the call"),
        CALLING("WhatsApp started the call"),
        CHAT("WhatsApp closed the call request, so its chat was opened"),
        REFUSED("Android refused to open the WhatsApp call"),
    }

    val step = MutableStateFlow(Step.NONE)
    /** Which way in worked from the car: 1 is the direct one. Shown in Setup. */
    internal var route = 0
    private var done = 0L

    /** True once per request, however many routes deliver it. */
    fun first(request: Long): Boolean = (request == 0L || request != done).also { done = request }
    private fun prefs(c: Context) = c.getSharedPreferences("dialer", Context.MODE_PRIVATE)
    fun last(c: Context): String? = prefs(c).getString("waLast", null)

    fun set(c: Context, s: Step, detail: String = "") {
        step.value = s
        if (s != Step.ASKED) prefs(c).edit().putString("waLast", s.text + if (detail.isBlank()) "" else ": $detail").apply()
    }

    fun intent(c: Context, e: WaEntry, name: String, number: String): Intent = Intent(c, WaCallActivity::class.java)
        .putExtra("id", e.id).putExtra("mime", e.mime).putExtra("app", e.app).putExtra("name", name).putExtra("number", number)

    /** One tap on the phone finishes the job when it won't let the car open WhatsApp. */
    fun prompt(c: Context, i: Intent, name: String) = runCatching {
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("whatsapp", "WhatsApp calls from the car", NotificationManager.IMPORTANCE_HIGH))
        val p = PendingIntent.getActivity(c, 9, i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        nm.notify(9, NotificationCompat.Builder(c, "whatsapp").setSmallIcon(R.drawable.ic_net_call).setContentTitle("Call $name on WhatsApp").setContentText("Tap to start the call")
            .setPriority(NotificationCompat.PRIORITY_MAX).setCategory(NotificationCompat.CATEGORY_CALL).setAutoCancel(true).setTimeoutAfter(60_000)
            .setContentIntent(p).setFullScreenIntent(p, true).build())
    }
}

/**
 * Hands a call to WhatsApp the way the Contacts app does: from a visible screen and without NEW_TASK.
 * With NEW_TASK, Android may only bring an already open WhatsApp to the front. Unlocks first if needed.
 */
class WaCallActivity : Activity() {
    private val ui = Handler(Looper.getMainLooper())
    private var sentAt = 0L
    private var front = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null || !WaLink.first(intent.getLongExtra("request", 0))) { finish(); return }
        WaLink.set(this, WaLink.Step.OPENED)
        getSystemService(NotificationManager::class.java).cancel(9)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        val guard = getSystemService(KeyguardManager::class.java)
        if (!guard.isKeyguardLocked) return go()
        guard.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() = go()
            override fun onDismissCancelled() = finish()
            override fun onDismissError() = finish()
        })
    }

    override fun onResume() { super.onResume(); front = true }
    override fun onPause() { front = false; super.onPause() }
    override fun onDestroy() { ui.removeCallbacksAndMessages(null); super.onDestroy() }

    private fun go() {
        val e = WaEntry(intent.getLongExtra("id", -1), intent.getStringExtra("mime").orEmpty(), intent.getStringExtra("app").orEmpty())
        HelperService.expect(intent.getStringExtra("name").orEmpty(), intent.getStringExtra("number").orEmpty())
        val sent = runCatching { startActivity(Calls.whatsAppIntent(e)) }
        if (sent.isFailure) return chat(WaLink.Step.REFUSED, sent.exceptionOrNull()?.let { "${it.javaClass.simpleName} ${it.message.orEmpty().take(120)}" }.orEmpty())
        sentAt = SystemClock.elapsedRealtime()
        watch()
    }

    /** WhatsApp gives no answer, so listen for the phone switching to its internet-call sound mode. */
    private fun watch() {
        val waited = SystemClock.elapsedRealtime() - sentAt
        when {
            getSystemService(AudioManager::class.java).mode == AudioManager.MODE_IN_COMMUNICATION -> { WaLink.set(this, WaLink.Step.CALLING); finish() }
            waited > 4000 && front -> chat(WaLink.Step.CHAT, "")
            waited < (if (HelperService.running()) 8000 else 4000) -> ui.postDelayed(::watch, 150)
            // Back in front means WhatsApp closed the request. Otherwise WhatsApp is showing something: leave it alone.
            front -> chat(WaLink.Step.CHAT, "")
            else -> { WaLink.set(this, WaLink.Step.OPENED); finish() }
        }
    }

    private fun chat(s: WaLink.Step, detail: String) {
        val number = intent.getStringExtra("number").orEmpty()
        val ok = number.isNotBlank() && runCatching {
            startActivity(Messages.whatsAppIntent(number, "", Messages.country(this), intent.getStringExtra("app").orEmpty()))
        }.isSuccess
        WaLink.set(this, s, detail)
        Toast.makeText(this, if (ok) "Tap the call button at the top of the chat" else Calls.message(Calls.Outcome.FAILED, ""), Toast.LENGTH_LONG).show()
        finish()
    }
}
