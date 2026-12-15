package com.ridedistance.app.utils

import com.ridedistance.app.BuildConfig
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

object NetworkUtils {
    private val sharedClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(12, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                val request = chain.request().newBuilder()
                    .header("User-Agent", "RideDistance/${BuildConfig.VERSION_NAME} (Android; local distance calculator)")
                    .build()
                chain.proceed(request)
            }
            .build()
    }

    fun client(): OkHttpClient = sharedClient
}
