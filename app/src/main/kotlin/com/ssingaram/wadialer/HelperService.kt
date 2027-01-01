package com.ssingaram.wadialer

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Answers WhatsApp's "Start voice call?" question, and nothing else. It acts only in WhatsApp, only within
 * a few seconds of a call being asked for in WA Dialer, and only once per request.
 */
class HelperService : AccessibilityService() {
    private val ui = Handler(Looper.getMainLooper())

    override fun onServiceConnected() {
        live = this
        // Test builds play WhatsApp themselves.
        if (testing()) serviceInfo = serviceInfo.apply { packageNames = arrayOf(packageName) }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) { look() }
    override fun onInterrupt() {}
    override fun onDestroy() { if (live === this) live = null; ui.removeCallbacksAndMessages(null); super.onDestroy() }

    private fun testing() = applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0

    private fun poll() { if (armed()) { look(); ui.postDelayed(::poll, 200) } }

    private fun look() {
        if (!armed()) return
        val root = runCatching { rootInActiveWindow }.getOrNull() ?: return note("no window")
        val app = root.packageName?.toString()
        note("window of $app")
        if (app != Book.WA && app != Book.WA_BUSINESS && !(testing() && app == packageName)) return
        val all = mutableListOf<AccessibilityNodeInfo>()
        collect(root, all)
        val button = pick(all.map { Seen(it.text?.toString().orEmpty(), it.viewIdResourceName.orEmpty()) }, number, name) ?: return note("no question among ${all.size} items")
        var n: AccessibilityNodeInfo? = all[button]
        while (n != null && !n.isClickable) n = n.parent
        val ok = n?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
        note("press: $ok")
        if (ok) { until = 0; pressed++ }
    }

    private fun collect(n: AccessibilityNodeInfo, out: MutableList<AccessibilityNodeInfo>) {
        if (out.size > 400) return
        out += n
        for (i in 0 until n.childCount) n.getChild(i)?.let { collect(it, out) }
    }

    data class Seen(val text: String, val id: String)

    companion object {
        private var live: HelperService? = null
        private var until = 0L
        private var number = ""
        private var name = ""
        internal var pressed = 0
        /** What the helper last met, in general terms; never any text from the screen. */
        internal var last = ""
        private fun note(s: String) { last = s }

        private fun armed() = SystemClock.elapsedRealtime() < until
        fun running() = live != null

        /** Called as a call is handed to WhatsApp. Without this the helper does nothing at all. */
        fun expect(name: String, number: String) {
            this.name = name; this.number = number
            until = SystemClock.elapsedRealtime() + 8000
            live?.let { s -> s.ui.removeCallbacksAndMessages(null); s.poll() }
        }

        /** Whether this APK contains the helper at all. */
        fun included(c: Context) = runCatching { c.packageManager.getServiceInfo(ComponentName(c, HelperService::class.java), 0) }.isSuccess

        fun enabled(c: Context) = Settings.Secure.getString(c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
            .split(':').any { ComponentName.unflattenFromString(it) == ComponentName(c, HelperService::class.java) }

        /** Finds the button to press, or null unless this is clearly the voice call question for the expected person. */
        fun pick(seen: List<Seen>, number: String, name: String): Int? {
            val texts = seen.map { it.text.trim() }
            if (texts.any { it.contains("video", true) }) return null
            val digits = Numbers.digits(number).trimStart('0').takeLast(7)
            val person = texts.any { t -> (digits.length == 7 && Numbers.digits(t).contains(digits)) || (name.isNotBlank() && t.contains(name, true)) }
            val asks = texts.any { it.contains("start voice call", true) }
            val yes = seen.indexOfFirst { it.id == "android:id/button1" }
            val no = seen.indexOfFirst { it.id == "android:id/button2" }
            // The standard two-button box: needs the question in English, or the right person in any language.
            if (yes >= 0 && no >= 0 && (asks || person)) return yes
            // A box without standard button names: only with the English question.
            if (asks) return texts.indexOfFirst { it.equals("voice call", true) || it.equals("call", true) }.takeIf { it >= 0 }
            return null
        }
    }
}
