package com.ssingaram.wadialer

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.telecom.Connection
import android.telecom.ConnectionRequest
import android.telecom.ConnectionService
import android.telecom.DisconnectCause
import android.telecom.PhoneAccount
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager

/** A pretend second SIM, in test builds only: the emulator's modem can't deliver a second call. */
class FakeLine : ConnectionService() {
    private inner class Conn : Connection() {
        init { connectionCapabilities = CAPABILITY_HOLD or CAPABILITY_SUPPORT_HOLD or CAPABILITY_MUTE }
        private fun stop(why: Int) { setDisconnected(DisconnectCause(why)); destroy() }
        override fun onAnswer() = setActive()
        override fun onHold() = setOnHold()
        override fun onUnhold() = setActive()
        override fun onReject() = stop(DisconnectCause.REJECTED)
        override fun onDisconnect() = stop(DisconnectCause.LOCAL)
        override fun onAbort() = stop(DisconnectCause.CANCELED)
    }

    override fun onCreateIncomingConnection(a: PhoneAccountHandle?, r: ConnectionRequest): Connection = Conn().apply {
        setAddress(r.extras.getParcelable(TelecomManager.EXTRA_INCOMING_CALL_ADDRESS) ?: Uri.parse("tel:+6562223333"), TelecomManager.PRESENTATION_ALLOWED); setRinging()
    }
    override fun onCreateOutgoingConnection(a: PhoneAccountHandle?, r: ConnectionRequest): Connection = Conn().apply {
        setAddress(r.address, TelecomManager.PRESENTATION_ALLOWED); setDialing(); setActive()
    }

    companion object {
        fun handle(c: Context) = PhoneAccountHandle(ComponentName(c, FakeLine::class.java), "fake")
        fun register(c: Context) = c.getSystemService(TelecomManager::class.java).registerPhoneAccount(
            PhoneAccount.builder(handle(c), "Second line").setCapabilities(PhoneAccount.CAPABILITY_CALL_PROVIDER).addSupportedUriScheme("tel").build())
        fun remove(c: Context) = c.getSystemService(TelecomManager::class.java).unregisterPhoneAccount(handle(c))
    }
}
