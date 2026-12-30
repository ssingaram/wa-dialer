package com.ssingaram.wadialer

import android.annotation.SuppressLint
import android.content.Context
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager

/** Which SIM places phone calls. */
@SuppressLint("MissingPermission")
object Sims {
    private fun telecom(c: Context) = c.getSystemService(TelecomManager::class.java)
    private fun prefs(c: Context) = c.getSharedPreferences("dialer", Context.MODE_PRIVATE)

    fun label(c: Context, h: PhoneAccountHandle?): String? = h?.let { runCatching { telecom(c).getPhoneAccount(it)?.label?.toString() }.getOrNull() }

    fun all(c: Context): List<Pair<PhoneAccountHandle, String>> = runCatching {
        telecom(c).callCapablePhoneAccounts.mapIndexed { i, h -> h to "SIM ${i + 1}" + (label(c, h)?.takeIf { it.isNotBlank() }?.let { " · $it" } ?: "") }
    }.getOrDefault(emptyList())

    /** Null means the phone's own setting decides. */
    fun chosen(c: Context): PhoneAccountHandle? = prefs(c).getString("sim", null)?.let { id -> all(c).firstOrNull { it.first.id == id }?.first }
    fun choose(c: Context, h: PhoneAccountHandle?) = prefs(c).edit().putString("sim", h?.id).apply()

    /** The first SIM, but only when the phone would otherwise stop and ask. */
    fun forCar(c: Context): PhoneAccountHandle? = runCatching {
        if (telecom(c).getDefaultOutgoingPhoneAccount("tel") == null) all(c).takeIf { it.size > 1 }?.first()?.first else null
    }.getOrNull()
}
