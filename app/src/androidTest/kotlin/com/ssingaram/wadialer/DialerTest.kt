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
    private val ui = UiDevice.getInstance(ins)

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
        assertTrue("Contacts not ready: ${Book.state.value}", ok())
    }

    @Before fun contacts() {
        listOf("READ_CONTACTS", "WRITE_CONTACTS", "CALL_PHONE").forEach { ins.uiAutomation.grantRuntimePermission(app.packageName, "android.permission.$it") }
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

    @Test fun numbersMatch() {
        assertTrue(Numbers.same("9123 4567", "+6591234567"))
        assertTrue(Numbers.same("012-345 6789", "+60123456789"))
        assertTrue(Numbers.same("0065 9123 4567", "+65 91234567"))
        assertFalse(Numbers.same("+65 9123 4567", "+60 9123 4567"))
        assertFalse(Numbers.same("4567", "+6591234567"))
        assertFalse(Numbers.same("", ""))
        assertNull(Numbers.fromWhatsApp("998877@lid", "Voice call"))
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
        Thread.sleep(2000); ui.executeShellCommand("input keyevent KEYCODE_ENDCALL")
        ins.runOnMainSync { b.disconnect() }
    }

    private fun shot(name: String) { ui.waitForIdle(); Thread.sleep(700); ui.executeShellCommand("screencap -p /sdcard/Download/$name.png") }

    @Test fun phoneScreensAndCall() {
        ui.pressHome()
        app.startActivity(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        assertNotNull(ui.wait(Until.findObject(By.desc("WhatsApp call to Test Aisha")), 15000))
        assertNull(ui.findObject(By.desc("WhatsApp call to Test Ben")))
        shot("1-contacts")
        app.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:91234567")).setPackage(app.packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        assertNotNull(ui.wait(Until.findObject(By.text("On WhatsApp")), 8000))
        shot("2-keypad")
        ui.findObject(By.text("Setup")).click()
        assertNotNull(ui.wait(Until.findObject(By.text("Use WhatsApp first")), 8000))
        shot("3-setup")
        assertEquals(Calls.Outcome.NO_WHATSAPP, Calls.whatsApp(app, "Test Aisha", Book.find("91234567")!!.second, true))
        assertEquals(Calls.Outcome.STARTED, Calls.sim(app, "Test Ben", "+6562223333"))
        assertEquals("Test Ben", Book.recents.value.first().name)
        Thread.sleep(3000); shot("4-phone-call")
        ui.executeShellCommand("input keyevent KEYCODE_ENDCALL")
    }
}
