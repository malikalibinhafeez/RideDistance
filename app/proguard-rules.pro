# Gson is used to parse GitHub release / remote-config JSON.
-keepattributes Signature
-keepattributes *Annotation*

# OkHttp platform rules
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.codehaus.mojo.animal_sniffer.*

# Kotlin coroutines
-dontwarn kotlinx.coroutines.**
