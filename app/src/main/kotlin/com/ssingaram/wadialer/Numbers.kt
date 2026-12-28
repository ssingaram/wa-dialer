package com.ssingaram.wadialer

/** Compares phone numbers written in different ways, e.g. "9123 4567" and "+65 9123 4567". */
object Numbers {
    private fun intl(n: String) = n.trim().let { it.startsWith("+") || it.startsWith("00") }
    fun digits(n: String) = n.filter(Char::isDigit)

    fun same(a: String, b: String): Boolean {
        val x = digits(a).trimStart('0')
        val y = digits(b).trimStart('0')
        if (x.isEmpty() || y.isEmpty()) return false
        if (x == y) return true
        val (long, short, shortRaw) = if (x.length > y.length) Triple(x, y, b) else Triple(y, x, a)
        // Only a number saved without a country code may match by its ending.
        return !intl(shortRaw) && short.length >= 7 && long.length - short.length in 1..3 && long.endsWith(short)
    }

    /** The phone number behind a WhatsApp contact entry, or null when WhatsApp hides it. */
    fun fromWhatsApp(address: String?, label: String?): String? {
        if (address != null && address.endsWith("@s.whatsapp.net")) {
            val d = digits(address.substringBefore('@').substringBefore(':'))
            if (d.length >= 7) return "+$d"
        }
        return label?.let { Regex("\\+?\\d[\\d\\s()\\-]{5,}\\d").find(it)?.value }
    }
}
