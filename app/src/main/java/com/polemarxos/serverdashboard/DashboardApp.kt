package com.polemarxos.serverdashboard

import android.app.Application
import com.polemarxos.serverdashboard.data.DebugLog
import com.polemarxos.serverdashboard.data.Store

class DashboardApp : Application() {
    override fun onCreate() {
        super.onCreate()
        DebugLog.init(this)
        Store.init(this)
        Hub.init(this)
        com.polemarxos.serverdashboard.addon.Addons.init(this)
        Notify.channels(this)
    }
}
