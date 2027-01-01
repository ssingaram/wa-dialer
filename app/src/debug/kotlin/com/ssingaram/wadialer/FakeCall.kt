package com.ssingaram.wadialer

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.media.AudioManager
import android.os.Bundle

/** Stands in for WhatsApp's call entry in tests: it starts a call, closes at once, or asks first as WhatsApp does. */
class FakeCall : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        flags = intent.flags; opened++
        val q = ask
        when {
            q != null -> AlertDialog.Builder(this).setTitle("Call +65 9123 4567?").setMessage("Start $q call?")
                .setNegativeButton("Cancel") { _, _ -> finish() }
                .setPositiveButton(q.replaceFirstChar(Char::uppercase) + " call") { _, _ -> confirmed++; ring() }.show()
            works -> ring()
            else -> finish()
        }
    }
    private fun ring() { getSystemService(AudioManager::class.java).mode = AudioManager.MODE_IN_COMMUNICATION }
    override fun onDestroy() { getSystemService(AudioManager::class.java).mode = AudioManager.MODE_NORMAL; super.onDestroy() }
    companion object { var works = true; var ask: String? = null; var confirmed = 0; var flags = 0; var opened = 0; const val NEW_TASK = Intent.FLAG_ACTIVITY_NEW_TASK }
}

class FakeChat : Activity() {
    override fun onCreate(b: Bundle?) { super.onCreate(b); phone = intent.data?.getQueryParameter("phone") }
    companion object { var phone: String? = null }
}
