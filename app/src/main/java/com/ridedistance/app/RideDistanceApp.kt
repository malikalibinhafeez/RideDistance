package com.ridedistance.app

import android.app.Application
import com.ridedistance.app.data.RideSessionRepository
import com.ridedistance.app.data.SettingsRepository
import com.ridedistance.app.maps.MapManager

class RideDistanceApp : Application() {
    override fun onCreate() {
        super.onCreate()
        SettingsRepository.init(this)
        RideSessionRepository.init(this)
        MapManager.init(this)
    }
}
