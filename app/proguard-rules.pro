# Kotlinx Serialization
-keepattributes *Annotation*,InnerClasses
-dontnote kotlinx.serialization.SerializationKt
-keep,includedescriptorclasses class dev.pierf.pinlite.ui.navigation.**$$serializer { *; }
-keepclassmembers class dev.pierf.pinlite.ui.navigation.** {
    *** Companion;
}
-keepclasseswithmembers class dev.pierf.pinlite.ui.navigation.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class dev.pierf.pinlite.data.auth.StoredSession$$serializer { *; }
-keepclassmembers class dev.pierf.pinlite.data.auth.StoredSession {
    *** Companion;
}
-keepclasseswithmembers class dev.pierf.pinlite.data.auth.StoredSession {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class dev.pierf.pinlite.data.repository.**$$serializer { *; }
-keepclassmembers class dev.pierf.pinlite.data.repository.** {
    *** Companion;
}
-keepclasseswithmembers class dev.pierf.pinlite.data.repository.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# OkHttp / Conscrypt / JSR305 optional warnings
-dontwarn org.codehaus.mojo.animal_sniffer.IgnoreJRERequirement
-dontwarn javax.annotation.Nullable
-dontwarn javax.annotation.ParametersAreNonnullByDefault
-dontwarn okhttp3.internal.platform.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
