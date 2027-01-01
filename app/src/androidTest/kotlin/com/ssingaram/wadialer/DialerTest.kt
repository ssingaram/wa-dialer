package com.ssingaram.wadialer

import android.content.ComponentName
import android.content.ContentProviderOperation
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.CommonDataKinds.StructuredName
import android.provider.ContactsContract.Data
import android.provider.ContactsContract.RawContacts
import android.support.v4.media.MediaBrowserCompat
import android.support.v4.media.session.MediaControllerCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.car.app.testing.TestCarContext
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.ssingaram.wadialer.car.DialerBrowserService
import com.ssingaram.wadialer.car.HomeScreen
import com.ssingaram.wadialer.car.PeopleScreen
import com.ssingaram.wadialer.car.PersonScreen
import com.ssingaram.wadialer.phone.InCallActivity
import com.ssingaram.wadialer.phone.Ongoing
import com.ssingaram.wadialer.phone.Phone as PhoneApp
import com.ssingaram.wadialer.ui.MainActivity
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DialerTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val app = ins.targetContext
    // By default a test run switches every accessibility service off, including our helper.
    private val auto get() = ins.getUiAutomation(android.app.UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
    private val ui = run {
        androidx.test.uiautomator.Configurator.getInstance().setUiAutomationFlags(android.app.UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        UiDevice.getInstance(ins)
    }

    private fun add(name: String, star: Boolean, phones: List<String>, wa: List<Pair<String, String>>) {
        val ops = arrayListOf(ContentProviderOperation.newInsert(RawContacts.CONTENT_URI)
            .withValue(RawContacts.ACCOUNT_TYPE, null).withValue(RawContacts.ACCOUNT_NAME, null).withValue(RawContacts.STARRED, if (star) 1 else 0).build())
        fun row(mime: String, vararg v: Pair<String, Any>) {
            val b = ContentProviderOperation.newInsert(Data.CONTENT_URI).withValueBackReference(Data.RAW_CONTACT_ID, 0).withValue(Data.MIMETYPE, mime)
            v.forEach { b.withValue(it.first, it.second) }
            ops += b.build()
        }
        row(StructuredName.CONTENT_ITEM_TYPE, StructuredName.DISPLAY_NAME to name)
        phones.forEach { row(Phone.CONTENT_ITEM_TYPE, Phone.NUMBER to it, Phone.TYPE to Phone.TYPE_MOBILE) }
        wa.forEach { row(Book.callMime(Book.WA), Data.DATA1 to it.first, Data.DATA2 to "WhatsApp", Data.DATA3 to it.second) }
        app.contentResolver.applyBatch(ContactsContract.AUTHORITY, ops)
    }

    private fun await(ok: () -> Boolean) {
        val end = System.currentTimeMillis() + 15000
        while (!ok() && System.currentTimeMillis() < end) Thread.sleep(100)
        assertTrue("Timed out. Calls: ${Ongoing.calls.value.map { it.name to it.state }}, contacts: ${Book.state.value.people.size}, recents: ${Book.recents.value.take(3)}", ok())
    }

    @Before fun contacts() {
        listOf("READ_CONTACTS", "WRITE_CONTACTS", "CALL_PHONE", "READ_PHONE_STATE", "READ_CALL_LOG", "WRITE_CALL_LOG", "POST_NOTIFICATIONS").forEach { auto.grantRuntimePermission(app.packageName, "android.permission.$it") }
        ui.executeShellCommand("cmd role add-role-holder android.app.role.DIALER ${app.packageName}")
        app.contentResolver.delete(RawContacts.CONTENT_URI.buildUpon().appendQueryParameter(ContactsContract.CALLER_IS_SYNCADAPTER, "true").build(), null, null)
        // Wait for the previous test's contacts to go, or their old entries could be read again.
        Book.refresh()
        await { Book.state.value.run { allowed && people.isEmpty() } }
        add("Test Aisha", true, listOf("9123 4567"), listOf("6591234567@s.whatsapp.net" to "Voice call +65 9123 4567"))
        add("Test Ben", false, listOf("+65 6222 3333"), emptyList())
        add("Test Chandra", false, listOf("012-345 6789", "+65 8111 2222"), listOf("60123456789@s.whatsapp.net" to "Voice call"))
        add("Test Devi", false, listOf("65 8333 4444", "+65 8333 4444"), listOf("998877@lid" to "Voice call +65 8333 4444"))
        Book.refresh()
        await { Book.state.value.people.run { size == 4 && count { it.onWhatsApp } == 3 } }
    }

    /** A failed test must not leave its call open for the next one. */
    @org.junit.After fun endCalls() {
        ins.runOnMainSync { Ongoing.calls.value.forEach { it.call.disconnect() } }
        val end = System.currentTimeMillis() + 5000
        while (Ongoing.calls.value.isNotEmpty() && System.currentTimeMillis() < end) Thread.sleep(100)
    }

    @Test fun numbersMatch() {
        assertTrue(Numbers.same("9123 4567", "+6591234567"))
        assertTrue(Numbers.same("012-345 6789", "+60123456789"))
        assertTrue(Numbers.same("0065 9123 4567", "+65 91234567"))
        assertFalse(Numbers.same("+65 9123 4567", "+60 9123 4567"))
        assertFalse(Numbers.same("4567", "+6591234567"))
        assertFalse(Numbers.same("", ""))
        assertNull(Numbers.fromWhatsApp("998877@lid", "Voice call"))
    }

    @Test fun messageLinks() {
        assertEquals("6591234567", Messages.full("9123 4567", "SG"))
        assertEquals("6591861169", Messages.full("65 9186 1169", "SG"))
        assertEquals("60123456789", Messages.full("+60 12-345 6789", "SG"))
        assertEquals("60123456789", Messages.full("0060123456789", "SG"))
        val i = Messages.whatsAppIntent("9123 4567", "On my way & 5 min late?", "SG", Book.WA)
        assertEquals("6591234567", i.data!!.getQueryParameter("phone"))
        assertEquals("On my way & 5 min late?", i.data!!.getQueryParameter("text"))
        assertEquals(Book.WA, i.`package`)
        assertEquals("+6591234567", Messages.smsIntent("+6591234567", "Hi").data!!.schemeSpecificPart)
    }

    /** The app itself plays WhatsApp here, once behaving and once closing the request. */
    @Test fun whatsAppHandOver() {
        ui.executeShellCommand("appops set ${app.packageName} SYSTEM_ALERT_WINDOW allow")
        val real = Book.find("91234567")!!.second
        val line = real.copy(number = "+6591234567", wa = real.wa!!.copy(app = app.packageName))
        app.startActivity(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        assertNotNull(ui.wait(Until.findObject(By.desc("WhatsApp call to Test Aisha")), 15000))
        fun ends(s: WaLink.Step) { val end = System.currentTimeMillis() + 15000; while (WaLink.step.value != s && System.currentTimeMillis() < end) Thread.sleep(50); assertEquals(WaLink.last(app), s, WaLink.step.value) }
        FakeCall.works = true
        for (car in listOf(false, true)) {
            WaLink.set(app, WaLink.Step.NONE); FakeCall.opened = 0
            assertEquals(Calls.Outcome.STARTED, Calls.whatsApp(app, "Test Aisha", line, car))
            ends(WaLink.Step.CALLING)
            assertEquals(1, FakeCall.opened)
            assertEquals("must not use NEW_TASK", 0, FakeCall.flags and FakeCall.NEW_TASK)
            ui.pressBack(); Thread.sleep(1500)
        }
        // From the car with the app out of sight: first way, second way, then both refused and a tap on the banner.
        for (n in 0..2) {
            ui.pressHome(); Thread.sleep(1000)
            CarLaunch.refuse = n; FakeCall.opened = 0
            Calls.whatsApp(app, "Test Aisha", line, true)
            if (n == 2) {
                ends(WaLink.Step.BLOCKED)
                val b = ui.wait(Until.findObject(By.textStartsWith("Tap here to call Test Aisha")), 8000)
                shot("3b-banner")
                b.click()
            }
            ends(WaLink.Step.CALLING)
            if (n < 2) assertEquals(n + 1, WaLink.route)
            Thread.sleep(2500)
            assertEquals("exactly one call", 1, FakeCall.opened)
            assertFalse("banner gone", ui.hasObject(By.textContains("Test Aisha on WhatsApp")))
            ui.pressBack(); Thread.sleep(1500)
        }
        CarLaunch.refuse = 0
        FakeCall.works = false; FakeChat.phone = null
        Calls.whatsApp(app, "Test Aisha", line, true)
        ends(WaLink.Step.CHAT)
        await { FakeChat.phone == "6591234567" }
        ui.pressHome()
    }

    @Test fun helperPicksOnlyTheVoiceQuestion() {
        fun box(title: String, text: String, yes: String, ids: Boolean = true) = listOf(HelperService.Seen("", ""), HelperService.Seen(title, ""), HelperService.Seen(text, ""),
            HelperService.Seen("Cancel", if (ids) "android:id/button2" else ""), HelperService.Seen(yes, if (ids) "android:id/button1" else ""))
        val n = "014-321 1519"
        assertEquals(4, HelperService.pick(box("Call +60 14-321 1519?", "Start voice call?", "Voice call"), n, "Mom"))
        assertEquals(4, HelperService.pick(box("Call +60 14-321 1519?", "Start voice call?", "Voice call", false), n, "Mom"))
        assertEquals(4, HelperService.pick(box("Call Mom?", "Sprachanruf starten?", "Anrufen"), n, "Mom"))
        assertNull(HelperService.pick(box("Call +60 14-321 1519?", "Start video call?", "Video call"), n, "Mom"))
        assertNull(HelperService.pick(box("Delete chat?", "Messages will be removed", "Delete"), n, "Mom"))
        assertNull(HelperService.pick(listOf(HelperService.Seen("Mom", ""), HelperService.Seen("Voice call", "")), n, "Mom"))
    }

    @Test fun helperAnswersWhatsApp() {
        val me = "${app.packageName}/${HelperService::class.java.name}"
        ui.executeShellCommand("settings put secure enabled_accessibility_services $me")
        ui.executeShellCommand("settings put secure accessibility_enabled 1")
        try {
            await { HelperService.running() && HelperService.enabled(app) }
            ui.executeShellCommand("appops set ${app.packageName} SYSTEM_ALERT_WINDOW allow")
            val real = Book.find("91234567")!!.second
            val line = real.copy(number = "+6591234567", wa = real.wa!!.copy(app = app.packageName))
            FakeCall.ask = "voice"
            for (car in listOf(false, true)) {
                if (car) ui.pressHome() else app.startActivity(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
                Thread.sleep(1500)
                FakeCall.confirmed = 0; WaLink.set(app, WaLink.Step.NONE)
                Calls.whatsApp(app, "Test Aisha", line, car)
                val end = System.currentTimeMillis() + 12000
                val met = linkedSetOf<String>()
                while (WaLink.step.value != WaLink.Step.CALLING && System.currentTimeMillis() < end) { met += HelperService.last; Thread.sleep(50) }
                if (car || WaLink.step.value != WaLink.Step.CALLING) shot("3c-helper")
                assertEquals("car=$car running=${HelperService.running()} opened=${FakeCall.opened} confirmed=${FakeCall.confirmed} pressed=${HelperService.pressed} met=$met", WaLink.Step.CALLING, WaLink.step.value)
                Thread.sleep(1000)
                assertEquals("pressed once", 1, FakeCall.confirmed)
                ui.pressBack(); ui.pressHome(); Thread.sleep(1000)
            }
            // A video question is never answered, nor one that WA Dialer didn't ask for.
            fun untouched(kind: String, asked: Boolean) {
                FakeCall.ask = kind; FakeCall.confirmed = 0
                if (asked) Calls.whatsApp(app, "Test Aisha", line, true)
                else app.startActivity(Calls.whatsAppIntent(line.wa!!).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                val b = ui.wait(Until.findObject(By.text(java.util.regex.Pattern.compile("$kind call", java.util.regex.Pattern.CASE_INSENSITIVE))), 8000)
                assertNotNull(b); Thread.sleep(3000)
                assertEquals("$kind asked=$asked", 0, FakeCall.confirmed)
                ui.findObject(By.text(java.util.regex.Pattern.compile("cancel", java.util.regex.Pattern.CASE_INSENSITIVE))).click(); Thread.sleep(1000)
            }
            Thread.sleep(8000)
            untouched("voice", false)
            untouched("video", true)
        } finally {
            FakeCall.ask = null
            ui.executeShellCommand("settings delete secure enabled_accessibility_services")
            ui.executeShellCommand("settings put secure accessibility_enabled 0")
        }
        app.startActivity(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        ui.pressHome()
    }

    @Test fun findsWhatsAppPerNumber() {
        val p = Book.state.value.people.associateBy { it.name }
        assertNotNull(p["Test Aisha"]!!.lines.single().wa)
        assertTrue(p["Test Aisha"]!!.starred)
        assertNull(p["Test Ben"]!!.lines.single().wa)
        assertEquals(listOf(true, false), p["Test Chandra"]!!.lines.map { it.wa != null })
        assertNotNull(p["Test Devi"]!!.lines.single().wa)
        assertEquals("+65 8333 4444", p["Test Devi"]!!.lines.single().number)
        assertNotNull(Book.find("+65 9123 4567")!!.second.wa)
        assertNull(Book.find("67778888"))
        val i = Calls.whatsAppIntent(p["Test Aisha"]!!.lines[0].wa!!)
        assertEquals("com.whatsapp", i.`package`)
        assertEquals("vnd.android.cursor.item/vnd.com.whatsapp.voip.call", i.type)
        // The address handed to WhatsApp really is its own entry.
        app.contentResolver.query(i.data!!, arrayOf(Data.DATA1), null, null, null)!!.use { assertTrue(it.moveToFirst()); assertEquals("6591234567@s.whatsapp.net", it.getString(0)) }
    }

    private fun titles(l: ItemList) = l.items.map { (it as Row).title.toString() }

    @Test fun carScreens() = ins.runOnMainSync {
        val car = TestCarContext.createCarContext(app)
        val home = HomeScreen(car).onGetTemplate() as ListTemplate
        val sections = home.sectionedLists.associate { it.header.toString() to it.itemList }
        assertEquals(listOf("All contacts"), titles(sections["Contacts"]!!))
        assertEquals(listOf("Test Aisha"), titles(sections["Favourites"]!!))
        assertEquals("WhatsApp · Mobile", (sections["Favourites"]!!.items[0] as Row).texts[0].toString())
        assertEquals(4, titles((PeopleScreen(car, Book.state.value.people, "All").onGetTemplate() as ListTemplate).singleList!!).size)
        val many = List(700) { Person(it.toLong(), "Name $it", false, listOf(Line("$it", "", null))) }
        assertTrue((PeopleScreen(car, many, "All").onGetTemplate() as ListTemplate).singleList!!.items.size in 1..100)
        val chandra = Book.state.value.people.first { it.name == "Test Chandra" }
        assertEquals(listOf("WhatsApp call", "Phone call", "Phone call"), titles((PersonScreen(car, chandra).onGetTemplate() as ListTemplate).singleList!!))
    }

    @Test fun androidAutoCanSeeIt() {
        val pm = app.packageManager
        val media = pm.queryIntentServices(Intent("android.media.browse.MediaBrowserService").setPackage(app.packageName), 0)
        assertEquals(DialerBrowserService::class.java.name, media.single().serviceInfo.name)
        assertTrue(pm.queryIntentServices(Intent("androidx.car.app.CarAppService").setPackage(app.packageName), 0).isEmpty())
        val info = pm.getApplicationInfo(app.packageName, android.content.pm.PackageManager.GET_META_DATA)
        val xml = app.resources.getXml(info.metaData.getInt("com.google.android.gms.car.application"))
        while (xml.name != "uses") xml.next()
        assertEquals("media", xml.getAttributeValue(null, "name"))
    }

    /** Connects the way Android Auto does and walks the lists. */
    @Test fun carListsAndCall() {
        lateinit var b: MediaBrowserCompat
        val up = CountDownLatch(1)
        ins.runOnMainSync {
            b = MediaBrowserCompat(app, ComponentName(app, DialerBrowserService::class.java), object : MediaBrowserCompat.ConnectionCallback() {
                override fun onConnected() = up.countDown()
            }, null)
            b.connect()
        }
        assertTrue("connect", up.await(10, TimeUnit.SECONDS))
        fun kids(id: String): List<MediaBrowserCompat.MediaItem> {
            val got = LinkedBlockingQueue<List<MediaBrowserCompat.MediaItem>>()
            ins.runOnMainSync { b.subscribe(id, object : MediaBrowserCompat.SubscriptionCallback() {
                override fun onChildrenLoaded(parentId: String, children: MutableList<MediaBrowserCompat.MediaItem>) { got.offer(children) }
            }) }
            return got.poll(10, TimeUnit.SECONDS) ?: error("no answer for $id")
        }
        fun names(l: List<MediaBrowserCompat.MediaItem>) = l.map { it.description.title.toString() }
        val root = kids(b.root)
        assertEquals(listOf("Favourites", "Recent", "Contacts"), names(root))
        assertTrue(root.all { it.isBrowsable })
        val fav = kids(root[0].mediaId!!).single()
        assertEquals("Test Aisha", fav.description.title); assertTrue(fav.isPlayable)
        assertEquals("WhatsApp · Mobile", fav.description.subtitle.toString())
        val t = kids(root[2].mediaId!!).single()
        assertEquals("T", t.description.title)
        val people = kids(t.mediaId!!)
        assertEquals(listOf("Test Aisha", "Test Ben", "Test Chandra", "Test Devi"), names(people))
        assertEquals(listOf("WhatsApp call", "Phone call", "Phone call"), names(kids(people[2].mediaId!!)))

        val c = MediaControllerCompat(app, b.sessionToken)
        fun state(want: Int) { val end = System.currentTimeMillis() + 8000; while (c.playbackState?.state != want && System.currentTimeMillis() < end) Thread.sleep(100); assertEquals(want, c.playbackState?.state) }
        val before = Book.recents.value
        c.transportControls.play(); Thread.sleep(800)
        assertEquals("Play on its own must never call anyone", before, Book.recents.value)
        c.transportControls.playFromMediaId(fav.mediaId, null)
        state(PlaybackStateCompat.STATE_ERROR) // no WhatsApp on the emulator
        assertEquals("WhatsApp isn't installed on this phone", c.playbackState.errorMessage.toString())
        c.transportControls.playFromMediaId(people[1].mediaId, null)
        state(PlaybackStateCompat.STATE_PAUSED)
        assertEquals("Test Ben", c.metadata.description.title)
        assertEquals("Test Ben", Book.recents.value.first().name)
        hangUp()
        ins.runOnMainSync { b.disconnect() }
    }

    private fun shot(name: String) { ui.waitForIdle(); Thread.sleep(700); ui.executeShellCommand("screencap -p /sdcard/Download/$name.png") }

    private fun hangUp() {
        Thread.sleep(1500)
        ins.runOnMainSync { Ongoing.calls.value.forEach { it.call.disconnect() } }
        await { Ongoing.calls.value.isEmpty() }
    }

    /** The build script passes these lines to the emulator's modem, so these are real incoming calls. */
    private fun modem(cmd: String) { android.util.Log.i("GSMTEST", cmd) }

    @Test fun incomingCalls() {
        assertTrue(PhoneApp.isDefault(app))
        ui.pressHome()
        modem("call +6591234567")
        await { Ongoing.calls.value.singleOrNull()?.state == android.telecom.Call.STATE_RINGING }
        assertEquals("Test Aisha", Ongoing.calls.value.single().name)
        assertNotNull("heads-up", ui.wait(Until.findObject(By.textContains("Test Aisha")), 10000))
        shot("5-incoming-banner")
        app.startActivity(InCallActivity.open(app))
        assertNotNull(ui.wait(Until.findObject(By.desc("Decline")), 8000))
        shot("6-incoming")
        ui.findObject(By.desc("Answer")).click()
        await { Ongoing.calls.value.single().state == android.telecom.Call.STATE_ACTIVE }
        assertNotNull(ui.wait(Until.findObject(By.desc("Mute")), 8000))
        Thread.sleep(1500) // Android resets mute at the moment a call connects
        ui.findObject(By.desc("Mute")).click(); await { Ongoing.audio.value?.isMuted == true }
        ui.findObject(By.desc("Speaker")).click(); await { Ongoing.audio.value?.route == android.telecom.CallAudioState.ROUTE_SPEAKER }
        shot("7-in-call")
        ui.findObject(By.desc("Hold")).click(); await { Ongoing.calls.value.single().state == android.telecom.Call.STATE_HOLDING }
        ui.wait(Until.findObject(By.desc("Resume")), 5000).click(); await { Ongoing.calls.value.single().state == android.telecom.Call.STATE_ACTIVE }

        hangUp()

        // A missed call reaches the history, and ringing stops cleanly.
        modem("call +6583334444")
        await { Ongoing.calls.value.singleOrNull()?.state == android.telecom.Call.STATE_RINGING }
        Thread.sleep(1500)
        modem("cancel +6583334444")
        await { Ongoing.calls.value.isEmpty() }
        await { Book.recents.value.any { it.missed && Numbers.same(it.number, "+6583334444") } }
        app.startActivity(Intent(Intent.ACTION_VIEW).setType("vnd.android.cursor.dir/calls").setPackage(app.packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        assertNotNull(ui.wait(Until.findObject(By.textContains("Test Devi")), 8000))
        shot("9-history")
    }

    private fun secondLine(use: () -> Unit) {
        FakeLine.register(app)
        ui.executeShellCommand("cmd telecom set-phone-account-enabled ${app.packageName}/${FakeLine::class.java.name} fake 0")
        await { Sims.all(app).size == 2 }
        try { use() } finally { hangUp(); FakeLine.remove(app); Sims.choose(app, null) }
        await { Sims.all(app).size < 2 }
    }

    /** A second call rings while the first is in progress. */
    @Test fun callWaiting() = secondLine {
        val active = android.telecom.Call.STATE_ACTIVE; val hold = android.telecom.Call.STATE_HOLDING
        fun has(name: String, state: Int) = Ongoing.calls.value.any { it.name == name && it.state == state }
        modem("call +6591234567")
        await { has("Test Aisha", android.telecom.Call.STATE_RINGING) }
        app.startActivity(InCallActivity.open(app))
        ui.wait(Until.findObject(By.desc("Answer")), 8000).click()
        await { has("Test Aisha", active) }
        app.getSystemService(android.telecom.TelecomManager::class.java).addNewIncomingCall(FakeLine.handle(app),
            android.os.Bundle().apply { putParcelable(android.telecom.TelecomManager.EXTRA_INCOMING_CALL_ADDRESS, Uri.parse("tel:+6562223333")) })
        await { has("Test Ben", android.telecom.Call.STATE_RINGING) }
        assertNotNull(ui.wait(Until.findObject(By.desc("Answer")), 8000))
        shot("8-call-waiting")
        ui.findObject(By.desc("Answer")).click()
        await { has("Test Ben", active) && has("Test Aisha", hold) }
        assertNotNull(ui.wait(Until.findObject(By.text("Swap")), 8000))
        shot("8b-two-calls")
        ui.findObject(By.text("Swap")).click()
        await { has("Test Ben", hold) && has("Test Aisha", active) }
        ui.wait(Until.findObject(By.desc("End call")), 5000).click()
        await { Ongoing.calls.value.size == 1 }
    }

    /** With two SIMs and no default, the phone asks; from the car it never does. */
    @Test fun choosesSim() = secondLine {
        ui.executeShellCommand("cmd telecom set-user-selected-outgoing-phone-account")
        await { app.getSystemService(android.telecom.TelecomManager::class.java).getDefaultOutgoingPhoneAccount("tel") == null }
        Calls.sim(app, "Test Ben", "+6562223333")
        await { Ongoing.calls.value.singleOrNull()?.state == android.telecom.Call.STATE_SELECT_PHONE_ACCOUNT }
        val b = ui.wait(Until.findObject(By.textContains("Second line")), 8000)
        shot("8c-choose-sim")
        b.click()
        await { Ongoing.calls.value.singleOrNull()?.state == android.telecom.Call.STATE_ACTIVE }
        hangUp()
        Calls.sim(app, "Test Ben", "+6562223333", true)
        val states = mutableSetOf<Int>()
        val stop = System.currentTimeMillis() + 4000
        while (System.currentTimeMillis() < stop) { Ongoing.calls.value.forEach { states += it.state }; Thread.sleep(20) }
        assertTrue("$states", states.isNotEmpty() && android.telecom.Call.STATE_SELECT_PHONE_ACCOUNT !in states)
        hangUp()
        Sims.choose(app, FakeLine.handle(app))
        Calls.sim(app, "Test Ben", "+6562223333")
        await { Ongoing.calls.value.singleOrNull()?.run { state == android.telecom.Call.STATE_ACTIVE && call.details.accountHandle == FakeLine.handle(app) } == true }
    }

    @Test fun phoneScreensAndCall() = secondLine {
        ui.pressHome()
        app.startActivity(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        assertNotNull(ui.wait(Until.findObject(By.desc("WhatsApp call to Test Aisha")), 15000))
        assertNull(ui.findObject(By.desc("WhatsApp call to Test Ben")))
        shot("1-contacts")
        app.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:91234567")).setPackage(app.packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        assertNotNull(ui.wait(Until.findObject(By.text("On WhatsApp")), 8000))
        shot("2-keypad")
        ui.wait(Until.findObject(By.text("Message")), 8000).click()
        ui.wait(Until.findObject(By.text("I'm on my way")), 8000).click()
        assertNotNull(ui.wait(Until.findObject(By.clazz("android.widget.EditText").text("I'm on my way")), 5000))
        shot("2b-message")
        ui.wait(Until.findObject(By.text("SMS")), 8000).click()
        assertTrue("SMS app opens", ui.wait(Until.gone(By.pkg(app.packageName)), 8000))
        app.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:+6598765432")).setPackage(app.packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        assertTrue(ui.wait(Until.findObject(By.desc("Open WhatsApp chat")), 8000).isEnabled)
        shot("2c-unsaved")
        // Coming back from the SMS app can leave the test reading a stale copy of the screen, so start afresh.
        ui.pressHome()
        app.startActivity(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        assertNotNull(ui.wait(Until.findObject(By.desc("WhatsApp call to Test Aisha")), 15000))
        ui.wait(Until.findObject(By.text("Setup")), 8000).click()
        assertNotNull(ui.wait(Until.findObject(By.text("Use WhatsApp first")), 8000))
        shot("3-setup")
        assertEquals(Calls.Outcome.NO_WHATSAPP, Calls.whatsApp(app, "Test Aisha", Book.find("91234567")!!.second, true))
        // The emulator's own network hangs up at once, so use the simulated line.
        Sims.choose(app, FakeLine.handle(app))
        assertEquals(Calls.Outcome.STARTED, Calls.sim(app, "Test Ben", "+6562223333"))
        assertTrue(Book.recents.value.take(3).any { Book.nameFor(it) == "Test Ben" })
        // As the default phone app, our own call screen must open by itself.
        val seen = java.util.Collections.synchronizedList(mutableListOf<String>())
        val end = System.currentTimeMillis() + 12000
        var button = false
        while (!button && System.currentTimeMillis() < end) {
            val now = Ongoing.calls.value.map { "${it.state}/${it.ended}/${it.call.details.disconnectCause}" }.toString() + " front=${Ongoing.onScreen.value}"
            if (seen.lastOrNull() != now) seen += now
            button = ui.hasObject(By.desc("End call"))
        }
        if (!button) shot("4-failed")
        assertTrue("No call screen. Seen: $seen", button)
        shot("4-outgoing")
        hangUp()
    }
}
