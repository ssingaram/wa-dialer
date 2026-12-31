package com.ssingaram.wadialer.car

import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Bundle
import android.support.v4.media.MediaBrowserCompat.MediaItem
import android.support.v4.media.MediaDescriptionCompat
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.media.MediaBrowserServiceCompat
import com.ssingaram.wadialer.Book
import com.ssingaram.wadialer.BookState
import com.ssingaram.wadialer.Calls
import com.ssingaram.wadialer.CarLaunch
import com.ssingaram.wadialer.Line
import com.ssingaram.wadialer.Person
import com.ssingaram.wadialer.R
import com.ssingaram.wadialer.WaLink
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Offers the call lists to Android Auto as a media app's browse lists, the only form it accepts from
 * apps installed outside the Play Store. "Playing" a row places the call. No sound is ever played.
 */
class DialerBrowserService : MediaBrowserServiceCompat() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var session: MediaSessionCompat
    private val opened = mutableSetOf<String>()

    override fun onCreate() {
        super.onCreate()
        session = MediaSessionCompat(this, "WA Dialer")
        session.setCallback(object : MediaSessionCompat.Callback() {
            override fun onPlayFromMediaId(mediaId: String, extras: Bundle?) = place(mediaId)
            // Cars press play by themselves on connecting. That must never ring anyone.
            override fun onPlay() = show(PlaybackStateCompat.STATE_PAUSED)
            override fun onPause() = show(PlaybackStateCompat.STATE_PAUSED)
        })
        title("WA Dialer", "Choose who to call")
        show(PlaybackStateCompat.STATE_NONE)
        session.isActive = true
        sessionToken = session.sessionToken
        scope.launch {
            merge(Book.state.drop(1), Book.recents.drop(1), Book.preferWhatsApp.drop(1)).collect { opened.toList().forEach { notifyChildrenChanged(it) } }
        }
    }

    override fun onDestroy() { scope.cancel(); session.release(); super.onDestroy() }

    /** Contacts go only to system apps and Google's own car hosts, checked by signature. */
    private fun trusted(pkg: String): Boolean {
        if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0 || pkg == packageName) return true
        val flags = runCatching { packageManager.getApplicationInfo(pkg, 0).flags }.getOrDefault(0)
        if (flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0) return true
        return resources.getStringArray(androidx.car.app.R.array.hosts_allowlist_sample).any { entry ->
            val (hash, host) = entry.split(",").map { it.trim() }.let { it[0] to it.getOrElse(1) { "" } }
            host == pkg && runCatching {
                packageManager.hasSigningCertificate(pkg, hash.replace(":", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray(), PackageManager.CERT_INPUT_SHA256)
            }.getOrDefault(false)
        }
    }

    override fun onGetRoot(clientPackageName: String, clientUid: Int, rootHints: Bundle?): BrowserRoot? {
        if (!trusted(clientPackageName)) return null
        return BrowserRoot(ROOT, Bundle().apply {
            putBoolean("android.media.browse.CONTENT_STYLE_SUPPORTED", true)
            putInt("android.media.browse.CONTENT_STYLE_BROWSABLE_HINT", 1) // lists, not picture grids
            putInt("android.media.browse.CONTENT_STYLE_PLAYABLE_HINT", 1)
            putBoolean("android.media.browse.SEARCH_SUPPORTED", true)
        })
    }

    override fun onLoadChildren(parentId: String, result: Result<MutableList<MediaItem>>) {
        opened += parentId
        result.detach()
        scope.launch { result.sendResult(children(parentId, Book.state.first { it.loaded }).toMutableList()) }
    }

    override fun onSearch(query: String, extras: Bundle?, result: Result<MutableList<MediaItem>>) {
        result.detach()
        scope.launch {
            Book.state.first { it.loaded }
            result.sendResult(if (query.isBlank()) mutableListOf() else Book.search(query).take(50).map(::person).toMutableList())
        }
    }

    private fun letter(p: Person) = p.name.trim().firstOrNull()?.uppercaseChar()?.takeIf { it.isLetter() }?.toString() ?: "#"

    private fun children(id: String, s: BookState): List<MediaItem> = when {
        id == ROOT -> listOf(
            folder("fav", "Favourites", null, R.drawable.ic_star),
            folder("recent", "Recent", null, R.drawable.ic_history),
            folder("all", "Contacts", null, R.drawable.ic_person),
        )
        !s.allowed -> listOf(item("help", "Allow contacts first", "Open WA Dialer on your phone", R.drawable.ic_person, MediaItem.FLAG_PLAYABLE))
        id == "fav" -> s.people.filter { it.starred }.map { p ->
            call(p.name, p.lines.firstOrNull { it.wa != null && Book.preferWhatsApp.value } ?: p.lines.first())
        }.ifEmpty { listOf(item("help", "No favourites yet", "Star a contact on your phone", R.drawable.ic_star, MediaItem.FLAG_PLAYABLE)) }
        id == "recent" -> Book.recents.value.filter { it.number.isNotBlank() || it.whatsApp }.distinctBy { it.number.ifBlank { it.name } }.take(40).map { r ->
            // Look the number up again: it may have joined WhatsApp since.
            val line = Book.find(r.number)?.second ?: s.people.firstOrNull { it.name == r.name }?.lines?.firstOrNull { it.number == r.number }
            call(Book.nameFor(r), line ?: Line(r.number, "", null))
        }.ifEmpty { listOf(item("help", "No recent calls yet", "Calls from WA Dialer show here", R.drawable.ic_history, MediaItem.FLAG_PLAYABLE)) }
        id == "all" -> s.people.groupBy(::letter).toSortedMap().map { (l, p) -> folder("letter/$l", l, "${p.size} " + if (p.size == 1) "contact" else "contacts", R.drawable.ic_person) }
        id.startsWith("letter/") -> s.people.filter { letter(it) == id.removePrefix("letter/") }.map(::person)
        id.startsWith("person/") -> s.people.firstOrNull { it.id == id.removePrefix("person/").toLongOrNull() }?.let { p ->
            p.lines.flatMap { l -> listOfNotNull((l to true).takeIf { l.wa != null }, (l to false).takeIf { l.number.isNotBlank() }) }
                .sortedBy { it.second != Book.preferWhatsApp.value }
                .map { (l, wa) ->
                    val detail = listOf(l.label, l.number).filter { it.isNotBlank() && it != "WhatsApp" }.joinToString(" · ")
                    item(callId(p.name, l, wa), if (wa) "WhatsApp call" else "Phone call", detail, if (wa) R.drawable.ic_net_call_green else R.drawable.ic_call, MediaItem.FLAG_PLAYABLE)
                }
        }.orEmpty()
        else -> emptyList()
    }

    /** Dials at once if there is only one way to reach the person; otherwise opens the choices. */
    private fun person(p: Person): MediaItem {
        val only = p.lines.singleOrNull()
        if (only != null && only.wa == null) return call(p.name, only)
        return folder("person/${p.id}", p.name, if (p.onWhatsApp) "On WhatsApp" else "${p.lines.size} numbers", if (p.onWhatsApp) R.drawable.ic_net_call_green else R.drawable.ic_call)
    }

    private fun call(name: String, l: Line): MediaItem {
        val wa = l.wa != null && (Book.preferWhatsApp.value || l.number.isBlank())
        val detail = (if (wa) "WhatsApp" else "Phone call") + if (l.label.isBlank() || l.label == "WhatsApp") "" else " · ${l.label}"
        return item(callId(name, l, wa), name, detail, if (wa) R.drawable.ic_net_call_green else R.drawable.ic_call, MediaItem.FLAG_PLAYABLE)
    }

    private fun callId(name: String, l: Line, wa: Boolean) = JSONObject().put("n", name).put("p", l.number).put("w", wa).toString()
    private fun folder(id: String, t: String, s: String?, icon: Int) = item(id, t, s, icon, MediaItem.FLAG_BROWSABLE)
    private fun item(id: String, t: String, s: String?, icon: Int, flag: Int) = MediaItem(
        MediaDescriptionCompat.Builder().setMediaId(id).setTitle(t).setSubtitle(s)
            .setIconUri(Uri.parse("android.resource://$packageName/drawable/${resources.getResourceEntryName(icon)}")).build(), flag)

    private fun place(id: String) {
        val o = runCatching { JSONObject(id) }.getOrNull() ?: return show(PlaybackStateCompat.STATE_PAUSED)
        val name = o.getString("n"); val number = o.getString("p"); val wa = o.getBoolean("w")
        scope.launch {
            // Contacts may still be loading if the car has only just started the app.
            val people = Book.state.first { it.loaded }.people
            val line = people.filter { it.name == name }.flatMap { it.lines }.firstOrNull { it.number == number } ?: Book.find(number)?.second ?: Line(number, "", null)
            title(name, if (wa) "WhatsApp call" else "Phone call")
            val out = if (wa) Calls.whatsApp(this@DialerBrowserService, name, line, true) else Calls.sim(this@DialerBrowserService, name, number, true)
            when (out) {
                Calls.Outcome.STARTED -> { show(PlaybackStateCompat.STATE_PAUSED); if (wa) follow(name) }
                Calls.Outcome.UNLOCK_PHONE -> { title(name, Calls.message(out, name)); show(PlaybackStateCompat.STATE_PAUSED); follow(name) }
                else -> show(PlaybackStateCompat.STATE_ERROR, Calls.message(out, name))
            }
        }
    }

    /** Reports on the car screen what WhatsApp actually did. */
    private suspend fun follow(name: String) {
        // A locked phone needs time for the PIN or fingerprint.
        val patience = if (CarLaunch.locked(this)) 50_000L else 7_000L
        val first = withTimeoutOrNull(patience) { WaLink.step.first { it != WaLink.Step.ASKED } }
        if (first == null || first == WaLink.Step.BLOCKED) {
            show(PlaybackStateCompat.STATE_ERROR, "Tap the green WA Dialer banner on your phone to call $name")
            // The tap may still come; then say what happened.
            if (withTimeoutOrNull(45_000) { WaLink.step.first { it == WaLink.Step.CALLING } } == null) return
            show(PlaybackStateCompat.STATE_PAUSED)
        }
        when (withTimeoutOrNull(patience) { WaLink.step.first { it != WaLink.Step.ASKED && it != WaLink.Step.OPENED } }) {
            WaLink.Step.CALLING -> title(name, "Calling on WhatsApp")
            WaLink.Step.CHAT, WaLink.Step.REFUSED -> show(PlaybackStateCompat.STATE_ERROR, "WhatsApp didn't start the call. Its chat is open on your phone.")
            else -> title(name, "WhatsApp is open on your phone")
        }
    }

    private fun title(t: String, s: String) = session.setMetadata(MediaMetadataCompat.Builder()
        .putString(MediaMetadataCompat.METADATA_KEY_TITLE, t).putString(MediaMetadataCompat.METADATA_KEY_ARTIST, s)
        .putLong(MediaMetadataCompat.METADATA_KEY_DURATION, -1) // no length, so no 0:00 progress bar
        .putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, art).build())

    /** Fills the picture box of the music layout. */
    private val art by lazy {
        val b = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(b)
        canvas.drawColor(0xFF1D2B4F.toInt())
        getDrawable(R.drawable.ic_net_call_green)?.run { setBounds(128, 128, 384, 384); draw(canvas) }
        b
    }

    private fun show(state: Int, error: String? = null) {
        val b = PlaybackStateCompat.Builder().setActions(PlaybackStateCompat.ACTION_PLAY_FROM_MEDIA_ID).setState(state, 0, 0f)
        if (error != null) b.setErrorMessage(PlaybackStateCompat.ERROR_CODE_APP_ERROR, error)
        session.setPlaybackState(b.build())
    }

    private companion object { const val ROOT = "root" }
}
