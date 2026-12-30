package com.ssingaram.wadialer

import android.Manifest
import android.app.Activity
import android.app.ActivityOptions
import android.app.KeyguardManager
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.ContactsContract.Data
import android.provider.Settings
import android.telecom.TelecomManager
import android.view.Display
import android.widget.Toast

object Calls {
    enum class Outcome { STARTED, UNLOCK_PHONE, NEEDS_CALL_PERMISSION, NEEDS_ON_TOP, NO_WHATSAPP, FAILED }

    fun installed(c: Context, app: String) = runCatching { c.packageManager.getPackageInfo(app, 0) }.isSuccess

    fun whatsAppIntent(e: WaEntry): Intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(ContentUris.withAppendedId(Data.CONTENT_URI, e.id), e.mime)
        .setPackage(e.app)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** Uses WhatsApp when the number is on it and the user prefers it; otherwise the SIM. */
    fun auto(c: Context, name: String, line: Line, fromCar: Boolean = false): Outcome =
        if (line.wa != null && (Book.preferWhatsApp.value || line.number.isBlank())) whatsApp(c, name, line, fromCar) else sim(c, name, line.number, fromCar)

    fun whatsApp(c: Context, name: String, line: Line, fromCar: Boolean = false): Outcome {
        val e = line.wa ?: return Outcome.FAILED
        if (!installed(c, e.app)) return Outcome.NO_WHATSAPP
        val out = if (fromCar) {
            // Android stops apps opening screens from the background unless "Appear on top" is on.
            if (!Settings.canDrawOverlays(c)) return Outcome.NEEDS_ON_TOP
            val app = c.applicationContext
            val i = Intent(app, WaCallActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra("id", e.id).putExtra("mime", e.mime).putExtra("app", e.app)
            val onPhone = ActivityOptions.makeBasic().setLaunchDisplayId(Display.DEFAULT_DISPLAY).toBundle()
            if (runCatching { app.startActivity(i, onPhone) }.isFailure) return Outcome.FAILED
            if (app.getSystemService(KeyguardManager::class.java).isDeviceLocked) Outcome.UNLOCK_PHONE else Outcome.STARTED
        } else {
            if (runCatching { c.startActivity(whatsAppIntent(e)) }.isFailure) return Outcome.FAILED
            Outcome.STARTED
        }
        Book.remember(Recent(name, line.number, true, System.currentTimeMillis()))
        return out
    }

    fun sim(c: Context, name: String, number: String, fromCar: Boolean = false): Outcome {
        if (number.isBlank()) return Outcome.FAILED
        if (c.checkSelfPermission(Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) return Outcome.NEEDS_CALL_PERMISSION
        val ok = runCatching {
            c.applicationContext.getSystemService(TelecomManager::class.java).placeCall(Uri.fromParts("tel", number, null), Bundle().apply {
                // Never stop to ask which SIM while driving.
                (Sims.chosen(c) ?: if (fromCar) Sims.forCar(c) else null)?.let { putParcelable(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, it) }
            })
        }.isSuccess
        if (!ok) return Outcome.FAILED
        Book.remember(Recent(name, number, false, System.currentTimeMillis()))
        return Outcome.STARTED
    }

    fun voicemail(c: Context): Outcome {
        if (c.checkSelfPermission(Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) return Outcome.NEEDS_CALL_PERMISSION
        return if (runCatching { c.getSystemService(TelecomManager::class.java).placeCall(Uri.fromParts("voicemail", "", null), Bundle()) }.isSuccess) Outcome.STARTED else Outcome.FAILED
    }

    fun message(o: Outcome, name: String) = when (o) {
        Outcome.STARTED -> "Calling $name"
        Outcome.UNLOCK_PHONE -> "Unlock your phone to start the WhatsApp call"
        Outcome.NEEDS_CALL_PERMISSION -> "Allow phone calls in WA Dialer on your phone"
        Outcome.NEEDS_ON_TOP -> "Turn on \"Appear on top\" in WA Dialer's Setup tab"
        Outcome.NO_WHATSAPP -> "WhatsApp isn't installed on this phone"
        Outcome.FAILED -> "The call couldn't be started"
    }
}

/** Opens the WhatsApp call on the phone after a tap on the car screen, unlocking first if needed. */
class WaCallActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) { finish(); return }
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        val guard = getSystemService(KeyguardManager::class.java)
        if (!guard.isKeyguardLocked) return go()
        guard.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() = go()
            override fun onDismissCancelled() = finish()
            override fun onDismissError() = finish()
        })
    }

    private fun go() {
        val e = WaEntry(intent.getLongExtra("id", -1), intent.getStringExtra("mime").orEmpty(), intent.getStringExtra("app").orEmpty())
        runCatching { startActivity(Calls.whatsAppIntent(e)) }
            .onFailure { Toast.makeText(this, Calls.message(Calls.Outcome.FAILED, ""), Toast.LENGTH_LONG).show() }
        finish()
    }
}
