package com.ssingaram.wadialer.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.ContactsContract
import android.provider.Settings
import android.text.format.DateUtils
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ssingaram.wadialer.*
import com.ssingaram.wadialer.R
import com.ssingaram.wadialer.phone.InCallActivity
import com.ssingaram.wadialer.phone.Ongoing
import com.ssingaram.wadialer.phone.Phone
import androidx.core.app.NotificationManagerCompat

private val Light = lightColorScheme(
    primary = Color(0xFF2747A0), onPrimary = Color.White, primaryContainer = Color(0xFFDCE4FA), onPrimaryContainer = Color(0xFF14265C),
    secondaryContainer = Color(0xFFDCE4FA), onSecondaryContainer = Color(0xFF14265C),
    tertiary = Color(0xFF0B7A4B), onTertiary = Color.White, tertiaryContainer = Color(0xFFCDEFDD), onTertiaryContainer = Color(0xFF063D26),
    background = Color(0xFFF4F6F9), onBackground = Color(0xFF161B28), surface = Color(0xFFF4F6F9), onSurface = Color(0xFF161B28),
    surfaceVariant = Color(0xFFE4E8F0), onSurfaceVariant = Color(0xFF4C556A), surfaceContainer = Color(0xFFE9EDF4), surfaceContainerHighest = Color(0xFFE1E6EF),
)
internal val Dark = darkColorScheme(
    primary = Color(0xFFA9BEFA), onPrimary = Color(0xFF10204F), primaryContainer = Color(0xFF263B78), onPrimaryContainer = Color(0xFFDCE4FA),
    secondaryContainer = Color(0xFF263B78), onSecondaryContainer = Color(0xFFDCE4FA),
    tertiary = Color(0xFF6FD6A4), onTertiary = Color(0xFF05341F), tertiaryContainer = Color(0xFF0E5435), onTertiaryContainer = Color(0xFFCDEFDD),
    background = Color(0xFF10141F), onBackground = Color(0xFFE8EBF3), surface = Color(0xFF10141F), onSurface = Color(0xFFE8EBF3),
    surfaceVariant = Color(0xFF252C3D), onSurfaceVariant = Color(0xFFB0B9CD), surfaceContainer = Color(0xFF1A2030), surfaceContainerHighest = Color(0xFF252C3D),
)

class MainActivity : ComponentActivity() {
    private val dialled = mutableStateOf<String?>(null)
    private val history = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) read(intent)
        setContent { MaterialTheme(if (isSystemInDarkTheme()) Dark else Light) { Main(dialled, history) } }
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); read(intent) }
    private fun read(i: Intent?) {
        if (i?.action == Intent.ACTION_DIAL) dialled.value = i.data?.schemeSpecificPart.orEmpty()
        if (i?.action == Intent.ACTION_VIEW) history.value = true
    }
}

private fun report(c: Context, o: Calls.Outcome, name: String) {
    if (o != Calls.Outcome.STARTED) Toast.makeText(c, Calls.message(o, name), Toast.LENGTH_LONG).show()
}

@Composable
private fun Main(dialled: MutableState<String?>, history: MutableState<Boolean>) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var number by rememberSaveable { mutableStateOf("") }
    val book by Book.state.collectAsStateWithLifecycle()
    LaunchedEffect(dialled.value) { dialled.value?.let { number = it; tab = 1; dialled.value = null } }
    LaunchedEffect(history.value) { if (history.value) { tab = 2; history.value = false } }
    LaunchedEffect(tab) { if (tab == 2) Book.markMissedSeen() }
    val ongoing by Ongoing.calls.collectAsStateWithLifecycle()
    val here = LocalContext.current
    LifecycleResumeEffect(Unit) { Book.refresh(); onPauseOrDispose {} }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { Book.refresh() }
    val request = { ask.launch(listOfNotNull(Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE, Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_CALL_LOG,
        Manifest.permission.POST_NOTIFICATIONS.takeIf { Build.VERSION.SDK_INT >= 33 }).toTypedArray()) }

    Scaffold(topBar = {
        ongoing.firstOrNull()?.let { o ->
            Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.tertiary).clickable { here.startActivity(InCallActivity.open(here)) }.statusBarsPadding().padding(20.dp, 12.dp)) {
                Text("Return to call: ${o.name}", color = MaterialTheme.colorScheme.onTertiary, fontWeight = FontWeight.SemiBold)
            }
        }
    }, bottomBar = {
        NavigationBar {
            listOf("Contacts" to Icons.Filled.People, "Keypad" to Icons.Filled.Dialpad, "Recent" to Icons.Filled.History, "Setup" to Icons.Filled.DirectionsCar)
                .forEachIndexed { i, (label, icon) ->
                    NavigationBarItem(selected = tab == i, onClick = { tab = i }, icon = { Icon(icon, null) }, label = { Text(label) })
                }
        }
    }) { pad ->
        Box(Modifier.padding(pad).consumeWindowInsets(pad).fillMaxSize()) {
            when (tab) {
                0 -> if (book.loaded && !book.allowed) Welcome(request) else Contacts(book)
                1 -> Keypad(number) { number = it }
                2 -> Recents()
                else -> Setup(book, request)
            }
        }
    }
}

@Composable
private fun Welcome(request: () -> Unit) = Column(Modifier.fillMaxSize().padding(28.dp), Arrangement.Center) {
    Text("See who you can call on WhatsApp", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
    Spacer(Modifier.height(12.dp))
    Text("WA Dialer reads your contacts to find the ones on WhatsApp. They stay on this phone; the app has no internet access.", color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.height(24.dp))
    Button(request) { Text("Allow contacts and calls") }
}

@Composable
private fun Contacts(book: BookState) {
    var query by rememberSaveable { mutableStateOf("") }
    var waOnly by rememberSaveable { mutableStateOf(false) }
    val people = remember(book, query, waOnly) { Book.search(query).filter { !waOnly || it.onWhatsApp } }
    val favs = remember(people, query) { if (query.isBlank()) people.filter { it.starred } else emptyList() }
    Column {
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(16.dp, 12.dp, 16.dp, 4.dp), placeholder = { Text("Name or number") },
            leadingIcon = { Icon(Icons.Filled.Search, null) }, singleLine = true, shape = RoundedCornerShape(28.dp),
            trailingIcon = { if (query.isNotEmpty()) IconButton({ query = "" }) { Icon(Icons.Filled.Close, "Clear") } })
        FilterChip(waOnly, { waOnly = !waOnly }, { Text("On WhatsApp (${book.people.count { it.onWhatsApp }})") }, Modifier.padding(horizontal = 16.dp))
        if (!book.loaded) LinearProgressIndicator(Modifier.fillMaxWidth())
        LazyColumn(Modifier.fillMaxSize()) {
            if (favs.isNotEmpty()) {
                item { Heading("Favourites") }
                items(favs, { "f${it.id}" }) { PersonRow(it) }
                item { Heading("All contacts") }
            }
            items(people, { it.id }) { PersonRow(it) }
            if (book.loaded && people.isEmpty()) item { Text("No matching contacts", Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

@Composable
private fun Heading(t: String) =
    Text(t, Modifier.padding(20.dp, 16.dp, 20.dp, 4.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)

@Composable
private fun PersonRow(p: Person) {
    var open by rememberSaveable(p.id) { mutableStateOf(false) }
    val one = p.lines.singleOrNull()
    Column(Modifier.clickable(enabled = one == null) { open = !open }.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer), Alignment.Center) {
                Text(p.name.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "#", color = MaterialTheme.colorScheme.onPrimaryContainer, fontWeight = FontWeight.SemiBold)
            }
            Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                Text(p.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                Text(one?.number ?: "${p.lines.size} numbers", maxLines = 1, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (one != null) CallButtons(p.name, one)
            else Icon(if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, if (open) "Hide numbers" else "Show numbers")
        }
        if (open && one == null) p.lines.forEach { l ->
            Row(Modifier.padding(start = 58.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(l.number.ifBlank { "Number hidden" })
                    Text(l.label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                CallButtons(p.name, l)
            }
        }
    }
}

@Composable
private fun CallButtons(name: String, l: Line) {
    val c = LocalContext.current
    if (l.number.isNotBlank()) MessageButton(name, l) { open -> IconButton(open) { Icon(Icons.AutoMirrored.Filled.Message, "Message $name", tint = MaterialTheme.colorScheme.primary) } }
    if (l.wa != null) FilledIconButton({ report(c, Calls.whatsApp(c, name, l), name) },
        colors = IconButtonDefaults.filledIconButtonColors(MaterialTheme.colorScheme.tertiary, MaterialTheme.colorScheme.onTertiary)) {
        Icon(painterResource(R.drawable.ic_net_call), "WhatsApp call to $name")
    }
    if (l.number.isNotBlank()) FilledTonalIconButton({ report(c, Calls.sim(c, name, l.number), name) }) {
        Icon(Icons.Filled.Call, "Phone call to $name")
    }
}

/** A button that opens the message sheet for one number. */
@Composable
private fun MessageButton(name: String, l: Line, button: @Composable (() -> Unit) -> Unit) {
    var writing by remember { mutableStateOf(false) }
    button { writing = true }
    if (writing) Compose(name, l) { writing = false }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Compose(name: String, l: Line, close: () -> Unit) {
    val c = LocalContext.current
    var text by rememberSaveable { mutableStateOf("") }
    ModalBottomSheet(close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = MaterialTheme.colorScheme.surface) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 20.dp).imePadding(), Arrangement.spacedBy(10.dp)) {
            Text("Message $name", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), placeholder = { Text("Type a message") }, minLines = 3, maxLines = 6)
            listOf("I'm on my way", "I'll call you back soon", "Please call me when you're free").forEach { t -> SuggestionChip({ text = t }, { Text(t) }) }
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
                Button({ val o = Messages.whatsApp(c, l.number, text); report(c, o, name); if (o == Calls.Outcome.STARTED) close() }, Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(MaterialTheme.colorScheme.tertiary, MaterialTheme.colorScheme.onTertiary)) { Text("WhatsApp") }
                FilledTonalButton({ if (Messages.sms(c, l.number, text)) close() else Toast.makeText(c, "No SMS app found", Toast.LENGTH_LONG).show() }, Modifier.weight(1f)) { Text("SMS") }
            }
            Text("The chat opens with your message typed in. Tap Send there.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Keypad(number: String, set: (String) -> Unit) {
    val c = LocalContext.current
    val book by Book.state.collectAsStateWithLifecycle()
    val hit = remember(number, book) { Book.find(number) }
    val enough = Numbers.digits(number).length >= 7
    val name = hit?.first?.name ?: number
    val line = hit?.second ?: Line(number, "", null)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 28.dp), Arrangement.Bottom, Alignment.CenterHorizontally) {
        Text(number, Modifier.padding(top = 24.dp).semantics { contentDescription = "Number $number" }, fontSize = if (number.length > 14) 26.sp else 36.sp, maxLines = 1)
        Column(Modifier.heightIn(min = 76.dp).padding(vertical = 6.dp), Arrangement.Center, Alignment.CenterHorizontally) {
            when {
                line.wa != null -> {
                    Text(name, fontWeight = FontWeight.SemiBold)
                    Text("On WhatsApp", color = MaterialTheme.colorScheme.tertiary)
                }
                hit != null -> {
                    Text(name, fontWeight = FontWeight.SemiBold)
                    Text("Not found on WhatsApp", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                enough -> {
                    Text("Not saved. The green button opens its WhatsApp chat.", textAlign = androidx.compose.ui.text.style.TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton({
                        runCatching {
                            c.startActivity(Intent(Intent.ACTION_INSERT, ContactsContract.Contacts.CONTENT_URI).putExtra(ContactsContract.Intents.Insert.PHONE, number))
                        }
                    }) { Text("Save contact") }
                }
            }
            if (enough) MessageButton(name, Line(number, "", null)) { open -> TextButton(open) { Text("Message") } }
        }
        listOf("123", "456", "789", "*0#").forEach { keys ->
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly) {
                keys.forEach { k ->
                    Box(Modifier.padding(5.dp).size(74.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHighest)
                        .combinedClickable(onLongClick = when (k) { '0' -> ({ set("$number+") }); '1' -> ({ report(c, Calls.voicemail(c), "voicemail") }); else -> null },
                            onLongClickLabel = when (k) { '0' -> "Plus"; '1' -> "Voicemail"; else -> null }) {
                            val typed = number + k
                            // Phone service codes such as *#*#4636#*#* run as soon as they are complete.
                            if (typed.startsWith("*#*#") && typed.endsWith("#*#*") && typed.length > 8) {
                                runCatching { c.getSystemService(android.telephony.TelephonyManager::class.java).sendDialerSpecialCode(typed.drop(4).dropLast(4)) }
                                set("")
                            } else set(typed)
                        }, Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("$k", fontSize = 28.sp)
                            if (k == '0') Text("+", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 16.dp), Arrangement.SpaceEvenly, Alignment.CenterVertically) {
            Round(Icons.Filled.Call, "Phone call", number.isNotEmpty(), MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.onPrimary) {
                report(c, Calls.sim(c, name, number), name)
            }
            // WhatsApp only takes direct calls for saved contacts; for other numbers its chat opens, with the call button at the top.
            FilledIconButton({ report(c, if (line.wa != null) Calls.whatsApp(c, name, line) else Messages.whatsApp(c, number), name) }, Modifier.size(66.dp), enabled = line.wa != null || (enough && hit == null),
                colors = IconButtonDefaults.filledIconButtonColors(MaterialTheme.colorScheme.tertiary, MaterialTheme.colorScheme.onTertiary)) {
                Icon(painterResource(R.drawable.ic_net_call), if (line.wa != null) "WhatsApp call" else "Open WhatsApp chat", Modifier.size(30.dp))
            }
            Box(Modifier.size(66.dp).clip(CircleShape).combinedClickable(enabled = number.isNotEmpty(), onLongClickLabel = "Clear", onLongClick = { set("") }) { set(number.dropLast(1)) }, Alignment.Center) {
                Icon(Icons.AutoMirrored.Filled.Backspace, "Delete")
            }
        }
    }
}

@Composable
private fun Round(icon: ImageVector, label: String, enabled: Boolean, bg: Color, fg: Color, click: () -> Unit) =
    FilledIconButton(click, Modifier.size(66.dp), enabled, colors = IconButtonDefaults.filledIconButtonColors(bg, fg)) { Icon(icon, label, Modifier.size(30.dp)) }

@Composable
private fun Recents() {
    val recents by Book.recents.collectAsStateWithLifecycle()
    val book by Book.state.collectAsStateWithLifecycle()
    var missedOnly by rememberSaveable { mutableStateOf(false) }
    var asking by remember { mutableStateOf(false) }
    // Repeated calls with the same number collapse into one row with a count.
    val rows = remember(recents, missedOnly) {
        val out = mutableListOf<Pair<Recent, Int>>()
        recents.filter { !missedOnly || it.missed }.forEach { r ->
            val last = out.lastOrNull()
            if (last != null && last.first.kind == r.kind && last.first.whatsApp == r.whatsApp && (last.first.number == r.number && last.first.name == r.name)) out[out.size - 1] = last.first to last.second + 1
            else out += r to 1
        }
        out
    }
    if (recents.isEmpty()) return Box(Modifier.fillMaxSize().padding(32.dp), Alignment.Center) {
        Text("No calls yet", color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (asking) AlertDialog({ asking = false }, title = { Text("Clear call history?") }, text = { Text("This removes every call from this phone's history. It can't be undone.") },
        confirmButton = { TextButton({ Book.clearRecents(); asking = false }) { Text("Clear") } }, dismissButton = { TextButton({ asking = false }) { Text("Keep") } })
    LazyColumn(Modifier.fillMaxSize()) {
        item { FilterChip(missedOnly, { missedOnly = !missedOnly }, { Text("Missed") }, Modifier.padding(16.dp, 8.dp)) }
        items(rows) { (r, n) ->
            val hit = remember(r, book) { Book.find(r.number) }
            val name = hit?.first?.name ?: r.name
            val line = hit?.second ?: remember(r, book) { book.people.firstOrNull { it.name == r.name }?.lines?.firstOrNull { it.number == r.number } } ?: Line(r.number, "", null)
            val kind = when (r.kind) {
                android.provider.CallLog.Calls.INCOMING_TYPE -> "Incoming"
                android.provider.CallLog.Calls.MISSED_TYPE -> "Missed"
                android.provider.CallLog.Calls.REJECTED_TYPE -> "Declined"
                android.provider.CallLog.Calls.BLOCKED_TYPE -> "Blocked"
                android.provider.CallLog.Calls.VOICEMAIL_TYPE -> "Voicemail"
                else -> if (r.whatsApp) "WhatsApp" else "Outgoing"
            }
            Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(when {
                    r.missed -> Icons.AutoMirrored.Filled.CallMissed
                    r.kind == android.provider.CallLog.Calls.INCOMING_TYPE -> Icons.AutoMirrored.Filled.CallReceived
                    r.kind == android.provider.CallLog.Calls.OUTGOING_TYPE -> Icons.AutoMirrored.Filled.CallMade
                    else -> Icons.Filled.Call
                }, null, tint = if (r.missed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                    Text(if (n > 1) "$name ($n)" else name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge,
                        color = if (r.missed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                    Text("$kind · ${DateUtils.getRelativeTimeSpanString(r.time)}" + if (r.seconds > 0) " · ${DateUtils.formatElapsedTime(r.seconds)}" else "",
                        maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                CallButtons(name, line)
            }
        }
        item { TextButton({ asking = true }, Modifier.padding(8.dp)) { Text("Clear call history") } }
    }
}

@Composable
private fun Setup(book: BookState, request: () -> Unit) {
    val c = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) { tick++; onPauseOrDispose {} }
    val prefer by Book.preferWhatsApp.collectAsStateWithLifecycle()
    val onTop = remember(tick) { Settings.canDrawOverlays(c) }
    val calls = remember(tick, book) { c.checkSelfPermission(Manifest.permission.CALL_PHONE) == android.content.pm.PackageManager.PERMISSION_GRANTED }
    val wa = remember(tick) { Calls.installed(c, Book.WA) || Calls.installed(c, Book.WA_BUSINESS) }
    val count = book.people.count { it.onWhatsApp }
    val self = Uri.fromParts("package", c.packageName, null)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), Arrangement.spacedBy(14.dp)) {
        Text("Setup", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Use WhatsApp first", style = MaterialTheme.typography.titleMedium)
                Text("In the car, one tap calls on WhatsApp when the contact has it, and by phone when not.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(prefer, { Book.setPreferWhatsApp(it) })
        }
        HorizontalDivider()
        PhoneAppSetup(tick) { tick++ }
        HorizontalDivider()
        Check(book.allowed && calls, "Contacts and phone calls", if (book.allowed && calls) "Allowed" else "Needed to find contacts and place calls", "Allow", request)
        Check(wa && count > 0, "WhatsApp contacts", when {
            !wa -> "WhatsApp isn't installed on this phone"
            count > 0 -> "$count of ${book.people.size} contacts are on WhatsApp"
            else -> "None found yet. Open WhatsApp, start a new chat and choose Refresh. WhatsApp also needs its Contacts permission."
        }, null) {}
        Check(onTop, "Appear on top", if (onTop) "Allowed. The car screen can start WhatsApp calls." else
            "Needed so a tap on the car screen can open the WhatsApp call. If the switch is greyed out, open App info, tap ⋮, then Allow restricted settings.", "Open") {
            runCatching { c.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, self)) }
        }
        if (!onTop) TextButton({ runCatching { c.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, self)) } }) { Text("Open App info") }
        if (Build.MANUFACTURER.lowercase() in listOf("oppo", "oneplus", "realme")) Column {
            Text("Background use on this phone", style = MaterialTheme.typography.titleMedium)
            Text("In App info, open Battery usage and turn on Allow background activity and Allow auto launch. Without them this phone may stop calls started from the car.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton({ runCatching { c.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, self)) } }) { Text("Open App info") }
        }
        HorizontalDivider()
        Text("Show it in Android Auto", style = MaterialTheme.typography.titleMedium)
        listOf(
            "On the phone, open Settings and search for Android Auto.",
            "Scroll to Version and tap it until developer mode turns on.",
            "Tap ⋮, then Developer settings, and turn on Unknown sources.",
            "Go back to Customise launcher and tick WA Dialer.",
            "Unplug and reconnect the phone to the car. WA Dialer sits with the music apps.",
        ).forEachIndexed { i, s -> Row { Text("${i + 1}", Modifier.width(24.dp), fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary); Text(s) } }
        Text("WhatsApp calls start on the phone, so it must be unlocked. Extend Unlock with your car's Bluetooth keeps it unlocked while you drive.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (remember { HelperService.included(c) }) {
            val on = remember(tick) { HelperService.enabled(c) }
            var explain by remember { mutableStateOf(false) }
            Check(on, "Answer \"Start voice call?\" for me", if (on) "On. WA Dialer presses Voice call in WhatsApp after you ask for a call." else
                "WhatsApp asks before each call. This presses Voice call for you.", "Set up") { explain = true }
            if (on) TextButton({ runCatching { c.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) } }) { Text("Turn off in Accessibility") }
            if (explain) AlertDialog({ explain = false }, title = { Text("Turn on the call helper?") },
                text = { Text(c.getString(R.string.helper_about) + "\n\nIn Accessibility, find WA Dialer call helper under installed or downloaded apps and turn it on. Android will warn that it can read the screen and press buttons. If the switch is greyed out, open App info, tap ⋮, then Allow restricted settings.") },
                confirmButton = { TextButton({ explain = false; runCatching { c.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) } }) { Text("Open Accessibility") } },
                dismissButton = { TextButton({ explain = false }) { Text("Not now") } })
        }
        val waVersion = remember(tick) { Messages.whatsAppApp(c)?.let { runCatching { c.packageManager.getPackageInfo(it, 0).versionName }.getOrNull() } }
        val lastTry = remember(tick) { WaLink.last(c) }
        if (waVersion != null || lastTry != null) Text(listOfNotNull(waVersion?.let { "WhatsApp $it" }, lastTry?.let { "Last WhatsApp call: $it" + if (WaLink.route > 0) " (route ${WaLink.route})" else "" }).joinToString("\n"),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("WA Dialer ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Everything that concerns being the phone's default calling app. */
@Composable
private fun PhoneAppSetup(tick: Int, changed: () -> Unit) {
    val c = LocalContext.current
    val self = Uri.fromParts("package", c.packageName, null)
    val isDefault = remember(tick) { Phone.isDefault(c) }
    val notes = remember(tick) { NotificationManagerCompat.from(c).areNotificationsEnabled() }
    val full = remember(tick) { Phone.canFillScreen(c) }
    val role = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { changed(); Book.refresh() }
    val note = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        // Android stops asking after a refusal, so go to the switch itself.
        if (!ok) runCatching { c.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, c.packageName)) }
        changed()
    }
    Check(isDefault, "Default phone app", if (isDefault) "WA Dialer rings, answers and shows your phone calls." else
        "Makes WA Dialer ring and answer phone calls in place of the phone's own app. If it isn't offered, open App info, tap ⋮, then Allow restricted settings.", "Set") {
        runCatching { role.launch(c.getSystemService(android.app.role.RoleManager::class.java).createRequestRoleIntent(android.app.role.RoleManager.ROLE_DIALER)) }
    }
    Check(notes, "Notifications", if (notes) "Allowed" else "Needed to show incoming calls while you use the phone", "Allow") {
        if (Build.VERSION.SDK_INT >= 33) note.launch(Manifest.permission.POST_NOTIFICATIONS)
        else runCatching { c.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, c.packageName)) }
    }
    if (!full && Build.VERSION.SDK_INT >= 34) Check(false, "Full-screen incoming calls", "Needed to show who is calling while the phone is locked", "Open") {
        runCatching { c.startActivity(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, self)) }
    }
    val sims = remember(tick) { Sims.all(c) }
    if (sims.size > 1) {
        var pick by remember(tick) { mutableStateOf(Sims.chosen(c)) }
        Text("SIM for phone calls", style = MaterialTheme.typography.titleMedium)
        (listOf(null) + sims).forEach { s ->
            Row(Modifier.fillMaxWidth().clickable { Sims.choose(c, s?.first); pick = s?.first }, verticalAlignment = Alignment.CenterVertically) {
                RadioButton(pick == s?.first, { Sims.choose(c, s?.first); pick = s?.first })
                Text(s?.second ?: "Use the phone's setting")
            }
        }
        Text("From the car, WA Dialer uses the first SIM if the phone would have asked.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (isDefault) Row {
        TextButton({ runCatching { c.startActivity(c.getSystemService(android.telecom.TelecomManager::class.java).createManageBlockedNumbersIntent()) } }) { Text("Blocked numbers") }
        TextButton({ runCatching { c.startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)) } }) { Text("Change phone app") }
    }
}

@Composable
private fun Check(ok: Boolean, title: String, detail: String, action: String?, click: () -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) {
    Icon(if (ok) Icons.Filled.CheckCircle else Icons.Filled.ErrorOutline, if (ok) "Done" else "To do",
        tint = if (ok) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.error)
    Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(detail, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (!ok && action != null) FilledTonalButton(click) { Text(action) }
}
