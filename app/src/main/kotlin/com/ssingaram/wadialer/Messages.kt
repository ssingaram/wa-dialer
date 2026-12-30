package com.ssingaram.wadialer

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.telephony.PhoneNumberUtils
import android.telephony.TelephonyManager

/** Opens a chat with the text already typed. WhatsApp and the SMS app keep the final Send tap to themselves. */
object Messages {
    fun whatsAppApp(c: Context): String? = listOf(Book.WA, Book.WA_BUSINESS).firstOrNull { Calls.installed(c, it) }

    fun country(c: Context): String = c.getSystemService(TelephonyManager::class.java).run { simCountryIso.ifBlank { networkCountryIso } }.ifBlank { "sg" }.uppercase()

    /** WhatsApp needs the full number with country code, digits only: 9123 4567 becomes 6591234567. */
    fun full(number: String, country: String): String {
        val n = if (number.trim().startsWith("00")) "+" + number.trim().drop(2) else number
        return Numbers.digits(PhoneNumberUtils.formatNumberToE164(n, country) ?: n)
    }

    fun whatsAppIntent(number: String, text: String, country: String, app: String): Intent {
        val u = Uri.parse("https://api.whatsapp.com/send").buildUpon().appendQueryParameter("phone", full(number, country))
        if (text.isNotBlank()) u.appendQueryParameter("text", text)
        return Intent(Intent.ACTION_VIEW, u.build()).setPackage(app).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun smsIntent(number: String, text: String): Intent = Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", number, null))
        .putExtra("sms_body", text).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun whatsApp(c: Context, number: String, text: String = ""): Calls.Outcome {
        val app = whatsAppApp(c) ?: return Calls.Outcome.NO_WHATSAPP
        return if (runCatching { c.startActivity(whatsAppIntent(number, text, country(c), app)) }.isSuccess) Calls.Outcome.STARTED else Calls.Outcome.FAILED
    }

    fun sms(c: Context, number: String, text: String): Boolean = runCatching { c.startActivity(smsIntent(number, text)) }.isSuccess
}
