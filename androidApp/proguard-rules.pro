# Kotlin serialization uses generated serializers and companion lookups.
-keepattributes Signature,InnerClasses,EnclosingMethod,*Annotation*
-keepclassmembers,allowoptimization class com.ujsbox.** {
    *** Companion;
}
-keepclassmembers,allowoptimization class com.ujsbox.**$Companion {
    kotlinx.serialization.KSerializer serializer(...);
}
-keepnames @kotlinx.serialization.Serializable class com.ujsbox.**
-keep,allowoptimization,allowobfuscation class com.ujsbox.**$$serializer { *; }

# SQLDelight generated queries, ZXing readers and Compose use direct references.
# Retain service providers, Android manifest entry points and native bridges.
-keep class * implements io.ktor.client.HttpClientEngineContainer { *; }
-keepnames class okhttp3.internal.publicsuffix.PublicSuffixDatabase
-keep class * implements kotlinx.coroutines.internal.MainDispatcherFactory { *; }
-keep class * implements kotlinx.coroutines.CoroutineExceptionHandler { *; }
-keepclasseswithmembernames,includedescriptorclasses class * { native <methods>; }
-keep class org.maplibre.android.** { *; }
-keep class com.alipay.** { *; }
-keep class com.alipay.sdk.** { *; }
-keep class com.ta.utdid2.** { *; }
-keep class * implements androidx.camera.core.CameraXConfig$Provider { *; }
-keep class * extends androidx.glance.appwidget.GlanceAppWidgetReceiver { *; }
-keepnames class * extends androidx.glance.appwidget.GlanceAppWidget
# Tink uses protobuf-lite reflection for keysets. Keep field names only.
-keepclassmembers class * extends com.google.crypto.tink.shaded.protobuf.GeneratedMessageLite { <fields>; }
-keepclassmembers class * extends com.google.protobuf.GeneratedMessageLite { <fields>; }
