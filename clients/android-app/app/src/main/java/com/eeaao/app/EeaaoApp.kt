package com.eeaao.app

import android.app.Application
import com.eeaao.app.core.data.SettingsStore
import com.eeaao.app.core.network.EeaaoApiClient
import com.eeaao.app.core.network.EeaaoWsClient
import org.osmdroid.config.Configuration

class AppContainer(app: Application) {
    val settings = SettingsStore(app)
    val api = EeaaoApiClient()
    val ws = EeaaoWsClient(api.http)
}

class EeaaoApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        Configuration.getInstance().userAgentValue = "EEAAO-Android/0.1"
        container = AppContainer(this)
    }
}
