package com.ridedistance.app.maps

import android.content.Context
import com.ridedistance.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.osmdroid.config.Configuration
import java.io.File

object MapManager {
    fun init(context: Context) {
        val config = Configuration.getInstance()
        config.userAgentValue = "RideDistance/${BuildConfig.VERSION_NAME} (Android OpenStreetMap client)"
        config.osmdroidTileCache = File(context.cacheDir, "osmdroid/tiles")
        config.osmdroidBasePath = File(context.cacheDir, "osmdroid")
    }

    suspend fun clearTileCache(): Int = withContext(Dispatchers.IO) {
        val directory = try {
            Configuration.getInstance().osmdroidTileCache
        } catch (_: Exception) {
            return@withContext 0
        }
        var deleted = 0
        directory.listFiles()?.forEach { file ->
            if (file.deleteRecursively()) deleted++
        }
        deleted
    }
}
