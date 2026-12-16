package com.ridedistance.app

import android.app.Application
import com.ridedistance.app.data.SettingsRepository

class RideDistanceApp : Application() {
    override fun onCreate() {
        super.onCreate()
        SettingsRepository.init(this)
    }
}
