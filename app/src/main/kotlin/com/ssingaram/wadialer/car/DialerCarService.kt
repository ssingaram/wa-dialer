package com.ssingaram.wadialer.car

import android.Manifest
import android.content.Intent
import android.content.pm.ApplicationInfo
import androidx.car.app.CarAppService
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.ScreenManager
import androidx.car.app.Session
import androidx.car.app.constraints.ConstraintManager
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarColor
import androidx.car.app.model.CarIcon
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.ParkedOnlyOnClickListener
import androidx.car.app.model.Row
import androidx.car.app.model.SearchTemplate
import androidx.car.app.model.SectionedItemList
import androidx.car.app.model.Template
import androidx.car.app.validation.HostValidator
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.lifecycleScope
import com.ssingaram.wadialer.Book
import com.ssingaram.wadialer.Calls
import com.ssingaram.wadialer.Line
import com.ssingaram.wadialer.Numbers
import com.ssingaram.wadialer.Person
import com.ssingaram.wadialer.R
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch

class DialerCarService : CarAppService() {
    // Released builds answer only to Google's car hosts, so no other app can read contacts through here.
    override fun createHostValidator(): HostValidator =
        if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) HostValidator.ALLOW_ALL_HOSTS_VALIDATOR
        else HostValidator.Builder(applicationContext).addAllowedHosts(androidx.car.app.R.array.hosts_allowlist_sample).build()

    override fun onCreateSession(): Session = object : Session() {
        override fun onCreateScreen(intent: Intent): Screen = HomeScreen(carContext)
    }
}

abstract class DialerScreen(c: CarContext) : Screen(c) {
    protected val limit: Int
        get() = runCatching {
            carContext.getCarService(ConstraintManager::class.java).getContentLimit(ConstraintManager.CONTENT_LIMIT_TYPE_LIST)
        }.getOrDefault(6).coerceIn(3, 100)

    protected fun icon(id: Int, color: CarColor = CarColor.DEFAULT) =
        CarIcon.Builder(IconCompat.createWithResource(carContext, id)).setTint(color).build()

    protected fun open(s: Screen) = carContext.getCarService(ScreenManager::class.java).push(s)

    protected fun finishCall(o: Calls.Outcome, name: String) {
        CarToast.makeText(carContext, Calls.message(o, name), CarToast.LENGTH_LONG).show()
        if (o == Calls.Outcome.STARTED || o == Calls.Outcome.UNLOCK_PHONE) carContext.getCarService(ScreenManager::class.java).popToRoot()
    }

    protected fun usesWhatsApp(l: Line) = l.wa != null && (Book.preferWhatsApp.value || l.number.isBlank())

    protected fun callRow(title: String, line: Line, detail: String = line.label): Row {
        val wa = usesWhatsApp(line)
        return Row.Builder().setTitle(title)
            .addText((if (wa) "WhatsApp" else "Phone call") + if (detail.isBlank() || detail == "WhatsApp") "" else " · $detail")
            .setImage(if (wa) icon(R.drawable.ic_net_call, CarColor.GREEN) else icon(R.drawable.ic_call, CarColor.BLUE), Row.IMAGE_TYPE_ICON)
            .setOnClickListener { finishCall(Calls.auto(carContext, title, line, true), title) }
            .build()
    }

    /** Dials at once if there is only one way to reach the person; otherwise shows the choices. */
    protected fun personRow(p: Person): Row {
        val only = p.lines.singleOrNull()
        if (only != null && only.wa == null) return callRow(p.name, only)
        return Row.Builder().setTitle(p.name)
            .addText(if (p.onWhatsApp) "On WhatsApp" else "${p.lines.size} numbers")
            .setImage(if (p.onWhatsApp) icon(R.drawable.ic_net_call, CarColor.GREEN) else icon(R.drawable.ic_call, CarColor.BLUE), Row.IMAGE_TYPE_ICON)
            .setBrowsable(true).setOnClickListener { open(PersonScreen(carContext, p)) }.build()
    }
}

class HomeScreen(c: CarContext) : DialerScreen(c) {
    init {
        lifecycleScope.launch { merge(Book.state.drop(1), Book.recents.drop(1), Book.preferWhatsApp.drop(1)).collect { invalidate() } }
    }

    override fun onGetTemplate(): Template {
        val s = Book.state.value
        if (s.loaded && !s.allowed) return MessageTemplate.Builder("Allow contacts and phone calls so WA Dialer can show who to call.")
            .setTitle("WA Dialer").setHeaderAction(Action.APP_ICON)
            .addAction(Action.Builder().setTitle("Allow on phone").setOnClickListener(ParkedOnlyOnClickListener.create {
                carContext.requestPermissions(listOf(Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE)) { _, _ -> Book.refresh() }
            }).build()).build()
        val t = ListTemplate.Builder().setTitle("WA Dialer").setHeaderAction(Action.APP_ICON)
        if (!s.loaded) return t.setLoading(true).build()

        var room = limit - 1
        val all = Row.Builder().setTitle("All contacts").addText("${s.people.count { it.onWhatsApp }} of ${s.people.size} on WhatsApp")
            .setImage(icon(R.drawable.ic_person), Row.IMAGE_TYPE_ICON)
            .setBrowsable(true).setOnClickListener { open(PeopleScreen(carContext, s.people, "All contacts")) }.build()
        t.addSectionedList(SectionedItemList.create(ItemList.Builder().addItem(all).build(), "Contacts"))

        val recents = Book.recents.value
        val favs = s.people.filter { it.starred }.take(if (recents.isEmpty()) room else (room + 1) / 2)
        if (favs.isNotEmpty()) {
            val b = ItemList.Builder()
            favs.forEach { p -> b.addItem(callRow(p.name, p.lines.firstOrNull { it.wa != null && Book.preferWhatsApp.value } ?: p.lines.first())) }
            t.addSectionedList(SectionedItemList.create(b.build(), "Favourites"))
            room -= favs.size
        }
        if (recents.isNotEmpty() && room > 0) {
            val b = ItemList.Builder()
            recents.filter { it.number.isNotBlank() || it.whatsApp }.distinctBy { it.number.ifBlank { it.name } }.take(room).forEach { r ->
                // Look the number up again: it may have joined WhatsApp since.
                val line = Book.find(r.number)?.second ?: s.people.firstOrNull { it.name == r.name }?.lines?.firstOrNull { it.number == r.number }
                b.addItem(callRow(Book.nameFor(r), line ?: Line(r.number, "", null)))
            }
            t.addSectionedList(SectionedItemList.create(b.build(), "Recent"))
        }
        val search = Action.Builder().setIcon(icon(R.drawable.ic_search)).setOnClickListener { open(FindScreen(carContext)) }.build()
        return t.setActionStrip(ActionStrip.Builder().addAction(search).build()).build()
    }
}

/** Contacts A to Z. The car limits rows per list, so long lists are split into name ranges. */
class PeopleScreen(c: CarContext, private val people: List<Person>, private val title: String) : DialerScreen(c) {
    override fun onGetTemplate(): Template {
        val b = ItemList.Builder()
        val n = limit
        if (people.isEmpty()) b.setNoItemsMessage("No contacts with a phone number")
        else if (people.size <= n) people.forEach { b.addItem(personRow(it)) }
        else people.chunked((people.size + n - 1) / n).forEach { part ->
            val range = if (part.size == 1) part[0].name else "${part.first().name} – ${part.last().name}"
            b.addItem(Row.Builder().setTitle(range).addText("${part.size} contacts").setBrowsable(true)
                .setOnClickListener { open(PeopleScreen(carContext, part, range)) }.build())
        }
        return ListTemplate.Builder().setTitle(title).setHeaderAction(Action.BACK).setSingleList(b.build()).build()
    }
}

class PersonScreen(c: CarContext, private val p: Person) : DialerScreen(c) {
    override fun onGetTemplate(): Template {
        val b = ItemList.Builder()
        val ways = p.lines.flatMap { l -> listOfNotNull((l to true).takeIf { l.wa != null }, (l to false).takeIf { l.number.isNotBlank() }) }
            .sortedBy { it.second != Book.preferWhatsApp.value }
        ways.take(limit).forEach { (l, wa) ->
            b.addItem(Row.Builder().setTitle(if (wa) "WhatsApp call" else "Phone call")
                .addText(listOf(l.label, l.number).filter { it.isNotBlank() && it != "WhatsApp" }.joinToString(" · "))
                .setImage(if (wa) icon(R.drawable.ic_net_call, CarColor.GREEN) else icon(R.drawable.ic_call, CarColor.BLUE), Row.IMAGE_TYPE_ICON)
                .setOnClickListener {
                    finishCall(if (wa) Calls.whatsApp(carContext, p.name, l, true) else Calls.sim(carContext, p.name, l.number, true), p.name)
                }.build())
        }
        return ListTemplate.Builder().setTitle(p.name).setHeaderAction(Action.BACK).setSingleList(b.build()).build()
    }
}

class FindScreen(c: CarContext) : DialerScreen(c), SearchTemplate.SearchCallback {
    private var text = ""
    override fun onSearchTextChanged(searchText: String) { text = searchText; invalidate() }
    override fun onSearchSubmitted(searchText: String) { text = searchText; invalidate() }

    override fun onGetTemplate(): Template {
        val b = ItemList.Builder().setNoItemsMessage("No matching contacts")
        val digits = Numbers.digits(text)
        val typed = digits.length >= 3 && text.none { it.isLetter() } && Book.find(text) == null
        if (typed) b.addItem(callRow(text.trim(), Line(text.trim(), "Not in contacts", null)))
        Book.search(text).take(if (typed) limit - 1 else limit).forEach { b.addItem(personRow(it)) }
        return SearchTemplate.Builder(this).setHeaderAction(Action.BACK).setSearchHint("Name or number").setItemList(b.build()).build()
    }
}
