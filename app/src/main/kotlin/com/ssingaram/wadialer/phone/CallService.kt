package com.ssingaram.wadialer.phone

import android.app.KeyguardManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.InCallService
import android.telecom.TelecomManager
import android.telecom.VideoProfile
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import com.ssingaram.wadialer.Book
import com.ssingaram.wadialer.R
import com.ssingaram.wadialer.Sims
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

object Phone {
    fun isDefault(c: Context) = c.getSystemService(TelecomManager::class.java).defaultDialerPackage == c.packageName
    fun canFillScreen(c: Context) = Build.VERSION.SDK_INT < 34 || c.getSystemService(NotificationManager::class.java).canUseFullScreenIntent()
}

/** One phone call as the screens see it. */
data class PhoneCall(
    val call: Call, val state: Int, val name: String, val number: String, val since: Long, val sim: String?,
    val canHold: Boolean, val canMerge: Boolean, val ended: String?,
) {
    val ringing get() = state == Call.STATE_RINGING
}

object Ongoing {
    internal val list = MutableStateFlow<List<PhoneCall>>(emptyList())
    /** Most urgent first: ringing, then dialling or talking, then on hold. */
    val calls: StateFlow<List<PhoneCall>> = list
    internal val sound = MutableStateFlow<CallAudioState?>(null)
    val audio: StateFlow<CallAudioState?> = sound
    /** True while the call screen is in front, when a banner would only cover it. */
    internal val onScreen = MutableStateFlow(false)
    internal var service: CallService? = null

    fun answer() { list.value.firstOrNull { it.ringing }?.call?.answer(VideoProfile.STATE_AUDIO_ONLY) }
    fun decline() { list.value.firstOrNull { it.ringing }?.call?.reject(false, null) }
    fun end() { list.value.firstOrNull { !it.ringing }?.call?.disconnect() }
    fun mute(on: Boolean) { service?.setMuted(on) }
    fun route(r: Int) { service?.setAudioRoute(r) }
    fun merge(p: PhoneCall) {
        val other = p.call.conferenceableCalls.firstOrNull()
        if (other != null) p.call.conference(other) else p.call.mergeConference()
    }
}

/** Android connects this while a phone call exists and WA Dialer is the default phone app. Android itself plays the ringtone. */
class CallService : InCallService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val notes by lazy { NotificationManagerCompat.from(this) }

    private val watcher = object : Call.Callback() {
        override fun onStateChanged(call: Call, state: Int) = update()
        override fun onDetailsChanged(call: Call, details: Call.Details) = update()
        override fun onConferenceableCallsChanged(call: Call, conferenceableCalls: MutableList<Call>) = update()
        override fun onParentChanged(call: Call, parent: Call?) = update()
        override fun onChildrenChanged(call: Call, children: MutableList<Call>) = update()
    }

    override fun onCreate() {
        super.onCreate()
        Ongoing.service = this
        getSystemService(NotificationManager::class.java).createNotificationChannels(listOf(
            NotificationChannel(INCOMING, "Incoming calls", NotificationManager.IMPORTANCE_HIGH).apply { setSound(null, null); enableVibration(false); lockscreenVisibility = 1 },
            NotificationChannel(ONGOING, "Calls in progress", NotificationManager.IMPORTANCE_LOW),
        ))
        // Names appear as soon as contacts have loaded.
        scope.launch { Book.state.drop(1).collect { update() } }
        scope.launch { Ongoing.onScreen.drop(1).collect { post() } }
    }

    override fun onDestroy() {
        scope.cancel()
        Ongoing.service = null; Ongoing.list.value = emptyList(); Ongoing.sound.value = null
        notes.cancel(1); notes.cancel(2)
        super.onDestroy()
    }

    override fun onCallAdded(call: Call) {
        call.registerCallback(watcher)
        update()
        val ringing = call.state == Call.STATE_RINGING
        // A ringing call normally shows through its notification: a banner, or the full screen when locked.
        if (!ringing || !notes.areNotificationsEnabled() || !Phone.canFillScreen(this) || dark()) show()
        if (ringing) scope.launch {
            // Android's lock-screen notification sometimes leaves the screen off, so make sure the caller is visible.
            repeat(5) {
                delay(1200)
                if (Ongoing.list.value.none { it.ringing } || !dark()) return@launch
                wake(); show()
            }
        }
    }

    /** Screen off, or locked without our call screen on top of the lock. */
    private fun dark(): Boolean {
        val on = getSystemService(PowerManager::class.java).isInteractive
        return !on || (getSystemService(KeyguardManager::class.java).isKeyguardLocked && !Ongoing.onScreen.value)
    }

    @Suppress("DEPRECATION")
    private fun wake() = runCatching {
        getSystemService(PowerManager::class.java).newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "wadialer:ring").acquire(3000)
    }

    override fun onCallRemoved(call: Call) { call.unregisterCallback(watcher); update() }
    override fun onCallAudioStateChanged(state: CallAudioState) { Ongoing.sound.value = state }
    override fun onBringToForeground(showDialpad: Boolean) = show()
    private fun show() { runCatching { startActivity(InCallActivity.open(this)) } }

    private fun snapshot(c: Call): PhoneCall {
        val d = c.details
        val number = if (d.handlePresentation == TelecomManager.PRESENTATION_ALLOWED) d.handle?.schemeSpecificPart.orEmpty() else ""
        val group = d.hasProperty(Call.Details.PROPERTY_CONFERENCE)
        val name = when {
            group -> "Group call"
            else -> Book.find(number)?.first?.name ?: d.callerDisplayName?.takeIf { it.isNotBlank() } ?: number.ifBlank { if (d.handle?.scheme == "voicemail") "Voicemail" else "Private number" }
        }
        return PhoneCall(c, c.state, name, number, d.connectTimeMillis, if (Sims.all(this).size > 1) Sims.label(this, d.accountHandle) else null,
            d.can(Call.Details.CAPABILITY_HOLD), c.conferenceableCalls.isNotEmpty() || d.can(Call.Details.CAPABILITY_MERGE_CONFERENCE),
            if (c.state == Call.STATE_DISCONNECTED) d.disconnectCause?.label?.toString()?.takeIf { it.isNotBlank() } ?: "Call ended" else null)
    }

    private fun rank(s: Int) = when (s) {
        Call.STATE_RINGING -> 0
        Call.STATE_SELECT_PHONE_ACCOUNT, Call.STATE_NEW, Call.STATE_CONNECTING, Call.STATE_DIALING -> 1
        Call.STATE_ACTIVE -> 2
        Call.STATE_HOLDING -> 3
        else -> 4
    }

    private fun update() {
        Ongoing.list.value = calls.filter { it.parent == null }.map(::snapshot).sortedBy { rank(it.state) }
        post()
    }

    private fun intent(code: Int, action: String) = PendingIntent.getBroadcast(this, code, Intent(this, CallActions::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE)

    private var posted: Any? = null

    private fun post() {
        val live = Ongoing.list.value.filter { it.ended == null }
        val ring = live.firstOrNull { it.ringing }
        val talk = live.firstOrNull { !it.ringing }
        // Posting the same thing again can cancel the full-screen launch that is under way.
        val key = if (ring == null || Ongoing.onScreen.value) null else listOf(ring.call, ring.name, ring.sim)
        val same = key != null && key == posted
        posted = key
        val screen = PendingIntent.getActivity(this, 1, InCallActivity.open(this), PendingIntent.FLAG_IMMUTABLE)
        runCatching {
            if (ring == null || Ongoing.onScreen.value) notes.cancel(1) else if (!same) {
                val answer = PendingIntent.getActivity(this, 2, InCallActivity.open(this).setAction(InCallActivity.ANSWER), PendingIntent.FLAG_IMMUTABLE)
                val b = NotificationCompat.Builder(this, INCOMING).setSmallIcon(R.drawable.ic_call).setCategory(NotificationCompat.CATEGORY_CALL)
                    .setPriority(NotificationCompat.PRIORITY_MAX).setOngoing(true).setContentIntent(screen).setFullScreenIntent(screen, true)
                    .setContentTitle(ring.name).setContentText(listOfNotNull("Incoming call", ring.sim).joinToString(" · "))
                    .setStyle(NotificationCompat.CallStyle.forIncomingCall(Person.Builder().setName(ring.name).setImportant(true).build(), intent(3, CallActions.DECLINE), answer))
                notes.notify(1, b.build())
            }
            if (talk == null) notes.cancel(2) else {
                val b = NotificationCompat.Builder(this, ONGOING).setSmallIcon(R.drawable.ic_call).setCategory(NotificationCompat.CATEGORY_CALL)
                    .setOngoing(true).setContentIntent(screen).setContentTitle(talk.name)
                    .setContentText(if (talk.state == Call.STATE_HOLDING) "On hold" else if (talk.state == Call.STATE_ACTIVE) "Call in progress" else "Calling")
                    .addAction(R.drawable.ic_call, "End call", intent(4, CallActions.END))
                if (talk.state == Call.STATE_ACTIVE && talk.since > 0) b.setWhen(talk.since).setUsesChronometer(true).setShowWhen(true)
                notes.notify(2, b.build())
            }
        }.onFailure { if (ring != null) show() } // whatever goes wrong, a ringing call must be visible
    }

    private companion object { const val INCOMING = "incoming"; const val ONGOING = "ongoing" }
}

class CallActions : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) { when (i.action) { DECLINE -> Ongoing.decline(); END -> Ongoing.end() } }
    companion object { const val DECLINE = "decline"; const val END = "end" }
}
