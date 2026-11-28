package app.aiquota

import android.app.Application
import app.aiquota.notify.QuotaNotification

class AiQuotaApp : Application() {
    override fun onCreate() {
        super.onCreate()
        QuotaNotification.createChannel(this)
    }
}
