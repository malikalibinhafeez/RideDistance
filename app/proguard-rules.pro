# Retrofit / Gson models are accessed reflectively.
-keepattributes Signature
-keepattributes *Annotation*
-keep class com.ridedistance.app.data.model.** { *; }
-keep class com.ridedistance.app.maps.** { *; }
-keep class com.ridedistance.app.routing.** { *; }

# OkHttp / Retrofit platform rules
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn retrofit2.**
-dontwarn org.codehaus.mojo.animal_sniffer.*

# Kotlin coroutines
-dontwarn kotlinx.coroutines.**
