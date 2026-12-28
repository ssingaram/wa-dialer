package com.ssingaram.wadialer

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.Data
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** WhatsApp's own "voice call" entry on a contact. It exists only if that number is on WhatsApp. */
data class WaEntry(val id: Long, val mime: String, val app: String)
data class Line(val number: String, val label: String, val wa: WaEntry?)
data class Person(val id: Long, val name: String, val starred: Boolean, val lines: List<Line>) {
    val onWhatsApp get() = lines.any { it.wa != null }
}
data class Recent(val name: String, val number: String, val whatsApp: Boolean, val time: Long)
data class BookState(val loaded: Boolean = false, val allowed: Boolean = false, val people: List<Person> = emptyList())

object Book {
    const val WA = "com.whatsapp"
    const val WA_BUSINESS = "com.whatsapp.w4b"
    fun callMime(app: String) = "vnd.android.cursor.item/vnd.$app.voip.call"

    private val _state = MutableStateFlow(BookState())
    val state: StateFlow<BookState> = _state
    private val _recents = MutableStateFlow<List<Recent>>(emptyList())
    val recents: StateFlow<List<Recent>> = _recents
    private val _preferWa = MutableStateFlow(true)
    val preferWhatsApp: StateFlow<Boolean> = _preferWa

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var app: Context
    private var job: Job? = null
    private var watching = false
    private val prefs get() = app.getSharedPreferences("dialer", Context.MODE_PRIVATE)

    fun start(context: Context) {
        app = context.applicationContext
        _preferWa.value = prefs.getBoolean("preferWa", true)
        _recents.value = runCatching {
            val a = JSONArray(prefs.getString("recents", "[]"))
            List(a.length()) { i -> a.getJSONObject(i).run { Recent(getString("n"), getString("p"), getBoolean("w"), getLong("t")) } }
        }.getOrDefault(emptyList())
        refresh()
    }

    fun setPreferWhatsApp(on: Boolean) { _preferWa.value = on; prefs.edit().putBoolean("preferWa", on).apply() }

    @Synchronized fun refresh() {
        val allowed = app.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
        if (!allowed) { _state.value = BookState(loaded = true); return }
        if (!watching) {
            watching = true
            // WhatsApp adds its entries a little after a contact is saved, so keep watching.
            app.contentResolver.registerContentObserver(Data.CONTENT_URI, true, object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) = refresh()
            })
        }
        job?.cancel()
        job = scope.launch {
            if (_state.value.people.isNotEmpty()) delay(600)
            runCatching { load(app) }.onSuccess { _state.value = BookState(true, true, it) }
        }
    }

    fun load(c: Context): List<Person> {
        class Draft(val name: String, val starred: Boolean) {
            val phones = mutableListOf<Line>()
            val was = mutableListOf<Pair<String?, WaEntry>>()
        }
        val mimes = arrayOf(Phone.CONTENT_ITEM_TYPE, callMime(WA), callMime(WA_BUSINESS))
        val drafts = LinkedHashMap<Long, Draft>()
        c.contentResolver.query(
            Data.CONTENT_URI,
            arrayOf(Data._ID, Data.CONTACT_ID, Data.DISPLAY_NAME_PRIMARY, Data.STARRED, Data.MIMETYPE, Data.DATA1, Data.DATA2, Data.DATA3),
            "${Data.MIMETYPE} IN (?,?,?)", mimes, "${Data.DISPLAY_NAME_PRIMARY} COLLATE LOCALIZED, ${Data._ID}",
        )?.use { q ->
            while (q.moveToNext()) {
                val value = q.getString(5)
                val d = drafts.getOrPut(q.getLong(1)) { Draft(q.getString(2) ?: value ?: "Unknown", q.getInt(3) == 1) }
                val mime = q.getString(4)
                if (mime == Phone.CONTENT_ITEM_TYPE) {
                    if (!value.isNullOrBlank()) {
                        val line = Line(value, Phone.getTypeLabel(c.resources, q.getInt(6), q.getString(7)).toString(), null)
                        val i = d.phones.indexOfFirst { Numbers.same(it.number, value) }
                        // Saved twice, as "65 9123 4567" and "+65 9123 4567": only the "+" form is sure to connect.
                        if (i < 0) d.phones += line
                        else if (value.trim().startsWith("+") && !d.phones[i].number.trim().startsWith("+")) d.phones[i] = line
                    }
                } else {
                    val from = if (mime == mimes[1]) WA else WA_BUSINESS
                    d.was += Numbers.fromWhatsApp(value, q.getString(7)) to WaEntry(q.getLong(0), mime, from)
                }
            }
        }
        return drafts.map { (id, d) ->
            val lines = d.phones.toMutableList()
            // Ordinary WhatsApp first, so it wins if the same number is also in WhatsApp Business.
            for ((number, entry) in d.was.sortedBy { it.second.app != WA }) {
                val i = if (number != null) lines.indexOfFirst { Numbers.same(it.number, number) } else if (lines.size == 1) 0 else -1
                when {
                    i >= 0 -> if (lines[i].wa == null) lines[i] = lines[i].copy(wa = entry)
                    else -> lines += Line(number ?: "", "WhatsApp", entry)
                }
            }
            Person(id, d.name, d.starred, lines)
        }.filter { it.lines.isNotEmpty() }
    }

    fun find(number: String): Pair<Person, Line>? {
        if (number.isBlank()) return null
        val hits = state.value.people.flatMap { p -> p.lines.filter { Numbers.same(it.number, number) }.map { p to it } }
        return hits.firstOrNull { Numbers.digits(it.second.number) == Numbers.digits(number) } ?: hits.firstOrNull { it.second.wa != null } ?: hits.firstOrNull()
    }

    fun search(text: String): List<Person> {
        val t = text.trim()
        if (t.isEmpty()) return state.value.people
        val d = Numbers.digits(t)
        return state.value.people.filter { p ->
            p.name.contains(t, true) || (d.length >= 3 && d.length >= t.length - 3 && p.lines.any { Numbers.digits(it.number).contains(d.trimStart('0')) })
        }.sortedBy { !it.name.startsWith(t, true) }
    }

    fun remember(r: Recent) {
        _recents.value = (listOf(r) + _recents.value.filterNot { it.number == r.number && it.name == r.name }).take(30)
        prefs.edit().putString("recents", JSONArray(_recents.value.map {
            JSONObject().put("n", it.name).put("p", it.number).put("w", it.whatsApp).put("t", it.time)
        }).toString()).apply()
    }

    fun clearRecents() { _recents.value = emptyList(); prefs.edit().remove("recents").apply() }
}
