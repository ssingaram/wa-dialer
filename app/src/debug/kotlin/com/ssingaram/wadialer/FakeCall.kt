package com.ssingaram.wadialer

import android.app.Activity
import android.content.Intent
import android.media.AudioManager
import android.os.Bundle

/** Stands in for WhatsApp's call entry in tests: it either starts a call or closes at once. */
class FakeCall : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        flags = intent.flags; opened++
        if (works) getSystemService(AudioManager::class.java).mode = AudioManager.MODE_IN_COMMUNICATION else finish()
    }
    override fun onDestroy() { getSystemService(AudioManager::class.java).mode = AudioManager.MODE_NORMAL; super.onDestroy() }
    companion object { var works = true; var flags = 0; var opened = 0; const val NEW_TASK = Intent.FLAG_ACTIVITY_NEW_TASK }
}

class FakeChat : Activity() {
    override fun onCreate(b: Bundle?) { super.onCreate(b); phone = intent.data?.getQueryParameter("phone") }
    companion object { var phone: String? = null }
}
