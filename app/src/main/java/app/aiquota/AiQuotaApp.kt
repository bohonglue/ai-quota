package app.aiquota

import android.app.Application
import app.aiquota.notify.QuotaNotification

class AiQuotaApp : Application() {
    override fun onCreate() {
        super.onCreate()
        instance = this
        QuotaNotification.createChannel(this)
    }

    companion object {
        lateinit var instance: AiQuotaApp
            private set
    }
}
