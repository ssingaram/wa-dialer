package com.ssingaram.wadialer

import android.app.Application

class DialerApp : Application() {
    override fun onCreate() { super.onCreate(); Book.start(this) }
}
