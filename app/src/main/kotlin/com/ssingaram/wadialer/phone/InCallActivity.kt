package com.ssingaram.wadialer.phone

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.PowerManager
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.PhoneAccountHandle
import android.text.format.DateUtils
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallMerge
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.ssingaram.wadialer.Sims
import com.ssingaram.wadialer.ui.Dark
import com.ssingaram.wadialer.ui.MainActivity
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** The screen for ringing and ongoing phone calls. Also shows over the lock screen. */
class InCallActivity : ComponentActivity() {
    private var near: PowerManager.WakeLock? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(0), SystemBarStyle.dark(0))
        val pm = getSystemService(PowerManager::class.java)
        if (pm.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK))
            near = pm.newWakeLock(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, "wadialer:near").apply { setReferenceCounted(false) }
        if (savedInstanceState == null) act(intent)
        // Turn the screen off against the ear, but only when the earpiece is in use.
        lifecycleScope.launch {
            combine(Ongoing.calls, Ongoing.audio) { c, a -> c.any { !it.ringing && it.ended == null } && a?.route == CallAudioState.ROUTE_EARPIECE }
                .collect { on -> if (on) near?.acquire(4 * 60 * 60 * 1000L) else near?.takeIf { it.isHeld }?.release() }
        }
        setContent { MaterialTheme(Dark) { Surface(Modifier.fillMaxSize()) { InCall(::finishAndRemoveTask) } } }
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); act(intent) }
    private fun act(i: Intent?) { if (i?.action == ANSWER) Ongoing.answer() }
    override fun onStart() { super.onStart(); Ongoing.onScreen.value = true }
    override fun onStop() { Ongoing.onScreen.value = false; super.onStop() }
    override fun onDestroy() { near?.takeIf { it.isHeld }?.release(); super.onDestroy() }

    companion object {
        const val ANSWER = "answer"
        fun open(c: Context): Intent = Intent(c, InCallActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION)
    }
}

@Composable
private fun InCall(close: () -> Unit) {
    val c = LocalContext.current
    val calls by Ongoing.calls.collectAsStateWithLifecycle()
    val audio by Ongoing.audio.collectAsStateWithLifecycle()
    var last by remember { mutableStateOf<PhoneCall?>(null) }
    var keypad by remember { mutableStateOf(false) }
    var tones by remember { mutableStateOf("") }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(500) } }
    LaunchedEffect(calls) { calls.firstOrNull()?.let { last = it } ?: run { delay(1200); close() } }

    val p = calls.firstOrNull() ?: last?.copy(state = Call.STATE_DISCONNECTED, ended = last?.ended ?: "Call ended") ?: return
    val other = calls.firstOrNull { it.call != p.call && it.ended == null }
    val status = when (p.state) {
        Call.STATE_RINGING -> "Incoming call"
        Call.STATE_ACTIVE -> if (p.since > 0) DateUtils.formatElapsedTime(((now - p.since) / 1000).coerceAtLeast(0)) else "Connected"
        Call.STATE_HOLDING -> "On hold"
        Call.STATE_SELECT_PHONE_ACCOUNT -> "Choose a SIM"
        Call.STATE_DISCONNECTED, Call.STATE_DISCONNECTING -> p.ended ?: "Ending"
        else -> "Calling"
    }

    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (other != null) Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .clickable(enabled = !p.ringing) { if (other.state == Call.STATE_HOLDING) other.call.unhold() }.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(other.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(if (p.ringing) "Goes on hold if you answer" else "On hold", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (!p.ringing) Text("Swap", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.weight(0.6f))
        Text(p.name, fontSize = 34.sp, lineHeight = 40.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (p.number.isNotBlank() && p.number != p.name) Text(p.number, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(listOfNotNull(status, p.sim).joinToString(" · "), Modifier.padding(top = 10.dp), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.tertiary)
        if (tones.isNotEmpty() && keypad) Text(tones.takeLast(18), Modifier.padding(top = 10.dp), fontSize = 24.sp)
        Spacer(Modifier.weight(1f))

        when {
            p.ringing -> Row(Modifier.fillMaxWidth().padding(bottom = 48.dp), Arrangement.SpaceEvenly) {
                Big(Icons.Filled.CallEnd, "Decline", Color(0xFFD6453D)) { Ongoing.decline() }
                Big(Icons.Filled.Call, "Answer", Color(0xFF1E9E5F)) { Ongoing.answer() }
            }
            p.state == Call.STATE_SELECT_PHONE_ACCOUNT -> {
                @Suppress("DEPRECATION")
                val offered = p.call.details.intentExtras?.getParcelableArrayList<PhoneAccountHandle>(Call.AVAILABLE_PHONE_ACCOUNTS).orEmpty()
                val sims = Sims.all(c).let { all -> all.filter { offered.isEmpty() || it.first in offered }.ifEmpty { all } }
                sims.forEach { (h, label) -> FilledTonalButton({ p.call.phoneAccountSelected(h, false) }, Modifier.fillMaxWidth().padding(vertical = 6.dp).height(60.dp)) { Text(label, fontSize = 18.sp) } }
                Spacer(Modifier.height(24.dp))
                Big(Icons.Filled.CallEnd, "End call", Color(0xFFD6453D)) { p.call.disconnect() }
            }
            p.ended != null -> Unit
            else -> {
                if (keypad) Tones { k -> tones += k; p.call.playDtmfTone(k) } else Controls(p, other, audio)
                Row(Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 16.dp), Arrangement.SpaceEvenly, Alignment.CenterVertically) {
                    Small(Icons.Filled.Dialpad, if (keypad) "Hide keypad" else "Keypad", keypad) { keypad = !keypad }
                    Big(Icons.Filled.CallEnd, "End call", Color(0xFFD6453D), false) { p.call.disconnect() }
                    Small(Icons.Filled.PersonAdd, "Add call", false) { c.startActivity(Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                }
            }
        }
    }
}

@Composable
private fun Controls(p: PhoneCall, other: PhoneCall?, audio: CallAudioState?) = Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly) {
    val muted = audio?.isMuted == true
    Small(Icons.Filled.MicOff, if (muted) "Unmute" else "Mute", muted) { Ongoing.mute(!muted) }
    val held = p.state == Call.STATE_HOLDING
    if (p.canMerge && other != null) Small(Icons.AutoMirrored.Filled.CallMerge, "Merge", false) { Ongoing.merge(p) }
    else if (p.canHold || held) Small(if (held) Icons.Filled.PlayArrow else Icons.Filled.Pause, if (held) "Resume" else "Hold", held) { if (held) p.call.unhold() else p.call.hold() }
    val route = audio?.route ?: CallAudioState.ROUTE_EARPIECE
    val mask = audio?.supportedRouteMask ?: 0
    var menu by remember { mutableStateOf(false) }
    Box {
        val bt = mask and CallAudioState.ROUTE_BLUETOOTH != 0
        if (bt) Small(if (route == CallAudioState.ROUTE_BLUETOOTH) Icons.Filled.Bluetooth else Icons.AutoMirrored.Filled.VolumeUp, "Audio", route != CallAudioState.ROUTE_EARPIECE) { menu = true }
        else Small(Icons.AutoMirrored.Filled.VolumeUp, "Speaker", route == CallAudioState.ROUTE_SPEAKER) {
            Ongoing.route(if (route == CallAudioState.ROUTE_SPEAKER) CallAudioState.ROUTE_WIRED_OR_EARPIECE else CallAudioState.ROUTE_SPEAKER)
        }
        DropdownMenu(menu, { menu = false }) {
            listOf(CallAudioState.ROUTE_BLUETOOTH to "Bluetooth or car", CallAudioState.ROUTE_WIRED_OR_EARPIECE to "Phone", CallAudioState.ROUTE_SPEAKER to "Speaker").forEach { (r, label) ->
                if (mask and r != 0) DropdownMenuItem({ Text(label) }, { Ongoing.route(r); menu = false }, trailingIcon = { if (route and r != 0) Icon(Icons.Filled.Check, "In use") })
            }
        }
    }
}

@Composable
private fun Tones(play: (Char) -> Unit) {
    val calls by Ongoing.calls.collectAsStateWithLifecycle()
    var beat by remember { mutableIntStateOf(0) }
    LaunchedEffect(beat) { if (beat > 0) { delay(160); calls.firstOrNull()?.call?.stopDtmfTone() } }
    Column {
        listOf("123", "456", "789", "*0#").forEach { keys ->
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly) {
                keys.forEach { k ->
                    Box(Modifier.padding(5.dp).size(68.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHighest).clickable { play(k); beat++ }, Alignment.Center) { Text("$k", fontSize = 26.sp) }
                }
            }
        }
    }
}

@Composable
private fun Big(icon: ImageVector, label: String, color: Color, caption: Boolean = true, click: () -> Unit) = Column(horizontalAlignment = Alignment.CenterHorizontally) {
    FilledIconButton(click, Modifier.size(80.dp), colors = IconButtonDefaults.filledIconButtonColors(color, Color.White)) { Icon(icon, label, Modifier.size(36.dp)) }
    if (caption) Text(label, Modifier.padding(top = 10.dp))
}

@Composable
private fun Small(icon: ImageVector, label: String, on: Boolean, click: () -> Unit) = Column(Modifier.width(92.dp), horizontalAlignment = Alignment.CenterHorizontally) {
    FilledIconButton(click, Modifier.size(64.dp), colors = IconButtonDefaults.filledIconButtonColors(
        if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest, if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface)) {
        Icon(icon, label, Modifier.size(28.dp))
    }
    Text(label, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
}
